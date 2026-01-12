package com.onetouch.sim;

import java.util.concurrent.atomic.AtomicReference;

import com.jme3.bullet.control.RigidBodyControl;
import com.jme3.math.FastMath;
import com.jme3.math.Quaternion;
import com.jme3.math.Vector3f;
import com.jme3.scene.Node;

/**
 * Physics-accurate robot using wheel forces.
 * Differential drive - left/right wheel forces create turning.
 */
public class SimulatedRobot {
    
    // Targeted velocity control via forces (physics-accurate: we still use Bullet dynamics,
    // but we apply just enough force/torque to hit a desired speed/yaw-rate).
    //
    // This prevents "rocket" behavior (40 m/s) while still respecting mass, friction, slopes, etc.
    private static final float MAX_SPEED_MPS = 6.0f;          // chassis top speed
    // Need to exceed static friction to start moving. With m=10kg and ground friction ~1.0,
    // breakaway force is ~m*g ≈ 98N, so accel must be >= ~9.8 m/s^2.
    private static final float MAX_ACCEL_MPS2 = 12.0f;        // chassis max accel (traction-limited feel)
    private static final float SPEED_KP = 6.0f;               // proportional gain for speed tracking
    private static final float MAX_DRIVE_FORCE_N = 350f;      // clamp absolute drive force
    private static final float BREAKAWAY_FORCE_N = 220f;      // minimum push to overcome static friction at low speed

    private static final float MAX_YAW_RATE_RADPS = 3.5f;     // ~200 deg/s
    private static final float YAW_KP = 8.0f;                 // proportional gain for yaw-rate tracking
    private static final float MAX_TURN_TORQUE_NM = 60f;      // clamp absolute yaw torque
    
    private final Node robotNode;
    private final RigidBodyControl physicsControl;
    
    private final AtomicReference<DriveCommand> currentCommand = new AtomicReference<>(DriveCommand.stop());
    
    // Motor state for telemetry
    private float leftMotorRpm = 0;
    private float rightMotorRpm = 0;
    
    public SimulatedRobot(Node robotNode, RigidBodyControl physicsControl) {
        this.robotNode = robotNode;
        this.physicsControl = physicsControl;
    }
    
    public void setCommand(DriveCommand command) {
        currentCommand.set(command);
    }
    
    public void update(float tpf) {
        DriveCommand cmd = currentCommand.get();
        
        // Get robot's forward direction (horizontal only)
        Quaternion rotation = physicsControl.getPhysicsRotation();
        Vector3f forward = rotation.mult(Vector3f.UNIT_Z);
        forward.y = 0;
        if (forward.lengthSquared() < 1e-8f) {
            return;
        }
        forward.normalizeLocal();
        
        // Calculate drive force (average of left/right = forward/back motion)
        float driveInput = (cmd.leftPower() + cmd.rightPower()) / 2f;
        
        // Calculate turn input (difference of left/right = rotation)
        float turnInput = (cmd.rightPower() - cmd.leftPower()) / 2f;

        // Ensure forces wake the body immediately (Bullet can sleep bodies aggressively).
        if (Math.abs(driveInput) > 0.01f || Math.abs(turnInput) > 0.01f) {
            physicsControl.activate();
        }
        
        // Update RPM display
        leftMotorRpm = cmd.leftPower() * 300f;
        rightMotorRpm = cmd.rightPower() * 300f;
        
        // --- Drive: target forward speed, apply force only as needed (clamped) ---
        Vector3f velocity = physicsControl.getLinearVelocity();
        float currentForwardSpeed = velocity.dot(forward);
        float desiredForwardSpeed = driveInput * MAX_SPEED_MPS;

        float speedError = desiredForwardSpeed - currentForwardSpeed;
        float desiredAccel = FastMath.clamp(speedError * SPEED_KP, -MAX_ACCEL_MPS2, MAX_ACCEL_MPS2);

        float mass = physicsControl.getMass();
        // Bullet may return 0 for static bodies; guard anyway.
        if (mass > 0f) {
            float driveForceMag = FastMath.clamp(desiredAccel * mass, -MAX_DRIVE_FORCE_N, MAX_DRIVE_FORCE_N);
            // If we're basically stopped but asking to move, apply a small minimum force to break static friction.
            if (Math.abs(driveInput) > 0.15f && Math.abs(currentForwardSpeed) < 0.15f) {
                float sign = Math.signum(driveInput);
                driveForceMag = sign * Math.max(Math.abs(driveForceMag), BREAKAWAY_FORCE_N);
            }
            physicsControl.applyCentralForce(forward.mult(driveForceMag));
        }

        // --- Turn: target yaw-rate, apply torque only as needed (clamped) ---
        float desiredYawRate = turnInput * MAX_YAW_RATE_RADPS;
        float currentYawRate = physicsControl.getAngularVelocity().y;
        float yawError = desiredYawRate - currentYawRate;
        float yawTorque = FastMath.clamp(yawError * YAW_KP, -MAX_TURN_TORQUE_NM, MAX_TURN_TORQUE_NM);
        physicsControl.applyTorque(new Vector3f(0, yawTorque, 0));
        
        // Lateral friction - resist sideways sliding (simulates wheel grip)
        Vector3f right = rotation.mult(Vector3f.UNIT_X);
        float lateralSpeed = velocity.dot(right);
        
        if (Math.abs(lateralSpeed) > 0.05f) {
            // Strong lateral friction to prevent drifting
            Vector3f lateralFriction = right.mult(-lateralSpeed * 45f);
            physicsControl.applyCentralForce(lateralFriction);
        }
        
        // Small aero/rolling drag to keep things stable and prevent long coasts at high speed.
        Vector3f horizontalVel = new Vector3f(velocity.x, 0, velocity.z);
        float speed = horizontalVel.length();
        if (speed > 0.05f) {
            Vector3f drag = horizontalVel.normalize().mult(-speed * speed * 0.6f); // quadratic drag
            physicsControl.applyCentralForce(drag);
        }
    }
    
    public RobotState getState(double physicsStepMs, double renderFps, 
                                int msgSent, int msgRecv, double avgLatency) {
        Vector3f pos = physicsControl.getPhysicsLocation();
        Quaternion rot = physicsControl.getPhysicsRotation();
        Vector3f vel = physicsControl.getLinearVelocity();
        Vector3f angVel = physicsControl.getAngularVelocity();
        
        float[] angles = new float[3];
        rot.toAngles(angles);
        
        DriveCommand cmd = currentCommand.get();
        
        return new RobotState(
            pos.x, pos.y, pos.z,
            angles[1] * FastMath.RAD_TO_DEG,
            angles[0] * FastMath.RAD_TO_DEG,
            angles[2] * FastMath.RAD_TO_DEG,
            vel.x, vel.y, vel.z,
            angVel.y * FastMath.RAD_TO_DEG,
            leftMotorRpm, rightMotorRpm,
            cmd.leftPower(), cmd.rightPower(),
            System.nanoTime(),
            physicsStepMs,
            renderFps,
            msgSent, msgRecv,
            avgLatency
        );
    }
    
    public Node getNode() { return robotNode; }
    public RigidBodyControl getPhysicsControl() { return physicsControl; }
    public float getLeftMotorRpm() { return leftMotorRpm; }
    public float getRightMotorRpm() { return rightMotorRpm; }
}
