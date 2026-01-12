#!/usr/bin/env python3
"""
OneTouch SLAM Publisher

Runs cuVSLAM with RealSense and publishes pose data over ZeroMQ.
Java services subscribe to these topics for robot localization.

Usage:
    python3 slam_publisher.py [--robot-id NAME] [--port PORT]

Topics published:
    {robot_id}/slam/pose     - 6-DOF pose at camera rate
    {robot_id}/slam/status   - System status (1 Hz)
"""

import argparse
import queue
import signal
import sys
import time
import struct
from threading import Event, Thread
from dataclasses import dataclass
from typing import Optional, List, Tuple

import numpy as np
import zmq

# Try to import SLAM and RealSense
try:
    import cuvslam
    CUVSLAM_AVAILABLE = True
except ImportError:
    CUVSLAM_AVAILABLE = False
    print("WARNING: cuvslam not available, running in mock mode")

try:
    import pyrealsense2 as rs
    REALSENSE_AVAILABLE = True
except ImportError:
    REALSENSE_AVAILABLE = False
    print("WARNING: pyrealsense2 not available, running in mock mode")

try:
    from scipy.spatial.transform import Rotation
    SCIPY_AVAILABLE = True
except ImportError:
    SCIPY_AVAILABLE = False
    print("WARNING: scipy not available, using manual quaternion conversion")


# ============================================================================
# Constants
# ============================================================================

# RealSense configuration
RESOLUTION = (848, 480)
FPS = 30

# D456 BMI055 IMU supported rates:
#   Accel: 31.25, 62.5, 125, 250 Hz
#   Gyro: 100, 200, 400 Hz
# Using 250Hz accel and 400Hz gyro for best VIO performance
IMU_FREQUENCY_ACCEL = 250
IMU_FREQUENCY_GYRO = 400

# Timestamp jitter thresholds (in nanoseconds)
IMAGE_JITTER_THRESHOLD_NS = 50 * 1e6   # 50ms (allow some slack)
IMU_JITTER_THRESHOLD_NS = 10 * 1e6     # 10ms (at 250Hz, expect ~4ms intervals)

# IMU noise parameters for RealSense D456 (BMI055 IMU)
# Increased noise parameters to help VIO initialization (5x more conservative)
IMU_GYROSCOPE_NOISE_DENSITY = 6.0673370376614875e-03 * 5.0
IMU_GYROSCOPE_RANDOM_WALK = 3.6211951458325785e-05 * 5.0
IMU_ACCELEROMETER_NOISE_DENSITY = 3.3621979208052800e-02 * 5.0
IMU_ACCELEROMETER_RANDOM_WALK = 9.8256589971851467e-04 * 5.0

# Verbosity control
VERBOSE_IMU_WARNINGS = False  # Set True to see all IMU timestamp warnings


# ============================================================================
# Math utilities
# ============================================================================

def rotation_matrix_to_quaternion(R: np.ndarray) -> Tuple[float, float, float, float]:
    """
    Convert 3x3 rotation matrix to quaternion (w, x, y, z).
    Uses Shepperd's method for numerical stability.
    """
    trace = R[0, 0] + R[1, 1] + R[2, 2]
    
    if trace > 0:
        s = 2.0 * np.sqrt(1.0 + trace)
        w = 0.25 * s
        x = (R[2, 1] - R[1, 2]) / s
        y = (R[0, 2] - R[2, 0]) / s
        z = (R[1, 0] - R[0, 1]) / s
    elif R[0, 0] > R[1, 1] and R[0, 0] > R[2, 2]:
        s = 2.0 * np.sqrt(1.0 + R[0, 0] - R[1, 1] - R[2, 2])
        w = (R[2, 1] - R[1, 2]) / s
        x = 0.25 * s
        y = (R[0, 1] + R[1, 0]) / s
        z = (R[0, 2] + R[2, 0]) / s
    elif R[1, 1] > R[2, 2]:
        s = 2.0 * np.sqrt(1.0 + R[1, 1] - R[0, 0] - R[2, 2])
        w = (R[0, 2] - R[2, 0]) / s
        x = (R[0, 1] + R[1, 0]) / s
        y = 0.25 * s
        z = (R[1, 2] + R[2, 1]) / s
    else:
        s = 2.0 * np.sqrt(1.0 + R[2, 2] - R[0, 0] - R[1, 1])
        w = (R[1, 0] - R[0, 1]) / s
        x = (R[0, 2] + R[2, 0]) / s
        y = (R[1, 2] + R[2, 1]) / s
        z = 0.25 * s
    
    # Normalize quaternion
    norm = np.sqrt(w*w + x*x + y*y + z*z)
    if norm > 0:
        w, x, y, z = w/norm, x/norm, y/norm, z/norm
    
    return float(w), float(x), float(y), float(z)


def quaternion_to_rotation_matrix(qw: float, qx: float, qy: float, qz: float) -> np.ndarray:
    """Convert quaternion to 3x3 rotation matrix."""
    # Normalize
    norm = np.sqrt(qw*qw + qx*qx + qy*qy + qz*qz)
    qw, qx, qy, qz = qw/norm, qx/norm, qy/norm, qz/norm
    
    return np.array([
        [1 - 2*(qy*qy + qz*qz), 2*(qx*qy - qz*qw), 2*(qx*qz + qy*qw)],
        [2*(qx*qy + qz*qw), 1 - 2*(qx*qx + qz*qz), 2*(qy*qz - qx*qw)],
        [2*(qx*qz - qy*qw), 2*(qy*qz + qx*qw), 1 - 2*(qx*qx + qy*qy)]
    ])


# ============================================================================
# Protobuf-like binary encoding (lightweight, no .proto compilation needed)
# Format matches Java expectations exactly
# ============================================================================

@dataclass
class SlamPose:
    robot_id: str
    timestamp_ns: int
    x: float
    y: float
    z: float
    qw: float
    qx: float
    qy: float
    qz: float
    vx: float = 0.0
    vy: float = 0.0
    vz: float = 0.0
    wx: float = 0.0
    wy: float = 0.0
    wz: float = 0.0
    state: int = 1  # SLAM_TRACKING
    confidence: float = 1.0
    tracked_features: int = 0
    map_points: int = 0
    cov_x: float = 0.0
    cov_y: float = 0.0
    cov_z: float = 0.0
    
    def to_bytes(self) -> bytes:
        """Encode as protobuf-compatible binary."""
        robot_id_bytes = self.robot_id.encode('utf-8')
        
        return struct.pack(
            f'<H{len(robot_id_bytes)}s q 3d 4d 6f i f 2I 3f',
            len(robot_id_bytes), robot_id_bytes,
            self.timestamp_ns,
            self.x, self.y, self.z,
            self.qw, self.qx, self.qy, self.qz,
            self.vx, self.vy, self.vz, self.wx, self.wy, self.wz,
            self.state,
            self.confidence,
            self.tracked_features, self.map_points,
            self.cov_x, self.cov_y, self.cov_z
        )


@dataclass 
class SlamStatus:
    robot_id: str
    timestamp: int
    state: int
    is_running: bool
    fps: float
    latency_ms: float
    frames_processed: int
    frames_dropped: int
    total_keyframes: int
    total_map_points: int
    camera_model: str
    image_width: int
    image_height: int
    last_error: str
    
    def to_bytes(self) -> bytes:
        robot_id_bytes = self.robot_id.encode('utf-8')
        camera_bytes = self.camera_model.encode('utf-8')
        error_bytes = self.last_error.encode('utf-8')
        
        return struct.pack(
            f'<H{len(robot_id_bytes)}s q i ? 2f 2Q 2I H{len(camera_bytes)}s 2I H{len(error_bytes)}s',
            len(robot_id_bytes), robot_id_bytes,
            self.timestamp,
            self.state,
            self.is_running,
            self.fps, self.latency_ms,
            self.frames_processed, self.frames_dropped,
            self.total_keyframes, self.total_map_points,
            len(camera_bytes), camera_bytes,
            self.image_width, self.image_height,
            len(error_bytes), error_bytes
        )


# ============================================================================
# cuVSLAM Camera/Rig Setup Utilities
# ============================================================================

def opengl_to_opencv_transform(
    rotation: np.ndarray, translation: np.ndarray
) -> Tuple[np.ndarray, np.ndarray]:
    """Convert from OpenGL coordinate system to OpenCV coordinate system."""
    transform_matrix = np.array([
        [1, 0, 0],
        [0, -1, 0],
        [0, 0, -1]
    ])
    rotation_opencv = transform_matrix @ rotation @ transform_matrix.T
    translation_opencv = transform_matrix @ translation
    return rotation_opencv, translation_opencv


def transform_to_pose(transform_matrix) -> "cuvslam.Pose":
    """Convert a RealSense transformation to a cuvslam.Pose object."""
    if transform_matrix is not None:
        # Handle RealSense transform object
        rotation_matrix = np.array(transform_matrix.rotation).reshape([3, 3])
        translation_vec = transform_matrix.translation
        if SCIPY_AVAILABLE:
            rotation_quat = Rotation.from_matrix(rotation_matrix).as_quat()  # [x, y, z, w]
        else:
            w, x, y, z = rotation_matrix_to_quaternion(rotation_matrix)
            rotation_quat = [x, y, z, w]  # cuVSLAM uses [x, y, z, w]
        return cuvslam.Pose(rotation=rotation_quat, translation=translation_vec)
    else:
        # Default identity transform
        return cuvslam.Pose(rotation=[0, 0, 0, 1], translation=[0, 0, 0])


def rig_from_imu_pose(rs_transform) -> "cuvslam.Pose":
    """
    Convert IMU extrinsics to rig_from_imu pose.

    CRITICAL FIXES:
    1. RealSense rotation is Column-Major. Numpy is Row-Major. We must Transpose (.T).
    2. RealSense extrinsics (accel -> left_ir) already put us in the Optical Frame.
       We do NOT need to manually flip Y/Z axes again.
    """
    # DEBUG: Log raw extrinsics
    raw_rotation = np.array(rs_transform.rotation)
    raw_translation = np.array(rs_transform.translation)
    print(f"[EXTRINSICS] Raw rotation (flat): {raw_rotation}")
    print(f"[EXTRINSICS] Raw translation: {raw_translation}")

    # 1. Reshape to fix Column-Major vs Row-Major mismatch
    # NOTE: Try without .T first - RealSense may already be Row-Major
    imu_rotation = raw_rotation.reshape(3, 3)  # Removed .T
    print(f"[EXTRINSICS] Reshaped rotation matrix (no transpose):\n{imu_rotation}")

    # 2. Use translation directly (it is already in meters)
    imu_translation = raw_translation

    # 3. Convert to Quaternion
    if SCIPY_AVAILABLE:
        rotation_quat = Rotation.from_matrix(imu_rotation).as_quat()  # [x, y, z, w]
    else:
        w, x, y, z = rotation_matrix_to_quaternion(imu_rotation)
        rotation_quat = [x, y, z, w]

    print(f"[EXTRINSICS] Final quaternion: {rotation_quat}")
    print(f"[EXTRINSICS] Final translation: {imu_translation}")

    return cuvslam.Pose(rotation=rotation_quat, translation=imu_translation)


def create_camera(rs_intrinsics, transform_matrix=None) -> "cuvslam.Camera":
    """Create a cuvslam.Camera object from RealSense intrinsics."""
    cam = cuvslam.Camera()
    cam.distortion = cuvslam.Distortion(cuvslam.Distortion.Model.Pinhole)
    cam.focal = (rs_intrinsics.fx, rs_intrinsics.fy)
    cam.principal = (rs_intrinsics.ppx, rs_intrinsics.ppy)
    cam.size = (rs_intrinsics.width, rs_intrinsics.height)
    
    if transform_matrix is not None:
        cam.rig_from_camera = transform_to_pose(transform_matrix)
    
    return cam


def create_imu_calibration(imu_extrinsics, frequency: int = IMU_FREQUENCY_ACCEL) -> "cuvslam.ImuCalibration":
    """Create an IMU calibration object from RealSense extrinsics."""
    imu = cuvslam.ImuCalibration()
    imu.rig_from_imu = rig_from_imu_pose(imu_extrinsics)
    imu.gyroscope_noise_density = IMU_GYROSCOPE_NOISE_DENSITY
    imu.gyroscope_random_walk = IMU_GYROSCOPE_RANDOM_WALK
    imu.accelerometer_noise_density = IMU_ACCELEROMETER_NOISE_DENSITY
    imu.accelerometer_random_walk = IMU_ACCELEROMETER_RANDOM_WALK
    imu.frequency = frequency
    return imu


def create_vio_rig(camera_params: dict, imu_frequency: int = IMU_FREQUENCY_ACCEL) -> "cuvslam.Rig":
    """Create a VIO Rig object with cameras and IMU from RealSense parameters."""
    rig = cuvslam.Rig()
    rig.cameras = [
        create_camera(camera_params['left']['intrinsics']),
        create_camera(
            camera_params['right']['intrinsics'],
            camera_params['right']['extrinsics']
        )
    ]
    rig.imus = [create_imu_calibration(camera_params['imu']['cam_from_imu'], frequency=imu_frequency)]
    return rig


# ============================================================================
# Timestamp tracking helper
# ============================================================================

# ============================================================================
# SLAM Publisher
# ============================================================================

class SlamPublisher:
    """Runs SLAM and publishes pose data over ZeroMQ."""
    
    # SLAM tracking states
    STATE_INITIALIZING = 0
    STATE_TRACKING = 1
    STATE_LOST = 2
    STATE_RELOCALIZING = 3
    
    def __init__(self, robot_id: str, port: int = 5591, mock: bool = False):
        self.robot_id = robot_id
        self.port = port
        self.mock = mock or not (CUVSLAM_AVAILABLE and REALSENSE_AVAILABLE)
        
        # ZeroMQ setup
        self.context = zmq.Context()
        self.publisher = self.context.socket(zmq.PUB)
        self.publisher.setsockopt(zmq.SNDHWM, 100)
        self.publisher.bind(f"tcp://*:{port}")
        
        # Discovery setup
        import socket
        self.discovery_port = 5670
        self.discovery_socket = None
        self.discovery_thread = None
        
        # State
        self.running = Event()
        self.pose_topic = f"{robot_id}/slam/pose"
        self.status_topic = f"{robot_id}/slam/status"
        
        # Stats
        self.frames_processed = 0
        self.frames_dropped = 0
        self.fps = 0.0
        self.last_error = ""
        self.tracking_state = self.STATE_INITIALIZING
        
        # Velocity estimation from pose differences
        self.prev_pose_time: Optional[int] = None
        self.prev_position: Optional[np.ndarray] = None
        self.velocity: np.ndarray = np.zeros(3)
        
        # SLAM components (initialized in start())
        self.pipeline: Optional[rs.pipeline] = None  # Single unified pipeline
        self.tracker = None
        
        # IMU buffering for single-loop architecture
        # Stores (timestamp_ns, accel_xyz, gyro_xyz) tuples
        from collections import deque
        self.imu_buffer: deque = deque()
        self.latest_accel: Optional[Tuple[float, float, float]] = None
        self.latest_accel_ts: int = 0
        
        # Tracking statistics
        self.imu_measurement_count: int = 0
        self.imu_error_count: int = 0
        self.last_tracker_timestamp: int = 0
        
        # Camera info
        self.image_width = RESOLUTION[0]
        self.image_height = RESOLUTION[1]
        
        print(f"SLAM Publisher initialized")
        print(f"  Robot ID: {robot_id}")
        print(f"  Port: {port}")
        print(f"  Mode: {'MOCK' if self.mock else 'LIVE'}")
        print(f"  Topics:")
        print(f"    {self.pose_topic}")
        print(f"    {self.status_topic}")
    
    def start(self):
        """Start SLAM processing."""
        self.running.set()
        
        # Start discovery broadcasting
        self._start_discovery()
        
        if self.mock:
            self._run_mock()
        else:
            self._run_live()
    
    def _start_discovery(self):
        """Start UDP discovery broadcasting so dashboard can find us."""
        import socket
        try:
            self.discovery_socket = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            self.discovery_socket.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
            self.discovery_socket.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            
            self.discovery_thread = Thread(target=self._discovery_loop, daemon=True)
            self.discovery_thread.start()
            print(f"Discovery broadcasting on port {self.discovery_port}")
        except Exception as e:
            print(f"Warning: Failed to start discovery: {e}")
    
    def _discovery_loop(self):
        """Broadcast discovery beacon every second."""
        node_id = f"slam-{self.robot_id}"
        
        # Headers to advertise
        headers = {
            "service": "slam",
            "telemetry-port": str(self.port),
            "device": "D456",
            "topics": "slam/pose,slam/status"
        }
        
        while self.running.is_set():
            try:
                # Build binary beacon (matches Java Discovery format)
                buf = bytearray()
                
                # Signature
                buf.extend(b'OT01')
                
                # Node ID
                id_bytes = node_id.encode('utf-8')
                buf.append(len(id_bytes))
                buf.extend(id_bytes)
                
                # Port
                buf.extend(struct.pack('>H', self.port))
                
                # Headers
                buf.extend(struct.pack('>H', len(headers)))
                for key, val in headers.items():
                    key_bytes = key.encode('utf-8')
                    val_bytes = val.encode('utf-8')
                    buf.extend(struct.pack('>H', len(key_bytes)))
                    buf.extend(key_bytes)
                    buf.extend(struct.pack('>H', len(val_bytes)))
                    buf.extend(val_bytes)
                
                # Groups (empty)
                buf.extend(struct.pack('>H', 0))
                
                # Broadcast
                self.discovery_socket.sendto(bytes(buf), ('<broadcast>', self.discovery_port))
            except Exception:
                pass  # Ignore broadcast errors
            time.sleep(1.0)
    
    def stop(self):
        """Stop SLAM processing."""
        self.running.clear()
        
        if self.pipeline:
            try:
                self.pipeline.stop()
            except:
                pass
        
        # Close discovery
        if self.discovery_socket:
            try:
                self.discovery_socket.close()
            except:
                pass
        
        self.publisher.close()
        self.context.term()
        print("\nSLAM Publisher stopped")
    
    def _setup_camera_parameters(self) -> dict:
        """Set up camera parameters by starting pipeline briefly."""
        print("Reading camera calibration...")
        
        # First, find the device and query supported modes
        ctx = rs.context()
        devices = ctx.query_devices()
        if len(devices) == 0:
            raise RuntimeError("No RealSense device found")
        
        device = devices[0]
        device_name = device.get_info(rs.camera_info.name)
        print(f"  Device: {device_name}")
        
        # Enable global time for synchronized IMU/camera timestamps
        for sensor in device.query_sensors():
            try:
                if sensor.supports(rs.option.global_time_enabled):
                    sensor.set_option(rs.option.global_time_enabled, 1)
                    print(f"  Enabled global time for: {sensor.get_info(rs.camera_info.name)}")
            except Exception as e:
                pass  # Some sensors may not support it
        
        # Find supported IMU rates
        accel_fps = IMU_FREQUENCY_ACCEL
        gyro_fps = IMU_FREQUENCY_GYRO
        
        for sensor in device.sensors:
            if sensor.get_info(rs.camera_info.name) == "Motion Module":
                profiles = sensor.get_stream_profiles()
                accel_rates = []
                gyro_rates = []
                for p in profiles:
                    if p.stream_type() == rs.stream.accel:
                        accel_rates.append(p.fps())
                    elif p.stream_type() == rs.stream.gyro:
                        gyro_rates.append(p.fps())
                
                if accel_rates:
                    accel_rates = sorted(set(accel_rates), reverse=True)
                    print(f"  Available accel rates: {accel_rates}")
                    # Use highest available rate up to our target
                    for rate in accel_rates:
                        if rate <= IMU_FREQUENCY_ACCEL:
                            accel_fps = rate
                            break
                    else:
                        accel_fps = accel_rates[-1]  # Use lowest if all are higher
                
                if gyro_rates:
                    gyro_rates = sorted(set(gyro_rates), reverse=True)
                    print(f"  Available gyro rates: {gyro_rates}")
                    # Use highest available rate up to our target
                    for rate in gyro_rates:
                        if rate <= IMU_FREQUENCY_GYRO:
                            gyro_fps = rate
                            break
                    else:
                        gyro_fps = gyro_rates[-1]
        
        print(f"  Using IMU rates: accel={accel_fps}Hz, gyro={gyro_fps}Hz")
        
        # Store actual IMU frequencies for calibration and pipeline setup
        self.actual_imu_frequency = accel_fps
        self.actual_accel_fps = accel_fps
        self.actual_gyro_fps = gyro_fps
        
        config = rs.config()
        pipeline = rs.pipeline()
        
        # Configure streams for initial setup
        config.enable_stream(
            rs.stream.infrared, 1, RESOLUTION[0], RESOLUTION[1], rs.format.y8, FPS
        )
        config.enable_stream(
            rs.stream.infrared, 2, RESOLUTION[0], RESOLUTION[1], rs.format.y8, FPS
        )
        config.enable_stream(rs.stream.accel, rs.format.motion_xyz32f, accel_fps)
        config.enable_stream(rs.stream.gyro, rs.format.motion_xyz32f, gyro_fps)
        
        # Start pipeline to get intrinsics and extrinsics
        try:
            profile = pipeline.start(config)
        except Exception as e:
            # If still fails, try without specifying IMU rates
            print(f"  Warning: Failed with specified rates, trying default IMU rates...")
            config = rs.config()
            config.enable_stream(
                rs.stream.infrared, 1, RESOLUTION[0], RESOLUTION[1], rs.format.y8, FPS
            )
            config.enable_stream(
                rs.stream.infrared, 2, RESOLUTION[0], RESOLUTION[1], rs.format.y8, FPS
            )
            # Enable IMU without specifying rate (use default)
            config.enable_stream(rs.stream.accel, rs.format.motion_xyz32f)
            config.enable_stream(rs.stream.gyro, rs.format.motion_xyz32f)
            profile = pipeline.start(config)
            self.actual_imu_frequency = 200  # Assume default
        
        frames = pipeline.wait_for_frames()
        
        # Prepare camera parameters
        camera_params = {'left': {}, 'right': {}, 'imu': {}}
        
        # Find frames by type (order may vary)
        ir_left = None
        ir_right = None
        accel_frame = None
        
        for frame in frames:
            stream = frame.profile.stream_type()
            if stream == rs.stream.infrared:
                idx = frame.profile.stream_index()
                if idx == 1:
                    ir_left = frame
                elif idx == 2:
                    ir_right = frame
            elif stream == rs.stream.accel:
                accel_frame = frame
        
        if ir_left is None or ir_right is None or accel_frame is None:
            pipeline.stop()
            raise RuntimeError("Could not get all required frames for calibration")
        
        # Get extrinsics and intrinsics
        camera_params['right']['extrinsics'] = ir_right.profile.get_extrinsics_to(ir_left.profile)
        camera_params['imu']['cam_from_imu'] = accel_frame.profile.get_extrinsics_to(ir_left.profile)
        camera_params['left']['intrinsics'] = ir_left.profile.as_video_stream_profile().intrinsics
        camera_params['right']['intrinsics'] = ir_right.profile.as_video_stream_profile().intrinsics
        
        pipeline.stop()
        
        # Print calibration info
        left_intr = camera_params['left']['intrinsics']
        print(f"  Resolution: {left_intr.width}x{left_intr.height}")
        print(f"  Focal: ({left_intr.fx:.2f}, {left_intr.fy:.2f})")
        print(f"  Principal: ({left_intr.ppx:.2f}, {left_intr.ppy:.2f})")
        
        return camera_params
    
    
    
    def _estimate_velocity(self, position: np.ndarray, timestamp_ns: int):
        """Estimate velocity from pose differences."""
        if self.prev_pose_time is not None and self.prev_position is not None:
            dt = (timestamp_ns - self.prev_pose_time) * 1e-9
            if dt > 0.001:  # At least 1ms
                self.velocity = (position - self.prev_position) / dt
        
        self.prev_pose_time = timestamp_ns
        self.prev_position = position.copy()
    
    def _run_live(self):
        """Run with real RealSense + cuVSLAM using ASYNC CALLBACK architecture."""
        print("Starting RealSense VIO pipeline (Async Callback Mode)...")

        # 1. Get Calibration
        try:
            camera_params = self._setup_camera_parameters()
        except Exception as e:
            self.last_error = f"Failed to get camera calibration: {e}"
            print(f"ERROR: {self.last_error}")
            return

        # 2. Create Rig
        print("Creating VIO rig...")
        try:
            rig = create_vio_rig(camera_params, imu_frequency=self.actual_gyro_fps)
            print(f"  Cameras: {len(rig.cameras)}")
            print(f"  IMUs: {len(rig.imus)}")
            print(f"  IMU frequency: {self.actual_gyro_fps}Hz")

            # DEBUG: Log IMU extrinsics
            if rig.imus:
                imu = rig.imus[0]
                print(f"  IMU rig_from_imu translation: {imu.rig_from_imu.translation}")
                print(f"  IMU rig_from_imu rotation: {imu.rig_from_imu.rotation}")
                print(f"  IMU noise params: gyro_noise={imu.gyroscope_noise_density:.2e}, accel_noise={imu.accelerometer_noise_density:.2e}")
        except Exception as e:
            self.last_error = f"Failed to create rig: {e}"
            print(f"ERROR: {self.last_error}")
            return

        # 3. Initialize Tracker
        print("Initializing cuVSLAM tracker...")
        try:
            cfg = cuvslam.Tracker.OdometryConfig(
                async_sba=False,
                enable_observations_export=True,
                enable_landmarks_export=True,
                enable_final_landmarks_export=True,
                debug_imu_mode=False,
                odometry_mode=cuvslam.Tracker.OdometryMode.Inertial,
                horizontal_stereo_camera=True
            )
            self.tracker = cuvslam.Tracker(rig, cfg)
            print("cuVSLAM tracker ready")
        except Exception as e:
            self.last_error = f"Failed to initialize tracker: {e}"
            print(f"ERROR: {self.last_error}")
            import traceback
            traceback.print_exc()
            return

        # 4. Setup Queues for Async Data
        import queue
        self.image_queue = queue.Queue(maxsize=10)
        # Thread-safe IMU buffer
        self.imu_async_buffer = []
        self.imu_lock = __import__('threading').Lock()

        # Frame collection for building framesets
        self.frame_buffer = {}
        self.frame_lock = __import__('threading').Lock()
        self.debug_frame_count = 0

        # 5. Define The Callback
        def rs_callback(frame):
            """Called by RealSense driver thread for EVERY packet."""
            try:
                # Get stream type directly (more reliable than frame type checks)
                stream_type = frame.profile.stream_type()

                # Handle IMU (Motion streams)
                if stream_type in [rs.stream.accel, rs.stream.gyro]:
                    # Get motion data
                    motion = frame.as_motion_frame()
                    data = motion.get_motion_data()
                    ts = int(frame.timestamp * 1e6)  # ms to ns

                    with self.imu_lock:
                        if stream_type == rs.stream.accel:
                            self.imu_async_buffer.append((ts, (data.x, data.y, data.z), True))
                        elif stream_type == rs.stream.gyro:
                            self.imu_async_buffer.append((ts, (data.x, data.y, data.z), False))

                # Handle Video Frames (IR stereo)
                elif stream_type == rs.stream.infrared:
                    stream_index = frame.profile.stream_index()

                    with self.frame_lock:
                        # Group frames by timestamp (they should arrive together)
                        ts_key = int(frame.timestamp * 1e6)

                        if ts_key not in self.frame_buffer:
                            self.frame_buffer[ts_key] = {}

                        # Store frame by stream index
                        if stream_index == 1:
                            self.frame_buffer[ts_key]['ir_left'] = frame
                        elif stream_index == 2:
                            self.frame_buffer[ts_key]['ir_right'] = frame

                        # Check if we have a complete stereo pair
                        if 'ir_left' in self.frame_buffer[ts_key] and 'ir_right' in self.frame_buffer[ts_key]:
                            # Create a simple frameset-like object
                            complete_frameset = {
                                'timestamp': ts_key,
                                'ir_left': self.frame_buffer[ts_key]['ir_left'],
                                'ir_right': self.frame_buffer[ts_key]['ir_right']
                            }

                            # Clean up old buffers (keep last 10)
                            timestamps = sorted(self.frame_buffer.keys())
                            if len(timestamps) > 10:
                                for old_ts in timestamps[:-10]:
                                    del self.frame_buffer[old_ts]

                            # Queue the complete frameset
                            try:
                                self.image_queue.put_nowait(complete_frameset)
                                self.debug_frame_count += 1
                            except queue.Full:
                                # Remove oldest if queue is full
                                try:
                                    self.image_queue.get_nowait()
                                    self.image_queue.put_nowait(complete_frameset)
                                except:
                                    pass

                else:
                    # Log unknown stream types only once
                    if self.debug_frame_count < 3:
                        print(f"[CALLBACK] Unknown stream type: {stream_type}")
                        self.debug_frame_count += 1

            except Exception as e:
                # Debug: uncomment to see callback errors
                # print(f"Callback error: {e}")
                pass  # Don't crash the driver thread

        # 6. Start Pipeline with Callback
        self.pipeline = rs.pipeline()
        config = rs.config()

        # Configure IR streams - try different approach for D456
        try:
            config.enable_stream(rs.stream.infrared, 1, RESOLUTION[0], RESOLUTION[1], rs.format.y8, FPS)
            config.enable_stream(rs.stream.infrared, 2, RESOLUTION[0], RESOLUTION[1], rs.format.y8, FPS)
            print(f"Enabled IR streams at {RESOLUTION[0]}x{RESOLUTION[1]} @ {FPS}fps")
        except Exception as e:
            print(f"Failed to enable IR streams: {e}")
            # Try without specifying resolution/format
            try:
                config.enable_stream(rs.stream.infrared, 1)
                config.enable_stream(rs.stream.infrared, 2)
                print("Enabled IR streams with default settings")
            except Exception as e2:
                print(f"Failed to enable IR streams even with defaults: {e2}")

        # Configure IMU streams
        try:
            config.enable_stream(rs.stream.accel, rs.format.motion_xyz32f, self.actual_accel_fps)
            config.enable_stream(rs.stream.gyro, rs.format.motion_xyz32f, self.actual_gyro_fps)
            print(f"Enabled IMU streams: accel@{self.actual_accel_fps}Hz, gyro@{self.actual_gyro_fps}Hz")
        except Exception as e:
            print(f"Failed to enable IMU streams: {e}")

        print("Starting pipeline in callback mode...")
        profile = self.pipeline.start(config, rs_callback)

        # Log what streams are actually enabled
        print("Enabled streams:")
        for stream_profile in profile.get_streams():
            stream_type = stream_profile.stream_type()
            stream_index = stream_profile.stream_index()
            fps = stream_profile.fps()
            format_type = stream_profile.format()
            print(f"  - {stream_type} (index {stream_index}) @ {fps}fps {format_type}")

        # Start status publisher
        status_thread = Thread(target=self._publish_status_loop, daemon=True)
        status_thread.start()

        print("=" * 60)
        print("SLAM tracking active (Async Callback VIO)")
        print("=" * 60)

        # Tracking state vars
        last_accel = None
        last_print_time = time.time()
        poses_published = 0
        prev_timestamp: Optional[int] = None
        frame_intervals: List[float] = []
        trajectory: List[np.ndarray] = []

        # Quality metrics
        consecutive_lost_frames = 0
        last_good_position: Optional[np.ndarray] = None
        total_distance = 0.0
        low_observation_frames = 0
        position_jump_warnings = 0

        # Thresholds
        MIN_OBSERVATIONS_GOOD = 100
        MIN_OBSERVATIONS_WARN = 50
        MAX_POSITION_JUMP = 1.0

        # Warmup
        WARMUP_FRAMES = 60
        frames_since_start = 0
        warmup_complete = False

        print("[VIO] Starting main loop...")
        print(f"[VIO] IMU frequencies - Accel: {self.actual_accel_fps}Hz, Gyro: {self.actual_gyro_fps}Hz")
        print(f"[VIO] IMU noise params - Gyro noise: {IMU_GYROSCOPE_NOISE_DENSITY:.2e}, Accel noise: {IMU_ACCELEROMETER_NOISE_DENSITY:.2e}")

        frame_wait_count = 0
        while self.running.is_set():
            try:
                # Block waiting for next image set (keeps loop at 30Hz)
                try:
                    frames = self.image_queue.get(timeout=1.0)
                    frame_wait_count = 0  # Reset counter on success
                except queue.Empty:
                    frame_wait_count += 1
                    if frame_wait_count % 10 == 0:  # Log every 10 seconds
                        print(f"[MAIN] Waiting for frames... ({frame_wait_count}s)")
                        print(f"[MAIN] IMU buffer size: {len(self.imu_async_buffer)}")
                        print(f"[MAIN] Frame buffer keys: {list(self.frame_buffer.keys()) if hasattr(self, 'frame_buffer') else 'None'}")
                    continue

                # Extract frames from our frameset dictionary
                ir_left = frames.get('ir_left')
                ir_right = frames.get('ir_right')
                if not ir_left or not ir_right:
                    self.frames_dropped += 1
                    continue

                current_timestamp = frames['timestamp']

                # --- CRITICAL: FETCH ALL BUFFERED IMU DATA ---
                imu_batch = []
                with self.imu_lock:
                    # Swap buffers to minimize lock time
                    imu_batch = self.imu_async_buffer
                    self.imu_async_buffer = []

                # Sort by timestamp to be safe (though usually ordered)
                imu_batch.sort(key=lambda x: x[0])

                # Process IMU Batch
                # RealSense sends accel and gyro separately. We need to combine them.
                # Strategy: Cache latest accel, emit measurement when we get gyro
                imu_registered = 0
                for ts, data, is_accel in imu_batch:
                    if is_accel:
                        last_accel = data
                    else:
                        # It's gyro. If we have accel, create measurement
                        if last_accel is not None:
                            # DEBUG: Check if accel data is in g units
                            accel_mag = (last_accel[0]**2 + last_accel[1]**2 + last_accel[2]**2)**0.5
                            if accel_mag < 5.0:  # Less than 0.5g suggests g units
                                accel_data = (last_accel[0] * 9.80665, last_accel[1] * 9.80665, last_accel[2] * 9.80665)
                            else:
                                accel_data = last_accel

                            meas = cuvslam.ImuMeasurement()
                            meas.timestamp_ns = ts
                            meas.linear_accelerations = list(accel_data)
                            meas.angular_velocities = list(data)

                            try:
                                self.tracker.register_imu_measurement(0, meas)
                                self.imu_measurement_count += 1
                                imu_registered += 1
                                self.last_tracker_timestamp = ts
                            except Exception as e:
                                self.imu_error_count += 1
                                if self.imu_error_count <= 10:
                                    print(f"[IMU] Register error #{self.imu_error_count}: {e}")

                # DEBUG: Log IMU batch info
                if self.frames_processed % 30 == 0:
                    print(f"[IMU] Batch processed: {len(imu_batch)} packets, registered: {imu_registered}")

                # --- Visual Tracking ---
                images = (np.asanyarray(ir_left.get_data()), np.asanyarray(ir_right.get_data()))

                # Track
                odom_pose = None
                try:
                    odom_pose_estimate, slam_pose = self.tracker.track(current_timestamp, images)
                    self.last_tracker_timestamp = current_timestamp

                    if odom_pose_estimate.world_from_rig is not None:
                        odom_pose = odom_pose_estimate.world_from_rig.pose
                    else:
                        if self.frames_processed % 30 == 0:
                            print(f"[TRACK] No pose estimate at frame {self.frames_processed}")
                except Exception as e:
                    if self.frames_processed < 10:
                        print(f"\n[TRACK] Error: {e}")
                    elif self.frames_processed % 30 == 0:
                        print(f"[TRACK] Continuing after error at frame {self.frames_processed}: {str(e)[:50]}...")

                self.frames_processed += 1

                # Handle tracking loss
                if odom_pose is None:
                    consecutive_lost_frames += 1
                    self.tracking_state = self.STATE_LOST
                    if consecutive_lost_frames == 1:
                        print(f"\n⚠️  Visual tracking LOST")
                    continue

                # Tracking recovered
                if consecutive_lost_frames > 0:
                    print(f"\n✓ Tracking RECOVERED after {consecutive_lost_frames} frames")
                    consecutive_lost_frames = 0

                self.tracking_state = self.STATE_TRACKING
                frames_since_start += 1

                # Warmup period
                if not warmup_complete:
                    if frames_since_start < WARMUP_FRAMES:
                        if frames_since_start == 1:
                            print(f"[WARMUP] Initializing ({WARMUP_FRAMES} frames)...")
                        continue
                    else:
                        warmup_complete = True
                        print(f"[WARMUP] Complete")
                        last_good_position = None

                # Calculate FPS
                if prev_timestamp is not None:
                    interval_ns = current_timestamp - prev_timestamp
                    if interval_ns > 0:
                        frame_intervals.append(interval_ns)
                        if len(frame_intervals) > 30:
                            frame_intervals.pop(0)
                        avg_interval = sum(frame_intervals) / len(frame_intervals) * 1e-9
                        self.fps = 1.0 / avg_interval if avg_interval > 0 else 0

                prev_timestamp = current_timestamp

                # Extract pose
                t = odom_pose.translation
                r = odom_pose.rotation
                position = np.array([float(t[0]), float(t[1]), float(t[2])])
                qx, qy, qz, qw = float(r[0]), float(r[1]), float(r[2]), float(r[3])

                trajectory.append(position)
                self._estimate_velocity(position, current_timestamp)

                # Get observations and gravity
                gravity = None
                num_observations = 0
                try:
                    gravity = self.tracker.get_last_gravity()
                    if gravity is not None and self.frames_processed % 60 == 0:
                        g_mag = (gravity[0]**2 + gravity[1]**2 + gravity[2]**2)**0.5
                        print(f"[GRAVITY] Vector: [{gravity[0]:.3f}, {gravity[1]:.3f}, {gravity[2]:.3f}] Magnitude: {g_mag:.3f}")
                except Exception as e:
                    if self.frames_processed % 60 == 0:
                        print(f"[GRAVITY] Failed to get gravity: {e}")
                try:
                    observations = self.tracker.get_last_observations(0)
                    num_observations = len(observations)
                except Exception as e:
                    if self.frames_processed % 60 == 0:
                        print(f"[OBS] Failed to get observations: {e}")

                # Track distance
                if last_good_position is not None:
                    jump = np.linalg.norm(position - last_good_position)
                    if jump < 3.0:
                        total_distance += jump
                        last_good_position = position.copy()
                    elif position_jump_warnings < 5:
                        position_jump_warnings += 1
                        print(f"\n⚠️  Position jump: {jump:.2f}m")
                else:
                    last_good_position = position.copy()

                # Quality assessment
                if num_observations >= MIN_OBSERVATIONS_GOOD:
                    quality = "GOOD"
                    confidence = 0.95
                elif num_observations >= MIN_OBSERVATIONS_WARN:
                    quality = "OK"
                    confidence = 0.7
                else:
                    quality = "LOW"
                    confidence = 0.4

                # Create and publish pose
                pose = SlamPose(
                    robot_id=self.robot_id,
                    timestamp_ns=current_timestamp,
                    x=float(position[0]),
                    y=float(position[1]),
                    z=float(position[2]),
                    qw=qw, qx=qx, qy=qy, qz=qz,
                    vx=float(self.velocity[0]),
                    vy=float(self.velocity[1]),
                    vz=float(self.velocity[2]),
                    wx=0.0, wy=0.0, wz=0.0,
                    state=self.tracking_state,
                    confidence=confidence,
                    tracked_features=num_observations,
                    map_points=0
                )

                self.publisher.send_multipart([
                    self.pose_topic.encode(),
                    pose.to_bytes()
                ])
                poses_published += 1

                # Print status every second
                now = time.time()
                if now - last_print_time >= 1.0:
                    # Determine mode and IMU status
                    mode_str = "VO"
                    imu_str = f" | IMU:-- ({self.imu_measurement_count}reg)"

                    if gravity is not None:
                        g_mag = np.sqrt(gravity[0]**2 + gravity[1]**2 + gravity[2]**2)
                        mode_str = "VIO"
                        imu_str = f" | IMU:OK(g={g_mag:.1f})"

                        # DEBUG: Log VIO initialization
                        if not hasattr(self, '_vio_initialized'):
                            self._vio_initialized = True
                            print(f"\n✅ VIO INITIALIZED! Gravity magnitude: {g_mag:.3f}")
                            print(f"   IMU measurements registered: {self.imu_measurement_count}")
                            print(f"   IMU errors: {self.imu_error_count}")
                    else:
                        mode_str = "VO"
                        # Reset VIO flag if gravity disappears
                        if hasattr(self, '_vio_initialized'):
                            delattr(self, '_vio_initialized')
                            print(f"\n⚠️ VIO LOST - Fell back to VO mode")

                    status_icon = "✓" if quality == "GOOD" else ("○" if quality == "OK" else "⚠")
                    print(f"\r[{mode_str}] {status_icon} ({position[0]:5.2f},{position[1]:5.2f},{position[2]:5.2f}) | "
                          f"FPS:{self.fps:4.0f} | Obs:{num_observations:3d} | Q:{quality}{imu_str} | "
                          f"Dist:{total_distance:5.1f}m    ", end='', flush=True)
                    last_print_time = now

            except Exception as e:
                self.last_error = str(e)
                print(f"\nSLAM error: {e}")
                import traceback
                traceback.print_exc()
                time.sleep(0.1)
    
    def _run_mock(self):
        """Run mock SLAM for testing without hardware."""
        print("Running in MOCK mode - generating synthetic poses")
        
        # Status publisher thread
        status_thread = Thread(target=self._publish_status_loop, daemon=True)
        status_thread.start()
        
        # Generate circular path
        t = 0.0
        radius = 2.0
        speed = 0.5  # rad/s
        
        while self.running.is_set():
            t0 = time.perf_counter()
            
            # Generate pose on circular path
            x = radius * np.cos(t * speed)
            y = radius * np.sin(t * speed)
            z = 0.5 + 0.1 * np.sin(t * speed * 2)  # slight bobbing
            
            # Heading tangent to circle
            theta = t * speed + np.pi / 2
            qw = np.cos(theta / 2)
            qz = np.sin(theta / 2)
            
            pose = SlamPose(
                robot_id=self.robot_id,
                timestamp_ns=int(time.time() * 1e9),
                x=x, y=y, z=z,
                qw=qw, qx=0.0, qy=0.0, qz=qz,
                vx=float(-radius * speed * np.sin(t * speed)),
                vy=float(radius * speed * np.cos(t * speed)),
                state=1,  # TRACKING
                confidence=0.95,
                tracked_features=150 + int(20 * np.sin(t)),
                map_points=500 + int(50 * np.sin(t * 0.5))
            )
            
            # Publish
            self.publisher.send_multipart([
                self.pose_topic.encode(),
                pose.to_bytes()
            ])
            
            self.frames_processed += 1
            t += 1.0 / 30.0  # 30 Hz
            
            # Maintain ~30 Hz
            elapsed = time.perf_counter() - t0
            sleep_time = max(0, (1.0 / 30.0) - elapsed)
            time.sleep(sleep_time)
            
            self.fps = 30.0
    
    def _publish_status_loop(self):
        """Publish status at 1 Hz."""
        while self.running.is_set():
            status = SlamStatus(
                robot_id=self.robot_id,
                timestamp=int(time.time() * 1000),
                state=self.tracking_state,
                is_running=self.running.is_set(),
                fps=self.fps,
                latency_ms=1000.0 / self.fps if self.fps > 0 else 0,
                frames_processed=self.frames_processed,
                frames_dropped=self.frames_dropped,
                total_keyframes=0,
                total_map_points=0,
                camera_model="D456" if not self.mock else "Mock",
                image_width=self.image_width,
                image_height=self.image_height,
                last_error=self.last_error
            )
            
            self.publisher.send_multipart([
                self.status_topic.encode(),
                status.to_bytes()
            ])
            
            time.sleep(1.0)


# ============================================================================
# Main
# ============================================================================

def main():
    parser = argparse.ArgumentParser(description="OneTouch SLAM Publisher")
    parser.add_argument("--robot-id", default="farmbot-1", help="Robot identifier")
    parser.add_argument("--port", type=int, default=5591, help="ZMQ publisher port")
    parser.add_argument("--mock", action="store_true", help="Run in mock mode")
    args = parser.parse_args()
    
    print("=" * 60)
    print("  OneTouch SLAM Publisher")
    print("=" * 60)
    
    # Warm up GPU if available
    if CUVSLAM_AVAILABLE:
        try:
            print("Warming up GPU...")
            cuvslam.warm_up_gpu()
            version = cuvslam.get_version()
            print(f"cuVSLAM version: {version[0]} ({version[1]}.{version[2]})")
        except Exception as e:
            print(f"GPU warmup failed: {e}")
    
    slam = SlamPublisher(
        robot_id=args.robot_id,
        port=args.port,
        mock=args.mock
    )
    
    # Handle Ctrl+C
    def signal_handler(sig, frame):
        print("\nShutting down...")
        slam.stop()
        sys.exit(0)
    
    signal.signal(signal.SIGINT, signal_handler)
    signal.signal(signal.SIGTERM, signal_handler)
    
    try:
        slam.start()
    except KeyboardInterrupt:
        pass
    finally:
        slam.stop()


if __name__ == "__main__":
    main()
