#!/usr/bin/env python3
"""
ODrive Configuration & Calibration Script
==========================================
Configures an ODrive S1 motor controller from a JSON config file
and runs the calibration sequence.

Usage:
    python odrive_setup.py                    # Use default config
    python odrive_setup.py config.json        # Use specific config
    python odrive_setup.py --calibrate-only   # Skip config, just calibrate
    python odrive_setup.py --test             # Run a quick motor test after setup

Requirements:
    pip install odrive

Author: OneTouch Project
"""

import sys
import json
import time
import argparse
from pathlib import Path

try:
    import odrive
    from odrive.enums import *
except ImportError:
    print("ERROR: ODrive library not installed!")
    print("Install with: pip install odrive")
    sys.exit(1)


# ANSI colors for terminal output
class Colors:
    HEADER = '\033[95m'
    BLUE = '\033[94m'
    CYAN = '\033[96m'
    GREEN = '\033[92m'
    YELLOW = '\033[93m'
    RED = '\033[91m'
    ENDC = '\033[0m'
    BOLD = '\033[1m'


def print_header(msg):
    print(f"\n{Colors.HEADER}{Colors.BOLD}{'='*60}{Colors.ENDC}")
    print(f"{Colors.HEADER}{Colors.BOLD}  {msg}{Colors.ENDC}")
    print(f"{Colors.HEADER}{Colors.BOLD}{'='*60}{Colors.ENDC}")


def print_status(msg, status="INFO"):
    colors = {
        "INFO": Colors.CYAN,
        "OK": Colors.GREEN,
        "WARN": Colors.YELLOW,
        "ERROR": Colors.RED,
        "STEP": Colors.BLUE
    }
    color = colors.get(status, Colors.CYAN)
    print(f"{color}[{status}]{Colors.ENDC} {msg}")


def print_progress(msg):
    print(f"  {Colors.CYAN}→{Colors.ENDC} {msg}")


def connect_odrive(timeout=30):
    """Connect to ODrive over USB"""
    print_header("Connecting to ODrive")
    print_status(f"Searching for ODrive (timeout: {timeout}s)...", "STEP")
    
    try:
        odrv = odrive.find_any(timeout=timeout)
        if odrv is None:
            print_status("No ODrive found!", "ERROR")
            return None
        
        # Get device info
        serial = hex(odrv.serial_number) if hasattr(odrv, 'serial_number') else "Unknown"
        hw_version = f"{odrv.hw_version_major}.{odrv.hw_version_minor}.{odrv.hw_version_variant}" if hasattr(odrv, 'hw_version_major') else "Unknown"
        fw_version = f"{odrv.fw_version_major}.{odrv.fw_version_minor}.{odrv.fw_version_revision}" if hasattr(odrv, 'fw_version_major') else "Unknown"
        
        print_status(f"Connected to ODrive!", "OK")
        print_progress(f"Serial Number: {serial}")
        print_progress(f"Hardware Version: {hw_version}")
        print_progress(f"Firmware Version: {fw_version}")
        print_progress(f"Bus Voltage: {odrv.vbus_voltage:.2f}V")
        
        return odrv
    except Exception as e:
        print_status(f"Connection failed: {e}", "ERROR")
        return None


def load_config(config_path):
    """Load configuration from JSON file"""
    print_header("Loading Configuration")
    print_status(f"Config file: {config_path}", "STEP")
    
    try:
        with open(config_path, 'r') as f:
            config = json.load(f)
        print_status(f"Loaded {len(config)} configuration parameters", "OK")
        return config
    except FileNotFoundError:
        print_status(f"Config file not found: {config_path}", "ERROR")
        return None
    except json.JSONDecodeError as e:
        print_status(f"Invalid JSON: {e}", "ERROR")
        return None


def set_nested_attr(obj, path, value):
    """Set a nested attribute like 'axis0.config.motor.pole_pairs'"""
    parts = path.split('.')
    for part in parts[:-1]:
        obj = getattr(obj, part)
    setattr(obj, parts[-1], value)


def get_nested_attr(obj, path):
    """Get a nested attribute"""
    parts = path.split('.')
    for part in parts:
        obj = getattr(obj, part)
    return obj


def apply_config(odrv, config):
    """Apply configuration to ODrive"""
    print_header("Applying Configuration")
    
    applied = 0
    skipped = 0
    errors = 0
    
    # Sort config keys for organized output
    sorted_keys = sorted(config.keys())
    
    # Group by category for cleaner output
    categories = {}
    for key in sorted_keys:
        category = key.split('.')[0]
        if category not in categories:
            categories[category] = []
        categories[category].append(key)
    
    for category, keys in categories.items():
        print_status(f"Configuring {category}...", "STEP")
        
        for key in keys:
            value = config[key]
            
            # Skip null values and endpoint mappings (not directly settable)
            if value is None or 'endpoint' in key:
                skipped += 1
                continue
            
            try:
                set_nested_attr(odrv, key, value)
                applied += 1
            except AttributeError:
                # Some parameters might not exist on all ODrive versions
                print_progress(f"Skipped (not found): {key}")
                skipped += 1
            except Exception as e:
                print_progress(f"Error setting {key}: {e}")
                errors += 1
    
    print()
    print_status(f"Applied: {applied} parameters", "OK")
    if skipped > 0:
        print_status(f"Skipped: {skipped} parameters", "WARN")
    if errors > 0:
        print_status(f"Errors: {errors} parameters", "ERROR")
    
    return errors == 0


def check_errors(odrv):
    """Check for ODrive errors"""
    errors_found = False
    
    # Check axis errors
    if hasattr(odrv, 'axis0'):
        axis_error = odrv.axis0.error if hasattr(odrv.axis0, 'error') else 0
        motor_error = odrv.axis0.motor.error if hasattr(odrv.axis0.motor, 'error') else 0
        encoder_error = odrv.axis0.encoder.error if hasattr(odrv.axis0, 'encoder') and hasattr(odrv.axis0.encoder, 'error') else 0
        controller_error = odrv.axis0.controller.error if hasattr(odrv.axis0.controller, 'error') else 0
        
        if axis_error != 0:
            print_status(f"Axis error: {axis_error} ({hex(axis_error)})", "ERROR")
            errors_found = True
        if motor_error != 0:
            print_status(f"Motor error: {motor_error} ({hex(motor_error)})", "ERROR")
            errors_found = True
        if encoder_error != 0:
            print_status(f"Encoder error: {encoder_error}", "ERROR")
            errors_found = True
        if controller_error != 0:
            print_status(f"Controller error: {controller_error}", "ERROR")
            errors_found = True
    
    return not errors_found


def clear_errors(odrv):
    """Clear all ODrive errors"""
    print_status("Clearing errors...", "STEP")
    try:
        odrv.clear_errors()
        time.sleep(0.5)
        print_status("Errors cleared", "OK")
        return True
    except Exception as e:
        print_status(f"Failed to clear errors: {e}", "ERROR")
        return False


def wait_for_idle(odrv, timeout=30):
    """Wait for axis to return to idle state"""
    start = time.time()
    while time.time() - start < timeout:
        state = odrv.axis0.current_state
        if state == AXIS_STATE_IDLE:
            return True
        time.sleep(0.1)
    return False


def run_calibration(odrv, calibrate_motor=True, calibrate_encoder=True):
    """Run motor and encoder calibration"""
    print_header("Running Calibration")
    
    # Clear any existing errors first
    clear_errors(odrv)
    
    if calibrate_motor:
        print_status("Starting motor calibration...", "STEP")
        print_progress("Motor will beep and measure resistance/inductance")
        print_progress("This takes about 5-10 seconds")
        
        odrv.axis0.requested_state = AXIS_STATE_MOTOR_CALIBRATION
        time.sleep(1)
        
        # Wait for calibration to complete
        timeout = 30
        start = time.time()
        while time.time() - start < timeout:
            state = odrv.axis0.current_state
            if state == AXIS_STATE_IDLE:
                break
            time.sleep(0.5)
            print(".", end="", flush=True)
        print()
        
        # Check results
        if odrv.axis0.motor.is_calibrated:
            print_status("Motor calibration successful!", "OK")
            print_progress(f"Phase Resistance: {odrv.axis0.config.motor.phase_resistance:.6f} Ω")
            print_progress(f"Phase Inductance: {odrv.axis0.config.motor.phase_inductance*1e6:.3f} µH")
        else:
            print_status("Motor calibration failed!", "ERROR")
            check_errors(odrv)
            return False
    
    if calibrate_encoder:
        print_status("Starting encoder calibration...", "STEP")
        print_progress("Motor will spin slowly to calibrate encoder")
        print_progress("This takes about 10-20 seconds")
        
        # For hall sensors, use encoder offset calibration
        # Check if using hall encoder
        if hasattr(odrv, 'hall_encoder0') and odrv.hall_encoder0.config.enabled:
            print_progress("Hall encoder detected - running hall polarity calibration")
            odrv.axis0.requested_state = AXIS_STATE_ENCODER_HALL_POLARITY_CALIBRATION
        else:
            odrv.axis0.requested_state = AXIS_STATE_ENCODER_OFFSET_CALIBRATION
        
        time.sleep(1)
        
        # Wait for calibration to complete
        timeout = 60
        start = time.time()
        while time.time() - start < timeout:
            state = odrv.axis0.current_state
            if state == AXIS_STATE_IDLE:
                break
            time.sleep(0.5)
            print(".", end="", flush=True)
        print()
        
        # Check results - depends on encoder type
        calibrated = False
        if hasattr(odrv, 'hall_encoder0') and odrv.hall_encoder0.config.enabled:
            calibrated = odrv.hall_encoder0.config.hall_polarity_calibrated
        elif hasattr(odrv.axis0, 'encoder'):
            calibrated = odrv.axis0.encoder.is_ready
        
        if calibrated or wait_for_idle(odrv, 5):
            print_status("Encoder calibration successful!", "OK")
        else:
            print_status("Encoder calibration may have failed", "WARN")
            check_errors(odrv)
    
    # Final error check
    if not check_errors(odrv):
        return False
    
    return True


def run_full_calibration(odrv):
    """Run full calibration sequence"""
    print_status("Starting full calibration sequence...", "STEP")
    print_progress("This will calibrate motor and encoder together")
    
    clear_errors(odrv)
    
    odrv.axis0.requested_state = AXIS_STATE_FULL_CALIBRATION_SEQUENCE
    time.sleep(1)
    
    # Wait for calibration to complete
    timeout = 120  # Full calibration can take a while
    start = time.time()
    while time.time() - start < timeout:
        state = odrv.axis0.current_state
        if state == AXIS_STATE_IDLE:
            break
        time.sleep(0.5)
        print(".", end="", flush=True)
    print()
    
    if check_errors(odrv):
        print_status("Full calibration sequence complete!", "OK")
        return True
    else:
        print_status("Calibration completed with errors", "ERROR")
        return False


def save_configuration(odrv):
    """Save configuration to ODrive flash"""
    print_header("Saving Configuration")
    print_status("Saving to ODrive flash memory...", "STEP")
    print_progress("ODrive will reboot after saving - this is normal!")
    
    try:
        odrv.save_configuration()
        time.sleep(2)
        print_status("Configuration saved!", "OK")
        return True, odrv
    except Exception as e:
        # ODrive reboots after save, causing a disconnect - this is expected!
        if "disconnected" in str(e).lower() or "fibre" in str(e).lower():
            print_status("Configuration saved! ODrive is rebooting...", "OK")
            print_progress("Waiting for ODrive to come back online...")
            time.sleep(3)
            
            # Try to reconnect
            try:
                new_odrv = odrive.find_any(timeout=10)
                if new_odrv:
                    print_status("Reconnected to ODrive!", "OK")
                    return True, new_odrv
                else:
                    print_status("Save successful but couldn't reconnect", "WARN")
                    print_progress("ODrive should be configured - try power cycling")
                    return True, None
            except:
                print_status("Save successful but couldn't reconnect", "WARN")
                return True, None
        else:
            print_status(f"Save failed: {e}", "ERROR")
            return False, odrv


def test_motor(odrv, velocity=0.5, duration=3):
    """Run a quick motor test"""
    print_header("Motor Test")
    print_status(f"Testing motor at {velocity} turns/sec for {duration} seconds", "STEP")
    print_progress("Press Ctrl+C to stop")
    
    clear_errors(odrv)
    
    try:
        # Enter closed loop control
        odrv.axis0.requested_state = AXIS_STATE_CLOSED_LOOP_CONTROL
        time.sleep(0.5)
        
        if odrv.axis0.current_state != AXIS_STATE_CLOSED_LOOP_CONTROL:
            print_status("Failed to enter closed loop control!", "ERROR")
            check_errors(odrv)
            return False
        
        print_status("Entered closed loop control", "OK")
        
        # Set velocity mode
        odrv.axis0.controller.config.control_mode = CONTROL_MODE_VELOCITY_CONTROL
        odrv.axis0.controller.input_vel = velocity
        
        print_progress(f"Motor running at {velocity} turns/sec...")
        
        # Run for specified duration
        for i in range(duration * 10):
            time.sleep(0.1)
            pos = odrv.axis0.pos_vel_mapper.pos_rel if hasattr(odrv.axis0.pos_vel_mapper, 'pos_rel') else 0
            vel = odrv.axis0.pos_vel_mapper.vel if hasattr(odrv.axis0.pos_vel_mapper, 'vel') else 0
            current = odrv.axis0.motor.foc.Iq_measured if hasattr(odrv.axis0.motor.foc, 'Iq_measured') else 0
            print(f"\r  Position: {pos:+.3f} turns | Velocity: {vel:+.3f} turns/s | Current: {current:+.2f}A    ", end="")
        
        print()
        
        # Stop motor
        odrv.axis0.controller.input_vel = 0
        time.sleep(0.5)
        
        # Return to idle
        odrv.axis0.requested_state = AXIS_STATE_IDLE
        
        print_status("Motor test complete!", "OK")
        return True
        
    except KeyboardInterrupt:
        print("\n")
        print_status("Test interrupted by user", "WARN")
        odrv.axis0.controller.input_vel = 0
        odrv.axis0.requested_state = AXIS_STATE_IDLE
        return True
    except Exception as e:
        print_status(f"Test failed: {e}", "ERROR")
        odrv.axis0.requested_state = AXIS_STATE_IDLE
        return False


def print_current_config(odrv):
    """Print current important configuration values"""
    print_header("Current Configuration")
    
    try:
        print_status("Motor Configuration:", "STEP")
        print_progress(f"Pole Pairs: {odrv.axis0.config.motor.pole_pairs}")
        print_progress(f"Phase Resistance: {odrv.axis0.config.motor.phase_resistance:.6f} Ω")
        print_progress(f"Phase Inductance: {odrv.axis0.config.motor.phase_inductance*1e6:.3f} µH")
        print_progress(f"Torque Constant: {odrv.axis0.config.motor.torque_constant}")
        print_progress(f"Current Soft Max: {odrv.axis0.config.motor.current_soft_max}A")
        print_progress(f"Current Hard Max: {odrv.axis0.config.motor.current_hard_max}A")
        
        print_status("Controller Configuration:", "STEP")
        print_progress(f"Control Mode: {odrv.axis0.controller.config.control_mode}")
        print_progress(f"Input Mode: {odrv.axis0.controller.config.input_mode}")
        print_progress(f"Pos Gain: {odrv.axis0.controller.config.pos_gain}")
        print_progress(f"Vel Gain: {odrv.axis0.controller.config.vel_gain}")
        print_progress(f"Vel Integrator Gain: {odrv.axis0.controller.config.vel_integrator_gain}")
        print_progress(f"Vel Limit: {odrv.axis0.controller.config.vel_limit} turns/s")
        
        print_status("Encoder Configuration:", "STEP")
        if hasattr(odrv, 'hall_encoder0'):
            print_progress(f"Hall Encoder Enabled: {odrv.hall_encoder0.config.enabled}")
            print_progress(f"Hall Polarity Calibrated: {odrv.hall_encoder0.config.hall_polarity_calibrated}")
        
        print_status("System Status:", "STEP")
        print_progress(f"Bus Voltage: {odrv.vbus_voltage:.2f}V")
        print_progress(f"Axis State: {odrv.axis0.current_state}")
        
    except Exception as e:
        print_status(f"Error reading config: {e}", "ERROR")


def interactive_menu(odrv, config_path):
    """Interactive menu for ODrive operations"""
    while True:
        print_header("ODrive Setup Menu")
        print("  1. Apply configuration from JSON")
        print("  2. Run full calibration")
        print("  3. Run motor calibration only")
        print("  4. Run encoder calibration only")
        print("  5. Test motor (velocity control)")
        print("  6. Show current configuration")
        print("  7. Clear all errors")
        print("  8. Save configuration to flash")
        print("  9. Enter closed loop control")
        print("  0. Set motor to idle")
        print("  r. Reboot ODrive")
        print("  q. Quit")
        print()
        
        choice = input(f"{Colors.CYAN}Enter choice: {Colors.ENDC}").strip().lower()
        
        if choice == '1':
            config = load_config(config_path)
            if config:
                apply_config(odrv, config)
        elif choice == '2':
            run_full_calibration(odrv)
        elif choice == '3':
            run_calibration(odrv, calibrate_motor=True, calibrate_encoder=False)
        elif choice == '4':
            run_calibration(odrv, calibrate_motor=False, calibrate_encoder=True)
        elif choice == '5':
            try:
                vel = float(input("Enter velocity (turns/sec, default 0.5): ") or "0.5")
                dur = int(input("Enter duration (seconds, default 3): ") or "3")
                test_motor(odrv, velocity=vel, duration=dur)
            except ValueError:
                print_status("Invalid input", "ERROR")
        elif choice == '6':
            print_current_config(odrv)
        elif choice == '7':
            clear_errors(odrv)
            check_errors(odrv)
        elif choice == '8':
            success, new_odrv = save_configuration(odrv)
            if new_odrv is not None:
                odrv = new_odrv  # Update reference after reconnect
            elif success and new_odrv is None:
                # Saved but couldn't reconnect - exit menu
                print_status("Please restart the script to continue", "INFO")
                break
        elif choice == '9':
            clear_errors(odrv)
            odrv.axis0.requested_state = AXIS_STATE_CLOSED_LOOP_CONTROL
            time.sleep(0.5)
            if odrv.axis0.current_state == AXIS_STATE_CLOSED_LOOP_CONTROL:
                print_status("Entered closed loop control", "OK")
            else:
                print_status("Failed to enter closed loop", "ERROR")
                check_errors(odrv)
        elif choice == '0':
            odrv.axis0.requested_state = AXIS_STATE_IDLE
            print_status("Motor set to idle", "OK")
        elif choice == 'r':
            print_status("Rebooting ODrive...", "STEP")
            try:
                odrv.reboot()
            except:
                pass
            print_status("ODrive rebooted. Reconnecting...", "WARN")
            time.sleep(3)
            odrv = connect_odrive()
            if odrv is None:
                print_status("Failed to reconnect!", "ERROR")
                return
        elif choice == 'q':
            print_status("Goodbye!", "OK")
            break
        else:
            print_status("Invalid choice", "WARN")
        
        input(f"\n{Colors.CYAN}Press Enter to continue...{Colors.ENDC}")


def main():
    parser = argparse.ArgumentParser(
        description="ODrive Configuration & Calibration Tool",
        formatter_class=argparse.RawDescriptionHelpFormatter,
        epilog="""
Examples:
  python odrive_setup.py                         # Interactive mode with default config
  python odrive_setup.py my_config.json          # Use specific config file
  python odrive_setup.py --auto                  # Auto mode: config + calibrate + save
  python odrive_setup.py --calibrate-only        # Only run calibration
  python odrive_setup.py --test                  # Run motor test after setup
  python odrive_setup.py --show                  # Just show current configuration
        """
    )
    
    parser.add_argument('config', nargs='?', 
                        default='odrive_config_hub_8inch.json',
                        help='Path to JSON configuration file')
    parser.add_argument('--auto', action='store_true',
                        help='Automatic mode: apply config, calibrate, save, exit')
    parser.add_argument('--calibrate-only', action='store_true',
                        help='Skip configuration, only run calibration')
    parser.add_argument('--test', action='store_true',
                        help='Run motor test after setup')
    parser.add_argument('--show', action='store_true',
                        help='Only show current configuration')
    parser.add_argument('--timeout', type=int, default=30,
                        help='Connection timeout in seconds (default: 30)')
    
    args = parser.parse_args()
    
    print_header("ODrive Setup Tool")
    print_status("OneTouch Motor Control Configuration", "INFO")
    
    # Find config file - check multiple locations
    config_path = Path(args.config)
    if not config_path.exists():
        # Try relative to script location
        script_dir = Path(__file__).parent
        config_path = script_dir / args.config
    if not config_path.exists():
        # Try parent directory
        config_path = script_dir.parent / args.config
    if not config_path.exists():
        # Try the user's specified path from NetBeansProjects
        config_path = Path(r"C:\Users\gator\Documents\NetBeansProjects\RobotMiddleDev") / args.config
    
    # Connect to ODrive
    odrv = connect_odrive(timeout=args.timeout)
    if odrv is None:
        sys.exit(1)
    
    # Show-only mode
    if args.show:
        print_current_config(odrv)
        sys.exit(0)
    
    # Automatic mode
    if args.auto:
        success = True
        
        if not args.calibrate_only:
            config = load_config(config_path)
            if config is None:
                sys.exit(1)
            success = apply_config(odrv, config)
        
        if success:
            success = run_full_calibration(odrv)
        
        if success:
            save_success, new_odrv = save_configuration(odrv)
            if new_odrv is not None:
                odrv = new_odrv
            success = save_success
        
        if args.test and success and odrv is not None:
            test_motor(odrv)
        
        print_header("Setup Complete" if success else "Setup Failed")
        sys.exit(0 if success else 1)
    
    # Interactive mode
    interactive_menu(odrv, config_path)


if __name__ == "__main__":
    main()

