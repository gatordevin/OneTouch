#!/usr/bin/env python3
"""
OneTouch RealSense Sensor Server

Lightweight HTTP server for RealSense D455/D456 camera.
Based on proven test_realsense.py patterns.

Usage:
    python3 realsense_server.py [--port PORT]

Endpoints:
    GET  /image/color      - Latest RGB frame (JPEG)
    GET  /image/depth      - Latest depth frame (colorized PNG)
    GET  /image/ir         - Latest IR frame (PNG)
    GET  /imu              - Latest IMU reading (JSON)
    GET  /imu/stream       - Server-Sent Events stream of IMU data
    GET  /info             - Camera info and status (JSON)
    GET  /                 - Simple web UI
"""

import argparse
import json
import signal
import sys
import threading
import time
from dataclasses import dataclass, asdict
from http.server import HTTPServer, BaseHTTPRequestHandler
from socketserver import ThreadingMixIn
from typing import Optional, Tuple
import io

import numpy as np

try:
    import pyrealsense2 as rs
    REALSENSE_AVAILABLE = True
except ImportError:
    REALSENSE_AVAILABLE = False
    print("ERROR: pyrealsense2 not available")

try:
    from PIL import Image
    PIL_AVAILABLE = True
except ImportError:
    PIL_AVAILABLE = False
    print("WARNING: PIL not available, using basic encoding")


# ============================================================================
# Data Types
# ============================================================================

@dataclass
class IMUReading:
    timestamp_ms: float
    accel_x: float
    accel_y: float
    accel_z: float
    gyro_x: float
    gyro_y: float
    gyro_z: float
    
    def to_json(self) -> str:
        return json.dumps(asdict(self), separators=(',', ':'))


@dataclass
class CameraInfo:
    name: str
    serial: str
    firmware: str
    usb_type: str
    resolution: Tuple[int, int]
    fps: int
    imu_accel_fps: int
    imu_gyro_fps: int


# ============================================================================
# RealSense Manager (based on working test_realsense.py)
# ============================================================================

class RealSenseManager:
    """Manages RealSense camera using proven patterns from test script."""
    
    def __init__(self):
        self.running = False
        self.pipeline: Optional[rs.pipeline] = None
        self._motion_sensor = None  # Separate sensor for high-rate IMU
        self.camera_info: Optional[CameraInfo] = None
        
        # Thread-safe frame storage
        self._lock = threading.Lock()
        self._color_frame: Optional[np.ndarray] = None
        self._depth_frame: Optional[np.ndarray] = None
        self._ir_frame: Optional[np.ndarray] = None
        
        # IMU data
        self._imu_lock = threading.Lock()
        self._latest_imu: Optional[IMUReading] = None
        self._last_accel = (0.0, 0.0, 0.0)
        self._last_accel_ts = 0.0
        self._imu_subscribers = []
        
        # Stats
        self.frames_captured = 0
        self.imu_readings = 0
        self.start_time = 0
        
    def start(self, preferred_serial: str = None) -> bool:
        """Start the RealSense pipeline."""
        if not REALSENSE_AVAILABLE:
            print("ERROR: pyrealsense2 not available")
            return False
            
        try:
            # Find all devices
            ctx = rs.context()
            devices = ctx.query_devices()
            if len(devices) == 0:
                print("ERROR: No RealSense device found!")
                return False
            
            # List all devices
            print(f"\nFound {len(devices)} RealSense device(s):")
            device_list = []
            for i, dev in enumerate(devices):
                name = dev.get_info(rs.camera_info.name)
                serial = dev.get_info(rs.camera_info.serial_number)
                usb = dev.get_info(rs.camera_info.usb_type_descriptor)
                is_usb3 = usb.startswith("3")
                device_list.append((dev, name, serial, usb, is_usb3))
                marker = "✅" if is_usb3 else "⚠️"
                print(f"  [{i}] {marker} {name} (Serial: {serial}, USB: {usb})")
            
            # Select best device: prefer USB 3.x, then D456 over D455
            device = None
            
            # If preferred serial specified, use that
            if preferred_serial:
                for dev, name, serial, usb, is_usb3 in device_list:
                    if serial == preferred_serial:
                        device = dev
                        print(f"\n→ Using specified device: {serial}")
                        break
            
            # Otherwise auto-select best device
            if device is None:
                # First try: D456 on USB 3.x
                for dev, name, serial, usb, is_usb3 in device_list:
                    if "D456" in name and is_usb3:
                        device = dev
                        print(f"\n→ Auto-selected D456 on USB 3.x: {serial}")
                        break
                
                # Second try: Any device on USB 3.x
                if device is None:
                    for dev, name, serial, usb, is_usb3 in device_list:
                        if is_usb3:
                            device = dev
                            print(f"\n→ Auto-selected USB 3.x device: {name} ({serial})")
                            break
                
                # Fallback: First device
                if device is None:
                    device = device_list[0][0]
                    print(f"\n→ Using first device: {device_list[0][1]} ({device_list[0][2]})")
            
            device_name = device.get_info(rs.camera_info.name)
            device_serial = device.get_info(rs.camera_info.serial_number)
            device_firmware = device.get_info(rs.camera_info.firmware_version)
            device_usb = device.get_info(rs.camera_info.usb_type_descriptor)
            
            print(f"\nUsing: {device_name}")
            print(f"  Serial: {device_serial}")
            print(f"  Firmware: {device_firmware}")
            print(f"  USB Type: {device_usb}")
            
            # Determine USB 2 vs USB 3
            is_usb3 = device_usb.startswith("3")
            
            if is_usb3:
                print(f"  ✅ USB 3.x - Full bandwidth available")
            else:
                print(f"  ⚠️ USB 2.x - Limited bandwidth, using IR + IMU only")
            
            # Configure pipeline based on USB type
            self.pipeline = rs.pipeline()
            config = rs.config()
            config.enable_device(device_serial)
            
            if is_usb3:
                # USB 3: Full configuration
                res = (640, 480)
                fps = 30
                config.enable_stream(rs.stream.depth, res[0], res[1], rs.format.z16, fps)
                config.enable_stream(rs.stream.color, res[0], res[1], rs.format.rgb8, fps)
                config.enable_stream(rs.stream.infrared, 1, res[0], res[1], rs.format.y8, fps)
            else:
                # USB 2: IR stereo only (proven to work from test script)
                res = (848, 480)
                fps = 30
                config.enable_stream(rs.stream.infrared, 1, res[0], res[1], rs.format.y8, fps)
                config.enable_stream(rs.stream.infrared, 2, res[0], res[1], rs.format.y8, fps)
            
            # DON'T enable IMU in pipeline - we'll access motion sensor directly for high rate
            # config.enable_stream(rs.stream.accel, rs.format.motion_xyz32f, 400)
            # config.enable_stream(rs.stream.gyro, rs.format.motion_xyz32f, 400)
            
            print(f"\n[CONFIG] Starting pipeline: {res[0]}x{res[1]} @ {fps}fps (video only)")
            
            # Start pipeline (video only)
            profile = self.pipeline.start(config)
            device = profile.get_device()
            
            # Disable IR emitter for better stereo matching
            try:
                depth_sensor = device.query_sensors()[0]
                if depth_sensor.supports(rs.option.emitter_enabled):
                    depth_sensor.set_option(rs.option.emitter_enabled, 0)
                    print("  IR emitter disabled")
            except Exception:
                pass
            
            # Start motion sensor separately with callback for HIGH-RATE IMU
            self._motion_sensor = None
            for sensor in device.query_sensors():
                if sensor.is_motion_sensor():
                    self._motion_sensor = sensor
                    print("  Starting motion sensor with callback (200-400Hz)...")
                    
                    # Configure motion streams
                    motion_profiles = []
                    for sp in sensor.get_stream_profiles():
                        if sp.stream_type() == rs.stream.accel:
                            motion_profiles.append(sp)
                        elif sp.stream_type() == rs.stream.gyro:
                            motion_profiles.append(sp)
                    
                    # Start motion sensor with our callback
                    if motion_profiles:
                        sensor.open(motion_profiles)
                        sensor.start(self._imu_callback)
                        print(f"  ✅ Motion sensor started ({len(motion_profiles)} streams)")
                    break
            
            # Store camera info
            imu_rate = 200 if self._motion_sensor else 0
            self.camera_info = CameraInfo(
                name=device_name,
                serial=device_serial,
                firmware=device_firmware,
                usb_type=device_usb,
                resolution=res,
                fps=fps,
                imu_accel_fps=imu_rate,
                imu_gyro_fps=imu_rate
            )
            
            # Test frame capture
            print("\n[TEST] Capturing test frames...")
            try:
                for i in range(3):
                    frames = self.pipeline.wait_for_frames(timeout_ms=2000)
                    print(f"  Frame {i+1}: Got {frames.size()} sub-frames")
                print("  ✅ Frame capture working!")
            except Exception as e:
                print(f"  ❌ Frame capture failed: {e}")
                self.pipeline.stop()
                return False
            
            # Start capture thread
            self.running = True
            self.start_time = time.time()
            self._capture_thread = threading.Thread(target=self._capture_loop, daemon=True)
            self._capture_thread.start()
            
            print("\n✅ RealSense pipeline started successfully!")
            return True
            
        except Exception as e:
            print(f"ERROR: Failed to start RealSense: {e}")
            import traceback
            traceback.print_exc()
            return False
    
    def _imu_callback(self, frame):
        """Callback for high-rate IMU data (called at 200-400Hz)."""
        try:
            stream_type = frame.profile.stream_type()
            
            if stream_type == rs.stream.accel:
                motion = frame.as_motion_frame()
                data = motion.get_motion_data()
                self._last_accel = (data.x, data.y, data.z)
                self._last_accel_ts = frame.timestamp
                
            elif stream_type == rs.stream.gyro:
                motion = frame.as_motion_frame()
                data = motion.get_motion_data()
                
                # Emit combined IMU reading
                imu = IMUReading(
                    timestamp_ms=frame.timestamp,
                    accel_x=self._last_accel[0],
                    accel_y=self._last_accel[1],
                    accel_z=self._last_accel[2],
                    gyro_x=data.x,
                    gyro_y=data.y,
                    gyro_z=data.z
                )
                
                with self._imu_lock:
                    self._latest_imu = imu
                    self.imu_readings += 1
                    for cb in self._imu_subscribers:
                        try:
                            cb(imu)
                        except:
                            pass
        except:
            pass
    
    def _capture_loop(self):
        """Background thread that captures video frames (IMU handled by callback)."""
        print("[CAPTURE] Starting capture loop (video only, IMU via callback)...")
        last_log_time = time.time()
        last_frame_count = 0
        last_imu_count = 0
        
        while self.running:
            try:
                # Wait for video frames only
                frames = self.pipeline.wait_for_frames(timeout_ms=100)
                
                if frames:
                    # Get video frames
                    ir_frame = frames.get_infrared_frame(1)
                    depth_frame = frames.get_depth_frame()
                    color_frame = frames.get_color_frame()
                    
                    # Store IR frame
                    if ir_frame:
                        with self._lock:
                            self._ir_frame = np.asanyarray(ir_frame.get_data())
                            self.frames_captured += 1
                    
                    # Store depth frame
                    if depth_frame:
                        with self._lock:
                            self._depth_frame = np.asanyarray(depth_frame.get_data())
                    
                    # Store color frame
                    if color_frame:
                        with self._lock:
                            self._color_frame = np.asanyarray(color_frame.get_data())
                
                # Log progress periodically (every 30 seconds)
                now = time.time()
                if now - last_log_time >= 30.0:
                    delta_t = now - last_log_time
                    fps = (self.frames_captured - last_frame_count) / delta_t
                    imu_hz = (self.imu_readings - last_imu_count) / delta_t
                    print(f"[STATUS] Video: {fps:.1f} fps | IMU: {imu_hz:.0f} Hz")
                    last_log_time = now
                    last_frame_count = self.frames_captured
                    last_imu_count = self.imu_readings
                    
            except Exception as e:
                if self.running:
                    err_str = str(e).lower()
                    if "timeout" not in err_str and "didn't arrive" not in err_str:
                        print(f"[CAPTURE] Error: {e}")
    
    def stop(self):
        """Stop the pipeline and motion sensor."""
        self.running = False
        
        # Stop motion sensor first
        if hasattr(self, '_motion_sensor') and self._motion_sensor:
            try:
                self._motion_sensor.stop()
                self._motion_sensor.close()
            except:
                pass
        
        # Stop pipeline
        if self.pipeline:
            try:
                self.pipeline.stop()
            except:
                pass
        print("RealSense pipeline stopped")
    
    def get_color_frame(self) -> Optional[np.ndarray]:
        with self._lock:
            return self._color_frame.copy() if self._color_frame is not None else None
    
    def get_depth_frame(self) -> Optional[np.ndarray]:
        with self._lock:
            return self._depth_frame.copy() if self._depth_frame is not None else None
    
    def get_ir_frame(self) -> Optional[np.ndarray]:
        with self._lock:
            return self._ir_frame.copy() if self._ir_frame is not None else None
    
    def get_imu(self) -> Optional[IMUReading]:
        with self._imu_lock:
            return self._latest_imu
    
    def subscribe_imu(self, callback):
        with self._imu_lock:
            self._imu_subscribers.append(callback)
    
    def unsubscribe_imu(self, callback):
        with self._imu_lock:
            if callback in self._imu_subscribers:
                self._imu_subscribers.remove(callback)
    
    def get_stats(self) -> dict:
        uptime = time.time() - self.start_time if self.start_time else 0
        return {
            "uptime_s": round(uptime, 1),
            "frames_captured": self.frames_captured,
            "imu_readings": self.imu_readings,
            "frame_fps": round(self.frames_captured / uptime, 1) if uptime > 0 else 0,
            "imu_hz": round(self.imu_readings / uptime, 1) if uptime > 0 else 0
        }


# ============================================================================
# HTTP Handler
# ============================================================================

class SensorHTTPHandler(BaseHTTPRequestHandler):
    rs_manager: Optional[RealSenseManager] = None
    
    def log_message(self, format, *args):
        pass  # Suppress default logging, we log in do_GET
    
    def send_cors_headers(self):
        self.send_header('Access-Control-Allow-Origin', '*')
        self.send_header('Access-Control-Allow-Methods', 'GET, OPTIONS')
    
    def do_OPTIONS(self):
        self.send_response(200)
        self.send_cors_headers()
        self.end_headers()
    
    def do_GET(self):
        path = self.path.split('?')[0]
        client = self.client_address[0]
        
        # Only log non-image requests (streams and info)
        if '/image/' not in path or path.endswith('/stream'):
            print(f"[HTTP] {client} - {path}")
        
        try:
            if path == '/':
                self._serve_index()
            elif path == '/image/color':
                self._serve_color_image()
            elif path == '/image/depth':
                self._serve_depth_image()
            elif path == '/image/ir':
                self._serve_ir_image()
            elif path == '/image/stream':
                self._serve_mjpeg_stream()
            elif path == '/imu':
                self._serve_imu()
            elif path == '/imu/stream':
                self._serve_imu_stream()
            elif path == '/info':
                self._serve_info()
            else:
                self.send_response(404)
                self.end_headers()
                self.wfile.write(b'Not Found')
        except BrokenPipeError:
            pass  # Client disconnected
        except Exception as e:
            print(f"[HTTP] ERROR on {path}: {e}")
            import traceback
            traceback.print_exc()
            try:
                self.send_response(500)
                self.send_header('Content-Type', 'text/plain')
                self.end_headers()
                self.wfile.write(str(e).encode())
            except:
                pass
    
    def _serve_index(self):
        html = '''<!DOCTYPE html>
<html>
<head>
    <title>RealSense Sensor Server</title>
    <style>
        body { font-family: system-ui; max-width: 1000px; margin: 0 auto; padding: 20px; background: #1a1a2e; color: #eee; }
        h1 { color: #00d4ff; }
        .card { background: #16213e; padding: 20px; border-radius: 10px; margin: 15px 0; }
        .grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(300px, 1fr)); gap: 15px; }
        img { max-width: 100%; border-radius: 8px; background: #000; }
        button { background: #00d4ff; color: #000; border: none; padding: 10px 20px; border-radius: 5px; cursor: pointer; margin: 5px; }
        .imu { font-family: monospace; font-size: 14px; }
        #graph { height: 150px; background: #0f0f23; border-radius: 8px; }
    </style>
</head>
<body>
    <h1>🎥 RealSense Sensor Server</h1>
    <div class="card"><div id="info">Loading...</div></div>
    <div class="grid">
        <div class="card">
            <h3>IR / Color</h3>
            <img id="colorImg" src="/image/stream" onerror="this.src='/image/color'">
            <br><button onclick="document.getElementById('colorImg').src='/image/stream?'+Date.now()">Reconnect Stream</button>
        </div>
        <div class="card">
            <h3>Depth</h3>
            <img id="depthImg" src="/image/depth">
            <br><button onclick="refreshImg('depthImg', '/image/depth')">Refresh</button>
        </div>
    </div>
    <div class="card">
        <h3>IMU (Live)</h3>
        <div class="imu">
            Accel: <span id="ax">--</span>, <span id="ay">--</span>, <span id="az">--</span> m/s² | 
            Gyro: <span id="gx">--</span>, <span id="gy">--</span>, <span id="gz">--</span> rad/s |
            <span id="imuHz">--</span> Hz
        </div>
        <canvas id="graph"></canvas>
    </div>
    <script>
        fetch('/info').then(r=>r.json()).then(d=>{
            document.getElementById('info').innerHTML = `<b>${d.camera?.name||'Unknown'}</b> | USB: ${d.camera?.usb_type||'?'} | ${d.camera?.resolution?.[0]}x${d.camera?.resolution?.[1]} @ ${d.camera?.fps}fps | IMU: ${d.camera?.imu_accel_fps}Hz`;
        });
        function refreshImg(id, url) { document.getElementById(id).src = url + '?' + Date.now(); }
        setInterval(()=>{ refreshImg('depthImg','/image/depth'); }, 200);  // Only refresh depth, color uses MJPEG stream
        
        let imuCount=0, lastTime=Date.now(), history=[];
        const canvas=document.getElementById('graph'), ctx=canvas.getContext('2d');
        canvas.width=canvas.offsetWidth; canvas.height=150;
        
        const evtSource = new EventSource('/imu/stream');
        evtSource.onmessage = e => {
            const d = JSON.parse(e.data);
            document.getElementById('ax').textContent = d.accel_x.toFixed(2);
            document.getElementById('ay').textContent = d.accel_y.toFixed(2);
            document.getElementById('az').textContent = d.accel_z.toFixed(2);
            document.getElementById('gx').textContent = d.gyro_x.toFixed(2);
            document.getElementById('gy').textContent = d.gyro_y.toFixed(2);
            document.getElementById('gz').textContent = d.gyro_z.toFixed(2);
            imuCount++;
            if(Date.now()-lastTime>=1000){document.getElementById('imuHz').textContent=imuCount;imuCount=0;lastTime=Date.now();}
            history.push([d.accel_x,d.accel_y,d.accel_z]);
            if(history.length>200)history.shift();
            ctx.fillStyle='#0f0f23';ctx.fillRect(0,0,canvas.width,canvas.height);
            ctx.strokeStyle='#333';ctx.beginPath();ctx.moveTo(0,75);ctx.lineTo(canvas.width,75);ctx.stroke();
            ['#ff6b6b','#4ecdc4','#ffe66d'].forEach((c,i)=>{
                ctx.strokeStyle=c;ctx.beginPath();
                history.forEach((p,j)=>{const x=j/200*canvas.width,y=75-p[i]*5;j?ctx.lineTo(x,y):ctx.moveTo(x,y);});
                ctx.stroke();
            });
        };
    </script>
</body>
</html>'''
        self.send_response(200)
        self.send_header('Content-Type', 'text/html')
        self.send_cors_headers()
        self.end_headers()
        self.wfile.write(html.encode())
    
    # Image settings
    IMAGE_SCALE = 0.5  # Downscale to 50% for faster streaming
    JPEG_QUALITY = 70
    
    def _serve_color_image(self):
        start_time = time.time()
        
        if not self.rs_manager:
            self.send_response(503)
            self.end_headers()
            return
        
        # Try color first, fall back to IR
        frame = self.rs_manager.get_color_frame()
        if frame is None:
            frame = self.rs_manager.get_ir_frame()
            if frame is not None:
                # Convert grayscale to RGB
                frame = np.stack([frame, frame, frame], axis=-1)
        
        if frame is None:
            self.send_response(503)
            self.send_header('Content-Type', 'text/plain')
            self.end_headers()
            self.wfile.write(b'No frame available')
            return
        
        if PIL_AVAILABLE:
            img = Image.fromarray(frame)
            # Downscale for faster streaming
            new_size = (int(img.width * self.IMAGE_SCALE), int(img.height * self.IMAGE_SCALE))
            img = img.resize(new_size, Image.Resampling.BILINEAR)
            buf = io.BytesIO()
            img.save(buf, format='JPEG', quality=self.JPEG_QUALITY)
            data = buf.getvalue()
        else:
            data = frame.tobytes()
        
        encode_time = (time.time() - start_time) * 1000
        
        self.send_response(200)
        self.send_header('Content-Type', 'image/jpeg')
        self.send_header('Content-Length', str(len(data)))
        self.send_header('X-Encode-Time-Ms', f'{encode_time:.1f}')
        self.send_header('X-Frame-Size', f'{new_size[0]}x{new_size[1]}' if PIL_AVAILABLE else 'original')
        self.send_cors_headers()
        self.end_headers()
        self.wfile.write(data)
    
    def _serve_depth_image(self):
        if not self.rs_manager:
            self.send_response(503)
            self.end_headers()
            return
        
        frame = self.rs_manager.get_depth_frame()
        if frame is None:
            self.send_response(503)
            self.end_headers()
            return
        
        # Colorize depth
        depth_norm = np.clip(frame / 5000 * 255, 0, 255).astype(np.uint8)
        colored = np.zeros((*depth_norm.shape, 3), dtype=np.uint8)
        colored[..., 0] = depth_norm
        colored[..., 2] = 255 - depth_norm
        
        if PIL_AVAILABLE:
            img = Image.fromarray(colored)
            buf = io.BytesIO()
            img.save(buf, format='PNG')
            data = buf.getvalue()
        else:
            data = colored.tobytes()
        
        self.send_response(200)
        self.send_header('Content-Type', 'image/png')
        self.send_cors_headers()
        self.end_headers()
        self.wfile.write(data)
    
    def _serve_ir_image(self):
        if not self.rs_manager:
            self.send_response(503)
            self.end_headers()
            return
        
        frame = self.rs_manager.get_ir_frame()
        if frame is None:
            self.send_response(503)
            self.end_headers()
            return
        
        if PIL_AVAILABLE:
            img = Image.fromarray(frame)
            buf = io.BytesIO()
            img.save(buf, format='PNG')
            data = buf.getvalue()
        else:
            data = frame.tobytes()
        
        self.send_response(200)
        self.send_header('Content-Type', 'image/png')
        self.send_cors_headers()
        self.end_headers()
        self.wfile.write(data)
    
    def _serve_mjpeg_stream(self):
        """Serve continuous MJPEG video stream."""
        if not self.rs_manager:
            self.send_response(503)
            self.end_headers()
            return
        
        self.send_response(200)
        self.send_header('Content-Type', 'multipart/x-mixed-replace; boundary=frame')
        self.send_header('Cache-Control', 'no-cache')
        self.send_cors_headers()
        self.end_headers()
        
        print(f"[STREAM] MJPEG client connected from {self.client_address[0]}")
        frame_count = 0
        
        try:
            while self.rs_manager.running:
                # Get frame (color or IR fallback)
                frame = self.rs_manager.get_color_frame()
                if frame is None:
                    frame = self.rs_manager.get_ir_frame()
                    if frame is not None:
                        frame = np.stack([frame, frame, frame], axis=-1)
                
                if frame is None:
                    time.sleep(0.033)  # ~30fps
                    continue
                
                # Encode as JPEG
                if PIL_AVAILABLE:
                    img = Image.fromarray(frame)
                    buf = io.BytesIO()
                    img.save(buf, format='JPEG', quality=70)
                    jpg_data = buf.getvalue()
                else:
                    continue
                
                # Send MJPEG frame
                self.wfile.write(b'--frame\r\n')
                self.wfile.write(b'Content-Type: image/jpeg\r\n')
                self.wfile.write(f'Content-Length: {len(jpg_data)}\r\n\r\n'.encode())
                self.wfile.write(jpg_data)
                self.wfile.write(b'\r\n')
                self.wfile.flush()
                
                frame_count += 1
                
                # Throttle to ~30fps
                time.sleep(0.033)
                
        except (BrokenPipeError, ConnectionResetError):
            pass
        finally:
            print(f"[STREAM] MJPEG client disconnected ({frame_count} frames sent)")
    
    def _serve_imu(self):
        if not self.rs_manager:
            self.send_response(503)
            self.end_headers()
            return
        
        imu = self.rs_manager.get_imu()
        if imu is None:
            self.send_response(503)
            self.end_headers()
            return
        
        self.send_response(200)
        self.send_header('Content-Type', 'application/json')
        self.send_cors_headers()
        self.end_headers()
        self.wfile.write(imu.to_json().encode())
    
    def _serve_imu_stream(self):
        if not self.rs_manager:
            self.send_response(503)
            self.end_headers()
            return
        
        self.send_response(200)
        self.send_header('Content-Type', 'text/event-stream')
        self.send_header('Cache-Control', 'no-cache')
        self.send_cors_headers()
        self.end_headers()
        
        import queue
        q = queue.Queue(maxsize=100)
        
        def on_imu(imu):
            try:
                q.put_nowait(imu)
            except:
                pass
        
        self.rs_manager.subscribe_imu(on_imu)
        
        try:
            while self.rs_manager.running:
                try:
                    imu = q.get(timeout=1.0)
                    self.wfile.write(f"data: {imu.to_json()}\n\n".encode())
                    self.wfile.flush()
                except queue.Empty:
                    self.wfile.write(b": keepalive\n\n")
                    self.wfile.flush()
        except:
            pass
        finally:
            self.rs_manager.unsubscribe_imu(on_imu)
    
    def _serve_info(self):
        info = {
            "camera": asdict(self.rs_manager.camera_info) if self.rs_manager and self.rs_manager.camera_info else None,
            "stats": self.rs_manager.get_stats() if self.rs_manager else None,
            "running": self.rs_manager.running if self.rs_manager else False
        }
        self.send_response(200)
        self.send_header('Content-Type', 'application/json')
        self.send_cors_headers()
        self.end_headers()
        self.wfile.write(json.dumps(info, indent=2).encode())


# ============================================================================
# Main
# ============================================================================

def main():
    parser = argparse.ArgumentParser(description="RealSense Sensor Server")
    parser.add_argument("--port", type=int, default=8585, help="HTTP server port")
    parser.add_argument("--serial", type=str, default=None, help="Camera serial number to use")
    args = parser.parse_args()
    
    print("=" * 60)
    print("  OneTouch RealSense Sensor Server")
    print("=" * 60)
    
    rs_manager = RealSenseManager()
    
    if not rs_manager.start(preferred_serial=args.serial):
        print("\n❌ Failed to start RealSense")
        sys.exit(1)
    
    SensorHTTPHandler.rs_manager = rs_manager
    
    # Get local IP
    import socket
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("8.8.8.8", 80))
        local_ip = s.getsockname()[0]
        s.close()
    except:
        local_ip = "localhost"
    
    # Use threaded server so IMU stream doesn't block image requests
    class ThreadedHTTPServer(ThreadingMixIn, HTTPServer):
        daemon_threads = True
    
    server = ThreadedHTTPServer(('0.0.0.0', args.port), SensorHTTPHandler)
    
    print(f"\n{'='*60}")
    print(f"HTTP server listening on 0.0.0.0:{args.port}")
    print(f"  Local IP: {local_ip}")
    print(f"{'='*60}")
    print(f"\nEndpoints:")
    print(f"  http://{local_ip}:{args.port}/              - Web UI")
    print(f"  http://{local_ip}:{args.port}/image/stream  - MJPEG video stream")
    print(f"  http://{local_ip}:{args.port}/image/color   - Color/IR JPEG (single)")
    print(f"  http://{local_ip}:{args.port}/image/depth   - Depth PNG")
    print(f"  http://{local_ip}:{args.port}/imu/stream    - IMU SSE")
    print(f"\n[Waiting for connections...]")
    
    def shutdown(sig, frame):
        print("\nShutting down...")
        rs_manager.stop()
        sys.exit(0)
    
    signal.signal(signal.SIGINT, shutdown)
    signal.signal(signal.SIGTERM, shutdown)
    
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        rs_manager.stop()


if __name__ == "__main__":
    main()
