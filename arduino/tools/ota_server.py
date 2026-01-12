#!/usr/bin/env python3
"""
OneTouch OTA Firmware Update Server

Simple HTTP server to serve firmware updates to embedded devices.
Place firmware files in the ./firmware directory.

Usage:
    python ota_server.py [port]

Directory structure:
    firmware/
        version.txt          - Current version string (e.g., "1.0.1")
        onetouch_pico.bin    - Firmware binary file
"""

import http.server
import socketserver
import os
import sys
from pathlib import Path

PORT = 8080
FIRMWARE_DIR = Path(__file__).parent / "firmware"


class OTAHandler(http.server.SimpleHTTPRequestHandler):
    """Custom handler for OTA firmware serving."""
    
    def __init__(self, *args, **kwargs):
        super().__init__(*args, directory=str(FIRMWARE_DIR.parent), **kwargs)
    
    def log_message(self, format, *args):
        """Custom logging with client IP."""
        client_ip = self.client_address[0]
        print(f"[{client_ip}] {format % args}")
    
    def do_GET(self):
        """Handle GET requests."""
        # Log firmware requests specially
        if "/firmware/" in self.path:
            print(f"[OTA] Firmware request: {self.path}")
        
        return super().do_GET()


def setup_firmware_dir():
    """Create firmware directory structure if it doesn't exist."""
    FIRMWARE_DIR.mkdir(parents=True, exist_ok=True)
    
    version_file = FIRMWARE_DIR / "version.txt"
    if not version_file.exists():
        version_file.write_text("1.0.0\n")
        print(f"Created default version file: {version_file}")
    
    readme = FIRMWARE_DIR / "README.md"
    if not readme.exists():
        readme.write_text("""# Firmware Directory

Place your compiled firmware files here:

- `version.txt` - Contains the current version string (e.g., "1.0.1")
- `onetouch_pico.bin` - The compiled firmware binary

## Creating Firmware Binary

### From Arduino IDE:
1. Sketch > Export Compiled Binary
2. Find the .bin file in the sketch folder
3. Copy it here as `onetouch_pico.bin`
4. Update `version.txt` with the new version

### From PlatformIO:
1. Run `pio run`
2. Find `.pio/build/pico/firmware.bin`
3. Copy it here as `onetouch_pico.bin`
4. Update `version.txt` with the new version
""")
        print(f"Created README: {readme}")


def main():
    global PORT
    
    if len(sys.argv) > 1:
        PORT = int(sys.argv[1])
    
    setup_firmware_dir()
    
    os.chdir(FIRMWARE_DIR.parent)
    
    print("=" * 60)
    print("OneTouch OTA Firmware Update Server")
    print("=" * 60)
    print(f"Serving from: {FIRMWARE_DIR}")
    print(f"Port: {PORT}")
    print()
    print("Endpoints:")
    print(f"  http://0.0.0.0:{PORT}/firmware/version.txt")
    print(f"  http://0.0.0.0:{PORT}/firmware/onetouch_pico.bin")
    print()
    print("Press Ctrl+C to stop")
    print("=" * 60)
    print()
    
    with socketserver.TCPServer(("", PORT), OTAHandler) as httpd:
        try:
            httpd.serve_forever()
        except KeyboardInterrupt:
            print("\nServer stopped.")


if __name__ == "__main__":
    main()

