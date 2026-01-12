#!/usr/bin/env python3
"""
OneTouch OTA Push Tool

Pushes compiled firmware to an Arduino device over the network using
the ArduinoOTA protocol (same as Arduino IDE uses).

Usage:
    python ota_push.py <ip_address> <firmware.bin> [--password <pass>] [--port <port>]

Examples:
    python ota_push.py 10.0.1.140 ../build/OneTouchOTA/OneTouchOTA.ino.bin
    python ota_push.py 10.0.1.140 firmware.bin --password onetouch
"""

import argparse
import hashlib
import socket
import sys
import time
import struct
from pathlib import Path

# ArduinoOTA protocol constants
FLASH = 0
SPIFFS = 100
AUTH = 200

# Default settings
DEFAULT_PORT = 65280
DEFAULT_TIMEOUT = 10

def log(msg, level="INFO"):
    """Print a log message."""
    print(f"[{level}] {msg}")

def compute_md5(data: bytes) -> str:
    """Compute MD5 hash of data."""
    return hashlib.md5(data).hexdigest()

def send_invitation(sock, addr, port, file_size, file_md5, cmd=FLASH):
    """Send OTA invitation packet."""
    # Format: <cmd> <port> <size> <md5>\n
    message = f"{cmd} {port} {file_size} {file_md5}\n"
    sock.sendto(message.encode(), (addr, port))

def wait_response(sock, timeout=DEFAULT_TIMEOUT):
    """Wait for UDP response."""
    sock.settimeout(timeout)
    try:
        data, addr = sock.recvfrom(1024)
        return data.decode().strip(), addr
    except socket.timeout:
        return None, None

def authenticate(sock, addr, port, password, nonce):
    """Send authentication response."""
    # Compute: MD5(MD5(password) + nonce)
    pass_md5 = hashlib.md5(password.encode()).hexdigest()
    auth_hash = hashlib.md5((pass_md5 + nonce).encode()).hexdigest()
    
    message = f"{AUTH} {auth_hash}\n"
    sock.sendto(message.encode(), (addr, port))

def upload_firmware(ip: str, firmware_path: str, password: str = "", port: int = DEFAULT_PORT):
    """
    Upload firmware to device via ArduinoOTA protocol.
    
    Protocol flow:
    1. Send invitation: "<cmd> <local_port> <size> <md5>\n"
    2. Device responds "OK" or "AUTH <nonce>"
    3. If AUTH, send: "200 <auth_hash>\n"
    4. Device responds "OK" and opens TCP connection
    5. Send firmware over TCP
    6. Device responds "OK" or "ERROR"
    """
    
    # Read firmware file
    firmware_file = Path(firmware_path)
    if not firmware_file.exists():
        log(f"Firmware file not found: {firmware_path}", "ERROR")
        return False
    
    firmware_data = firmware_file.read_bytes()
    file_size = len(firmware_data)
    file_md5 = compute_md5(firmware_data)
    
    log(f"Firmware: {firmware_file.name}")
    log(f"Size: {file_size} bytes ({file_size/1024:.1f} KB)")
    log(f"MD5: {file_md5}")
    log(f"Target: {ip}:{port}")
    print()
    
    # Create UDP socket for discovery/handshake
    udp_sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    udp_sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    
    # Bind to random local port for receiving responses
    udp_sock.bind(('', 0))
    local_port = udp_sock.getsockname()[1]
    
    log(f"Local UDP port: {local_port}")
    
    try:
        # Step 1: Send invitation
        log("Sending OTA invitation...")
        send_invitation(udp_sock, ip, port, file_size, file_md5, FLASH)
        
        # Step 2: Wait for response
        response, resp_addr = wait_response(udp_sock, timeout=10)
        
        if response is None:
            log("No response from device. Is OTA running?", "ERROR")
            return False
        
        log(f"Device response: {response}")
        
        # Step 3: Handle authentication if required
        if response.startswith("AUTH"):
            parts = response.split()
            if len(parts) >= 2:
                nonce = parts[1]
                log(f"Authentication required (nonce: {nonce[:8]}...)")
                
                if not password:
                    log("Password required but not provided!", "ERROR")
                    return False
                
                authenticate(udp_sock, ip, port, password, nonce)
                
                # Wait for OK after auth
                response, resp_addr = wait_response(udp_sock)
                if response is None:
                    log("No response after authentication", "ERROR")
                    return False
                log(f"Auth response: {response}")
        
        if response != "OK":
            log(f"Unexpected response: {response}", "ERROR")
            return False
        
        # Step 4: Connect TCP for file transfer
        log("Connecting for file transfer...")
        
        tcp_sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        tcp_sock.settimeout(30)
        
        try:
            tcp_sock.connect((ip, local_port))
        except socket.error:
            # Device connects to us instead on some implementations
            log("Waiting for device to connect...")
            
            # Create server socket
            server_sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
            server_sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            server_sock.bind(('', local_port))
            server_sock.listen(1)
            server_sock.settimeout(30)
            
            try:
                tcp_sock, client_addr = server_sock.accept()
                log(f"Device connected from {client_addr}")
            except socket.timeout:
                log("Device did not connect for file transfer", "ERROR")
                server_sock.close()
                return False
            finally:
                server_sock.close()
        
        # Step 5: Send firmware
        log("Uploading firmware...")
        
        bytes_sent = 0
        chunk_size = 1024
        last_percent = -1
        
        start_time = time.time()
        
        while bytes_sent < file_size:
            chunk = firmware_data[bytes_sent:bytes_sent + chunk_size]
            tcp_sock.send(chunk)
            bytes_sent += len(chunk)
            
            percent = int((bytes_sent * 100) / file_size)
            if percent != last_percent and percent % 10 == 0:
                elapsed = time.time() - start_time
                speed = bytes_sent / elapsed / 1024 if elapsed > 0 else 0
                print(f"  Progress: {percent}% ({bytes_sent}/{file_size} bytes, {speed:.1f} KB/s)")
                last_percent = percent
        
        elapsed = time.time() - start_time
        log(f"Upload complete in {elapsed:.1f}s ({file_size/elapsed/1024:.1f} KB/s)")
        
        # Step 6: Wait for final response
        tcp_sock.settimeout(30)
        try:
            final_response = tcp_sock.recv(32).decode().strip()
            log(f"Device response: {final_response}")
            
            if final_response == "OK":
                log("OTA update successful! Device is rebooting...", "SUCCESS")
                return True
            else:
                log(f"OTA failed: {final_response}", "ERROR")
                return False
        except socket.timeout:
            # Some implementations don't send final response before reboot
            log("Device rebooting (no final response)", "SUCCESS")
            return True
        finally:
            tcp_sock.close()
            
    except Exception as e:
        log(f"Error: {e}", "ERROR")
        return False
    finally:
        udp_sock.close()


def main():
    parser = argparse.ArgumentParser(
        description="Push firmware to Arduino device via OTA",
        formatter_class=argparse.RawDescriptionHelpFormatter,
        epilog="""
Examples:
  %(prog)s 10.0.1.140 firmware.bin
  %(prog)s 10.0.1.140 firmware.bin --password onetouch
  %(prog)s 10.0.1.140 ../build/sketch/sketch.ino.bin -p onetouch
        """
    )
    
    parser.add_argument("ip", help="Device IP address")
    parser.add_argument("firmware", help="Path to firmware .bin file")
    parser.add_argument("-p", "--password", default="", help="OTA password")
    parser.add_argument("--port", type=int, default=DEFAULT_PORT, help=f"OTA port (default: {DEFAULT_PORT})")
    
    args = parser.parse_args()
    
    print()
    print("=" * 50)
    print("  OneTouch OTA Push Tool")
    print("=" * 50)
    print()
    
    success = upload_firmware(args.ip, args.firmware, args.password, args.port)
    
    print()
    sys.exit(0 if success else 1)


if __name__ == "__main__":
    main()

