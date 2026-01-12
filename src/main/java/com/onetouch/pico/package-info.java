/**
 * Arduino/Pico integration for OneTouch.
 * 
 * <p>This package provides a bridge between embedded devices (Arduino, Pico) and
 * the main OneTouch ZeroMQ messaging network.
 * 
 * <h2>Architecture</h2>
 * <pre>
 * ┌─────────────────┐      TCP       ┌─────────────────┐      ZMQ       ┌─────────────────┐
 * │  Arduino/Pico   │ ──────────────►│   PicoBridge    │ ──────────────►│   Dashboard     │
 * │  OneTouchBridge │    Port 5590   │  (Java Server)  │   Port 5591    │   Subscribers   │
 * └─────────────────┘                └─────────────────┘                └─────────────────┘
 * </pre>
 * 
 * <h2>Components</h2>
 * <ul>
 *   <li>{@link com.onetouch.pico.PicoBridge} - TCP server that receives data from embedded devices
 *       and republishes to ZeroMQ</li>
 *   <li>{@link com.onetouch.pico.PicoSubscriber} - Example subscriber for testing integration</li>
 * </ul>
 * 
 * <h2>Usage</h2>
 * <pre>{@code
 * // Start the bridge (on your PC)
 * deploy.bat bridge
 * 
 * // View telemetry
 * deploy.bat pico-sub
 * }</pre>
 * 
 * <h2>Arduino Setup</h2>
 * <ol>
 *   <li>Set bridgeIP in OneTouchBridge.ino to your PC's IP address</li>
 *   <li>Upload sketch to Pico (arduino/deploy-ota.bat usb pico1 bridge)</li>
 *   <li>Start bridge on PC</li>
 *   <li>View telemetry with pico-sub</li>
 * </ol>
 * 
 * @see com.onetouch.pico.PicoBridge
 * @see com.onetouch.pico.PicoSubscriber
 */
package com.onetouch.pico;

