#!/bin/bash
# jetson-setup.sh - One-time setup on Jetson
# Run this ONCE after first deployment

set -e

BELLSOFT_VERSION="21.0.5+11"
BELLSOFT_JDK="bellsoft-jdk21.0.5+11-linux-aarch64.tar.gz"
BELLSOFT_URL="https://download.bell-sw.com/java/21.0.5+11/bellsoft-jdk21.0.5+11-linux-aarch64.tar.gz"
JAVA_INSTALL_DIR="/opt/java"

echo "=========================================="
echo "  OneTouch Jetson Setup"
echo "=========================================="
echo ""

# Move files from home to /opt/onetouch
echo "Setting up /opt/onetouch..."
sudo mkdir -p /opt/onetouch
sudo cp -r ~/onetouch/* /opt/onetouch/
sudo chown -R $USER:$USER /opt/onetouch
chmod +x /opt/onetouch/deploy/*.sh 2>/dev/null || true

# Install BellSoft Liberica JDK 21 if Java not present
echo ""
echo "Checking Java..."

# Check if java exists and is version 17+
JAVA_OK=false
if command -v java &> /dev/null; then
    JAVA_VER=$(java -version 2>&1 | head -1 | cut -d'"' -f2 | cut -d'.' -f1)
    if [ "$JAVA_VER" -ge 17 ] 2>/dev/null; then
        JAVA_OK=true
        echo "Java $JAVA_VER found: $(which java)"
    fi
fi

if [ "$JAVA_OK" = false ]; then
    echo "Java 17+ not found. Installing BellSoft Liberica JDK 21..."
    echo ""
    
    # Create install directory
    sudo mkdir -p $JAVA_INSTALL_DIR
    
    # Download BellSoft JDK
    echo "Downloading BellSoft Liberica JDK 21 for ARM64..."
    cd /tmp
    wget -q --show-progress "$BELLSOFT_URL" -O "$BELLSOFT_JDK"
    
    # Extract
    echo "Extracting..."
    sudo tar -xzf "$BELLSOFT_JDK" -C $JAVA_INSTALL_DIR
    rm "$BELLSOFT_JDK"
    
    # Find extracted directory name
    JDK_DIR=$(ls -d $JAVA_INSTALL_DIR/jdk-* 2>/dev/null | head -1)
    
    # Create symlink
    sudo ln -sfn "$JDK_DIR" $JAVA_INSTALL_DIR/current
    
    # Add to system PATH via profile.d
    echo "Configuring system PATH..."
    sudo tee /etc/profile.d/java.sh > /dev/null << 'EOF'
export JAVA_HOME=/opt/java/current
export PATH=$JAVA_HOME/bin:$PATH
EOF
    
    # Also add to current user's bashrc
    if ! grep -q "JAVA_HOME=/opt/java" ~/.bashrc; then
        echo 'export JAVA_HOME=/opt/java/current' >> ~/.bashrc
        echo 'export PATH=$JAVA_HOME/bin:$PATH' >> ~/.bashrc
    fi
    
    # Source it for current session
    export JAVA_HOME=/opt/java/current
    export PATH=$JAVA_HOME/bin:$PATH
    
    echo ""
    echo "BellSoft Liberica JDK installed:"
    java -version
else
    echo "Java is already installed and sufficient"
fi

# Install Python dependencies for AI server
echo ""
echo "Installing Python dependencies for AI server..."
pip3 install --user pyzmq pillow numpy || pip3 install pyzmq pillow numpy

# Install Python dependencies for SLAM publisher (if venv exists)
SLAM_VENV="/home/farmspace/slam/.venv"
if [ -d "$SLAM_VENV" ]; then
    echo ""
    echo "Found SLAM venv at $SLAM_VENV"
    echo "Installing SLAM publisher dependencies..."
    $SLAM_VENV/bin/pip install pyzmq protobuf numpy || echo "Note: Some SLAM deps may need manual install"
else
    echo ""
    echo "Note: SLAM venv not found at $SLAM_VENV"
    echo "If using SLAM, install deps manually into your venv"
fi

# Make Python scripts executable
chmod +x /opt/onetouch/python/*.py 2>/dev/null || true

# Copy systemd service files
echo ""
echo "Installing systemd services..."
sudo cp /opt/onetouch/deploy/onetouch-robot.service /etc/systemd/system/
sudo cp /opt/onetouch/deploy/onetouch-ai.service /etc/systemd/system/

# Reload systemd
sudo systemctl daemon-reload

# Enable services (start on boot)
sudo systemctl enable onetouch-robot
# sudo systemctl enable onetouch-ai  # Uncomment if you want AI server

echo ""
echo "=========================================="
echo "  Setup Complete!"
echo "=========================================="
echo ""
echo "Files installed to: /opt/onetouch/"
echo ""
echo "Start robot service with:"
echo "  sudo systemctl start onetouch-robot"
echo ""
echo "View logs with:"
echo "  journalctl -u onetouch-robot -f"
echo ""
echo "Or run manually in mock mode:"
echo "  java --enable-preview -jar /opt/onetouch/onetouch-robot.jar --mock"
echo ""

