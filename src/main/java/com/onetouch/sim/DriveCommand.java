package com.onetouch.sim;

/**
 * Command sent to control the robot's motors.
 * Published by the input handler, consumed by the physics simulation.
 */
public record DriveCommand(
    float leftPower,   // -1.0 to 1.0
    float rightPower,  // -1.0 to 1.0
    long timestampNanos
) {
    public static DriveCommand stop() {
        return new DriveCommand(0, 0, System.nanoTime());
    }
    
    public static DriveCommand forward(float power) {
        return new DriveCommand(power, power, System.nanoTime());
    }
    
    public static DriveCommand backward(float power) {
        return new DriveCommand(-power, -power, System.nanoTime());
    }
    
    public static DriveCommand turnLeft(float power) {
        return new DriveCommand(-power, power, System.nanoTime());
    }
    
    public static DriveCommand turnRight(float power) {
        return new DriveCommand(power, -power, System.nanoTime());
    }
    
    public static DriveCommand tank(float left, float right) {
        return new DriveCommand(left, right, System.nanoTime());
    }
}



