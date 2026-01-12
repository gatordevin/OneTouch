#!/bin/bash
# OneTouch Jetson Services Launcher
# Runs Robot Controller + RealSense Server together

set -e

LEFT_IP="${1:-10.0.0.94}"
RIGHT_IP="${2:-10.0.0.93}"

cd ~/onetouch

# Colors
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
NC='\033[0m'

echo -e "${GREEN}Starting OneTouch services...${NC}"
echo "  Left motor:  $LEFT_IP"
echo "  Right motor: $RIGHT_IP"
echo ""

# Cleanup function
cleanup() {
    echo ""
    echo -e "${YELLOW}[LAUNCHER] Stopping services...${NC}"
    kill $CAM_PID $BOT_PID 2>/dev/null || true
    wait $CAM_PID $BOT_PID 2>/dev/null || true
    echo -e "${GREEN}[LAUNCHER] Services stopped.${NC}"
    exit 0
}
trap cleanup INT TERM EXIT

# Start RealSense server in background
echo -e "${GREEN}[LAUNCHER] Starting RealSense server...${NC}"
(
    source /home/farmspace/slam/.venv/bin/activate
    export PYTHONUNBUFFERED=1
    exec python3 -u realsense_server.py 2>&1 | sed -u 's/^/[CAM] /'
) &
CAM_PID=$!

# Wait for camera to initialize
sleep 3

# Start Robot Controller in background  
echo -e "${GREEN}[LAUNCHER] Starting Robot Controller...${NC}"
(
    export PATH=/opt/java/current/bin:$PATH
    exec java --enable-preview -cp onetouch-robot.jar \
        com.onetouch.robot.JetsonRobotController \
        --left "$LEFT_IP" --right "$RIGHT_IP" 2>&1 | sed -u 's/^/[BOT] /'
) &
BOT_PID=$!

echo ""
echo -e "${GREEN}[LAUNCHER] Both services running. Press Ctrl+C to stop.${NC}"
echo ""

# Wait for either process to exit
wait -n $CAM_PID $BOT_PID 2>/dev/null || true

# If one died, kill the other
cleanup

