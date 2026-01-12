#!/usr/bin/env python3
"""
OneTouch Build & Push Tool

Compiles an Arduino sketch and pushes it via OTA in one command.

Usage:
    python build_and_push.py <sketch_path> <device_ip> [--password <pass>]

Examples:
    python build_and_push.py ../OneTouchOTA 10.0.1.140
    python build_and_push.py ../OneTouchDiagnostic 10.0.1.140 -p onetouch
"""

import argparse
import subprocess
import sys
import tempfile
from pathlib import Path

# Import the OTA push function
from ota_push import upload_firmware

# Board configuration
BOARD_FQBN = "rp2040:rp2040:wiznet_5100s_evb_pico2"

def find_arduino_cli():
    """Find arduino-cli executable."""
    import shutil
    cli = shutil.which("arduino-cli")
    if cli:
        return cli
    
    # Try common locations on Windows
    common_paths = [
        Path.home() / "AppData/Local/Programs/arduino-cli/arduino-cli.exe",
        Path("C:/Program Files/arduino-cli/arduino-cli.exe"),
    ]
    for p in common_paths:
        if p.exists():
            return str(p)
    
    return None

def compile_sketch(sketch_path: str, build_dir: str) -> str:
    """
    Compile Arduino sketch using arduino-cli.
    Returns path to compiled .bin file.
    """
    arduino_cli = find_arduino_cli()
    if not arduino_cli:
        print("[ERROR] arduino-cli not found!")
        print()
        print("Install it from: https://arduino.github.io/arduino-cli/")
        print("Or run: winget install ArduinoSA.ArduinoCLI")
        sys.exit(1)
    
    sketch = Path(sketch_path)
    if not sketch.exists():
        print(f"[ERROR] Sketch not found: {sketch_path}")
        sys.exit(1)
    
    sketch_name = sketch.name
    
    print(f"[INFO] Compiling {sketch_name}...")
    print(f"       Board: {BOARD_FQBN}")
    print()
    
    cmd = [
        arduino_cli, "compile",
        "--fqbn", BOARD_FQBN,
        "--build-path", build_dir,
        str(sketch)
    ]
    
    result = subprocess.run(cmd, capture_output=False)
    
    if result.returncode != 0:
        print()
        print("[ERROR] Compilation failed!")
        sys.exit(1)
    
    # Find the .bin file
    bin_file = Path(build_dir) / f"{sketch_name}.ino.bin"
    if not bin_file.exists():
        # Try alternate names
        for f in Path(build_dir).glob("*.bin"):
            bin_file = f
            break
    
    if not bin_file.exists():
        print(f"[ERROR] Binary not found in {build_dir}")
        sys.exit(1)
    
    print()
    print(f"[INFO] Binary: {bin_file}")
    print(f"       Size: {bin_file.stat().st_size} bytes")
    
    return str(bin_file)


def main():
    parser = argparse.ArgumentParser(
        description="Compile and push Arduino sketch via OTA",
        formatter_class=argparse.RawDescriptionHelpFormatter,
        epilog="""
Examples:
  %(prog)s ../OneTouchOTA 10.0.1.140
  %(prog)s ../OneTouchDiagnostic 10.0.1.140 --password onetouch
  
First-time setup:
  1. Install arduino-cli: winget install ArduinoSA.ArduinoCLI
  2. Install RP2040 core: arduino-cli core install rp2040:rp2040
  3. Install libraries: arduino-cli lib install "Ethernet" "ArduinoOTA"
        """
    )
    
    parser.add_argument("sketch", help="Path to sketch folder")
    parser.add_argument("ip", help="Device IP address")
    parser.add_argument("-p", "--password", default="onetouch", help="OTA password (default: onetouch)")
    parser.add_argument("--port", type=int, default=65280, help="OTA port (default: 65280)")
    parser.add_argument("--build-dir", help="Build output directory (default: temp)")
    
    args = parser.parse_args()
    
    print()
    print("=" * 60)
    print("  OneTouch Build & Push Tool")
    print("=" * 60)
    print()
    
    # Use temp dir if not specified
    if args.build_dir:
        build_dir = args.build_dir
    else:
        # Create persistent build dir next to sketch
        sketch_path = Path(args.sketch)
        build_dir = str(sketch_path.parent / "build" / sketch_path.name)
        Path(build_dir).mkdir(parents=True, exist_ok=True)
    
    # Step 1: Compile
    print("=" * 60)
    print("  STEP 1: Compile")
    print("=" * 60)
    print()
    
    bin_file = compile_sketch(args.sketch, build_dir)
    
    # Step 2: Upload
    print()
    print("=" * 60)
    print("  STEP 2: OTA Upload")
    print("=" * 60)
    print()
    
    success = upload_firmware(args.ip, bin_file, args.password, args.port)
    
    print()
    if success:
        print("=" * 60)
        print("  BUILD & PUSH COMPLETE!")
        print("=" * 60)
    else:
        print("=" * 60)
        print("  BUILD SUCCEEDED, PUSH FAILED")
        print("=" * 60)
    
    sys.exit(0 if success else 1)


if __name__ == "__main__":
    main()

