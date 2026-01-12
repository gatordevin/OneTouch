// === Robot Drive Dashboard ===

// Connection state
let evtSource = null;
let reconnectTimer = null;
let connectionLost = false;
let lastMessageTime = 0;

// Input handling
let keys = new Set();
let throttle = 0;
let steering = 0;

// Camera
let cameraCanvas = null;
let cameraCtx = null;
let cameraRunning = false;
let cameraStream = null;

// GPS Map
let gpsMap = null;
let gpsTrailLayer = null;
let gpsTrailPoints = [];
let robotMarker = null;
let accuracyCircle = null;
let boundaryPolygon = null;
let boundaryPoints = [];
let boundaryMarkers = [];
let isDrawingBoundary = false;
const MAX_TRAIL_POINTS = 2000;

// Recording
let recordingStatus = 'stopped'; // stopped, recording, paused

// Initialize everything when page loads
document.addEventListener('DOMContentLoaded', function() {
    initCanvas();
    initConnection();
    initControls();
    initCamera();
    initGpsMap();
    initRecording();

    // Hide error banner initially
    document.getElementById('error-banner').style.display = 'none';
});

// === Connection Management ===

function initConnection() {
    connectToJetson();

    // Check connection health every second
    setInterval(() => {
        if (Date.now() - lastMessageTime > 3000 && !connectionLost) {
            showConnectionError();
        } else if (Date.now() - lastMessageTime < 2000 && connectionLost) {
            hideConnectionError();
        }
    }, 1000);
}

function connectToJetson() {
    if (evtSource) {
        evtSource.close();
    }

    try {
        evtSource = new EventSource('/api/telemetry');

        evtSource.onmessage = function(event) {
            lastMessageTime = Date.now();
            try {
                const data = JSON.parse(event.data);
                updateDashboard(data);
            } catch (e) {
                console.error('Failed to parse telemetry:', e);
            }
        };

        evtSource.onerror = function() {
            console.error('EventSource error');
            if (!connectionLost) {
                showConnectionError();
            }
            // Try to reconnect after a delay
            if (reconnectTimer) clearTimeout(reconnectTimer);
            reconnectTimer = setTimeout(connectToJetson, 2000);
        };

        evtSource.onopen = function() {
            console.log('Connected to Jetson telemetry');
            hideConnectionError();
        };

    } catch (e) {
        console.error('Failed to create EventSource:', e);
        if (reconnectTimer) clearTimeout(reconnectTimer);
        reconnectTimer = setTimeout(connectToJetson, 2000);
    }
}

function showConnectionError() {
    connectionLost = true;
    document.getElementById('error-banner').style.display = 'flex';
    document.getElementById('jetson-ip').textContent = 'disconnected';
    document.getElementById('jetson-ip').style.color = '#ef4444';
}

function hideConnectionError() {
    connectionLost = false;
    document.getElementById('error-banner').style.display = 'none';
    document.getElementById('jetson-ip').textContent = window.location.hostname + ':8080';
    document.getElementById('jetson-ip').style.color = '';
}

// === Dashboard Updates ===

function updateDashboard(data) {
    // Drive status
    updateValue('linear', data.linear || 0, 2);
    updateValue('angular', data.angular || 0, 2);
    updateValue('throttle', data.throttle || 0, 2);
    updateValue('steering', data.steering || 0, 2);

    // Wheel feedback
    updateValue('left-vel', data.leftWheel || 0, 2);
    updateValue('right-vel', data.rightWheel || 0, 2);
    updateValue('left-actual', data.leftActual || 0, 2);
    updateValue('right-actual', data.rightActual || 0, 2);

    // Settings
    updateValue('max-speed', data.maxSpeed || 1.5, 2);
    updateValue('accel', data.linAccel || 2.0, 1);
    updateValue('decel', data.linDecel || 4.0, 1);

    // Connection status
    updateConnectionStatus(data);

    // GPS data
    if (data.gpsLat && data.gpsLon) {
        updateGpsData(data);
        addGpsPoint(data.gpsLat, data.gpsLon, data.gpsHAcc || 0, data.gpsFix || 0);
    }

    // IMU data
    if (data.imuAx !== undefined) {
        updateImuData(data);
    }

    // Motor limits
    updateMotorLimits(data);
}

function updateValue(id, value, decimals) {
    const el = document.getElementById(id);
    if (el) {
        el.textContent = Number(value).toFixed(decimals);
    }
}

function updateConnectionStatus(data) {
    // Jetson ↔ Laptop
    updateConnectionQuality('conn-status', data.latency || 0);
    updateValue('conn-latency', data.latency || 0, 1);
    updateValue('conn-rate', data.updateHz || 0, 1);
    updateValue('conn-loss', data.packetLoss || 0, 1);
    updateValue('cmds-sent', data.cmdsSent || 0, 0);
    updateValue('acks', data.acks || 0, 0);

    // Left motor
    updateMotorConnection('left', data);
    updateValue('left-latency', data.leftRtt || 0, 1);
    updateValue('left-drop', data.leftDropRate || 0, 1);
    updateValue('left-tel-rate', data.leftTelHz || 0, 1);
    updateValue('left-tel-age', data.leftTelAge || 0, 0);
    updateValue('left-hb', data.leftHbSucc || 0, 1);

    // Right motor
    updateMotorConnection('right', data);
    updateValue('right-latency', data.rightRtt || 0, 1);
    updateValue('right-drop', data.rightDropRate || 0, 1);
    updateValue('right-tel-rate', data.rightTelHz || 0, 1);
    updateValue('right-tel-age', data.rightTelAge || 0, 0);
    updateValue('right-hb', data.rightHbSucc || 0, 1);
}

function updateConnectionQuality(prefix, latency) {
    const el = document.getElementById(prefix + '-status');
    if (!el) return;

    let quality, color;
    if (latency < 10) {
        quality = '🔗'; color = 'var(--accent)';
    } else if (latency < 50) {
        quality = '🔗'; color = '#fbbf24';
    } else {
        quality = '⚠️'; color = '#ef4444';
    }
    el.textContent = quality;
    el.style.color = color;
}

function updateMotorConnection(side, data) {
    const connected = data[side + 'Conn'];
    const latency = data[side + 'Rtt'] || 0;
    const el = document.getElementById(side + '-status');

    if (!el) return;

    let quality, color;
    if (!connected) {
        quality = '❌'; color = '#ef4444';
    } else if (latency < 20) {
        quality = '🔗'; color = 'var(--accent)';
    } else if (latency < 50) {
        quality = '🔗'; color = '#fbbf24';
    } else {
        quality = '⚠️'; color = '#ef4444';
    }
    el.textContent = quality;
    el.style.color = color;
}

function updateGpsData(data) {
    updateValue('gps-lat', data.gpsLat || 0, 6);
    updateValue('gps-lon', data.gpsLon || 0, 6);
    updateValue('gps-alt', data.gpsAlt || 0, 1);
    updateValue('gps-acc', data.gpsHAcc || 0, 2);
    updateValue('gps-speed', data.gpsSpeed || 0, 1);
    updateValue('gps-heading', data.gpsHeading || '--', 0);

    // Fix type and satellite count
    const fixType = data.gpsFix || 0;
    const sats = data.gpsSats || 0;
    const rtk = data.gpsRtk ? 'RTK' : 'NO RTK';

    document.getElementById('gpsStats').textContent = getFixTypeName(fixType);
    document.getElementById('gpsSats').textContent = sats + ' Satellites';
    document.getElementById('gpsRtk').textContent = rtk;
}

function getFixTypeName(fixType) {
    switch (fixType) {
        case 0: return 'No Fix';
        case 1: return 'Dead Reckoning';
        case 2: return '2D Fix';
        case 3: return '3D Fix';
        case 4: return 'GNSS + Dead Reckoning';
        case 5: return 'Time Only';
        case 6: return 'RTK Fixed';
        case 7: return 'RTK Float';
        default: return 'Unknown';
    }
}

function updateImuData(data) {
    updateValue('ax', data.imuAx || 0, 2);
    updateValue('ay', data.imuAy || 0, 2);
    updateValue('az', data.imuAz || 0, 2);
    updateValue('gx', data.imuGx || 0, 2);
    updateValue('gy', data.imuGy || 0, 2);
    updateValue('gz', data.imuGz || 0, 2);

    const status = data.imuOk ? 'OK' : 'ERROR';
    document.getElementById('imuStatus').textContent = status;
    document.getElementById('imuStatus').style.color = data.imuOk ? 'var(--accent)' : '#ef4444';
}

function updateMotorLimits(data) {
    updateValue('vel-limit', data.velLim || 0, 2);
    updateValue('current-limit', data.curLim || 0, 1);
    updateValue('accel-limit', data.accLim || 0, 2);
    updateValue('decel-limit', data.decLim || 0, 2);

    const state = data.motorState || 'UNKNOWN';
    document.getElementById('motorLimitsStatus').textContent = state;
}

// === Input Controls ===

function initControls() {
    // Keyboard handling
    document.addEventListener('keydown', e => {
        if (e.repeat) return;
        keys.add(e.key.toLowerCase());
        updateInput();
    });

    document.addEventListener('keyup', e => {
        keys.delete(e.key.toLowerCase());
        updateInput();
    });

    // WASD keys
    document.querySelectorAll('[data-key]').forEach(el => {
        el.addEventListener('mousedown', () => {
            keys.add(el.dataset.key);
            updateInput();
        });
        el.addEventListener('mouseup', () => {
            keys.delete(el.dataset.key);
            updateInput();
        });
        el.addEventListener('mouseleave', () => {
            keys.delete(el.dataset.key);
            updateInput();
        });
    });

    // Settings sliders
    document.getElementById('max-speed-slider').addEventListener('input', e => {
        const val = parseFloat(e.target.value);
        document.getElementById('max-speed').textContent = val.toFixed(2) + ' m/s';
        sendConfig('maxSpeed', val);
    });

    document.getElementById('accel-slider').addEventListener('input', e => {
        const val = parseFloat(e.target.value);
        document.getElementById('accel').textContent = val.toFixed(1) + ' m/s²';
        sendConfig('accel', val);
    });

    document.getElementById('decel-slider').addEventListener('input', e => {
        const val = parseFloat(e.target.value);
        document.getElementById('decel').textContent = val.toFixed(1) + ' m/s²';
        sendConfig('decel', val);
    });
}

function updateInput() {
    // Calculate throttle and steering from keys
    let forward = keys.has('w') || keys.has('arrowup') ? 1 : 0;
    let backward = keys.has('s') || keys.has('arrowdown') ? 1 : 0;
    let left = keys.has('a') || keys.has('arrowleft') ? 1 : 0;
    let right = keys.has('d') || keys.has('arrowright') ? 1 : 0;

    throttle = forward - backward;
    steering = right - left;

    // Update UI
    document.querySelectorAll('[data-key]').forEach(el => {
        el.classList.toggle('active', keys.has(el.dataset.key));
    });

    sendDrive();
}

async function sendDrive() {
    try {
        await fetch('/api/drive', {
            method: 'POST',
            headers: {'Content-Type': 'application/json'},
            body: JSON.stringify({throttle, steering})
        });
    } catch (e) {
        console.error('Failed to send drive command:', e);
    }
}

async function sendConfig(param, value) {
    try {
        await fetch('/api/config', {
            method: 'POST',
            headers: {'Content-Type': 'application/json'},
            body: JSON.stringify({param, value})
        });
    } catch (e) {
        console.error('Failed to send config:', e);
    }
}

// === Camera ===

function initCanvas() {
    cameraCanvas = document.getElementById('cameraCanvas');
    if (cameraCanvas) {
        cameraCtx = cameraCanvas.getContext('2d');
    }
}

function initCamera() {
    // Camera toggle button
    document.getElementById('cameraToggle').addEventListener('click', toggleCamera);
}

function toggleCamera() {
    cameraRunning = !cameraRunning;
    const btn = document.getElementById('cameraToggle');

    if (cameraRunning) {
        btn.textContent = 'Stop Camera';
        startCameraStream();
    } else {
        btn.textContent = 'Start Camera';
        stopCameraStream();
    }
}

function startCameraStream() {
    if (cameraStream) return;

    // Create a simple animated placeholder for camera feed
    let frameCount = 0;
    cameraStream = setInterval(() => {
        if (!cameraRunning || !cameraCtx) return;

        // Create a simple animated pattern
        const w = cameraCanvas.width = cameraCanvas.offsetWidth;
        const h = cameraCanvas.height = cameraCanvas.offsetHeight;

        cameraCtx.fillStyle = '#0a0a10';
        cameraCtx.fillRect(0, 0, w, h);

        // Draw some animated content
        cameraCtx.fillStyle = '#22d97b';
        cameraCtx.fillRect(10, 10, 100 + Math.sin(frameCount * 0.1) * 20, 60);

        cameraCtx.fillStyle = '#fff';
        cameraCtx.font = '12px monospace';
        cameraCtx.fillText('Camera Feed Placeholder', 10, 100);
        cameraCtx.fillText(frameCount + ' frames', 10, 120);

        frameCount++;
    }, 100);

    document.getElementById('cameraStats').textContent = 'Running...';
}

function stopCameraStream() {
    if (cameraStream) {
        clearInterval(cameraStream);
        cameraStream = null;
    }

    if (cameraCtx) {
        const w = cameraCanvas.width;
        const h = cameraCanvas.height;
        cameraCtx.fillStyle = '#0a0a10';
        cameraCtx.fillRect(0, 0, w, h);
        cameraCtx.fillStyle = '#666';
        cameraCtx.font = '14px monospace';
        cameraCtx.textAlign = 'center';
        cameraCtx.fillText('Camera Stopped', w/2, h/2);
        cameraCtx.textAlign = 'left';
    }

    document.getElementById('cameraStats').textContent = 'Stopped';
}

// === GPS Map ===

function initGpsMap() {
    const container = document.getElementById('gpsMapContainer');
    if (!container || gpsMap) return;

    // Create map centered on default location (will update when GPS arrives)
    gpsMap = L.map(container, {
        center: [29.6155, -82.1618],
        zoom: 18,
        zoomControl: true
    });

    // ESRI World Imagery (free satellite tiles)
    L.tileLayer('https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}', {
        maxZoom: 20,
        attribution: 'Imagery © Esri'
    }).addTo(gpsMap);

    // Trail polyline
    gpsTrailLayer = L.polyline([], {
        color: '#22d97b',
        weight: 3,
        opacity: 0.7
    }).addTo(gpsMap);

    // Robot marker
    robotMarker = L.circleMarker([0, 0], {
        radius: 8,
        color: '#fff',
        weight: 2,
        fillColor: '#22d97b',
        fillOpacity: 1
    });

    // Accuracy circle
    accuracyCircle = L.circle([0, 0], {
        radius: 1,
        color: '#22d97b',
        weight: 1,
        fillColor: '#22d97b',
        fillOpacity: 0.15
    });

    // Click handler for boundary drawing
    gpsMap.on('click', onMapClick);

    console.log('GPS map initialized');
}

function onMapClick(e) {
    if (!isDrawingBoundary) return;

    const lat = e.latlng.lat;
    const lon = e.latlng.lng;

    // Add point to boundary
    boundaryPoints.push([lat, lon]);

    // Add marker
    const marker = L.circleMarker([lat, lon], {
        radius: 6,
        color: '#f59e0b',
        weight: 2,
        fillColor: '#fbbf24',
        fillOpacity: 0.8
    }).addTo(gpsMap);
    marker.bindTooltip('Point ' + boundaryPoints.length, {permanent: true, direction: 'top', offset: [0, -10]});
    boundaryMarkers.push(marker);

    // Update polygon
    updateBoundaryPolygon();

    // Show controls if we have 3+ points
    if (boundaryPoints.length >= 3) {
        document.getElementById('coverageControls').style.display = 'block';
        updateBoundaryInfo();
    }
}

function updateBoundaryPolygon() {
    if (boundaryPolygon) {
        gpsMap.removeLayer(boundaryPolygon);
    }

    if (boundaryPoints.length >= 3) {
        boundaryPolygon = L.polygon(boundaryPoints, {
            color: '#f59e0b',
            weight: 2,
            fillColor: '#fbbf24',
            fillOpacity: 0.2,
            dashArray: '5, 5'
        }).addTo(gpsMap);
    }
}

function updateBoundaryInfo() {
    const info = document.getElementById('boundaryInfo');
    if (boundaryPoints.length < 3) {
        info.innerHTML = 'Click on map to add boundary points (minimum 3)';
        return;
    }

    // Calculate approximate area
    const area = calculatePolygonArea(boundaryPoints);
    const areaAcres = area / 4047;
    const areaSqFt = area * 10.764;

    info.innerHTML = 'Boundary: ' + boundaryPoints.length + ' points | ' +
        'Area: ' + area.toFixed(0) + ' m² (' + areaAcres.toFixed(2) + ' acres)';
}

function calculatePolygonArea(points) {
    // Shoelace formula with lat/lon to meters conversion
    if (points.length < 3) return 0;

    const centerLat = points.reduce((s, p) => s + p[0], 0) / points.length;
    const metersPerDegLat = 111320;
    const metersPerDegLon = 111320 * Math.cos(centerLat * Math.PI / 180);

    let area = 0;
    for (let i = 0; i < points.length; i++) {
        const j = (i + 1) % points.length;
        const x1 = points[i][1] * metersPerDegLon;
        const y1 = points[i][0] * metersPerDegLat;
        const x2 = points[j][1] * metersPerDegLon;
        const y2 = points[j][0] * metersPerDegLat;
        area += x1 * y2 - x2 * y1;
    }
    return Math.abs(area / 2);
}

function toggleBoundaryDraw() {
    isDrawingBoundary = !isDrawingBoundary;
    const btn = document.getElementById('boundaryDrawBtn');
    const clearBtn = document.getElementById('clearBoundaryBtn');

    if (isDrawingBoundary) {
        btn.textContent = '✓ Done Drawing';
        btn.style.background = 'var(--accent)';
        btn.style.color = 'var(--bg)';
        clearBtn.style.display = 'inline';
        if (gpsMap) gpsMap.getContainer().style.cursor = 'crosshair';
    } else {
        btn.textContent = '📍 Draw Boundary';
        btn.style.background = '#1c1c28';
        btn.style.color = 'var(--text)';
        if (gpsMap) gpsMap.getContainer().style.cursor = '';
        
        // SEND THE BOUNDARY TO JETSON when done drawing!
        if (boundaryPoints.length >= 3) {
            sendBoundary();
            console.log('Boundary sent to Jetson: ' + boundaryPoints.length + ' points');
        }
    }
}

function clearBoundary() {
    boundaryPoints = [];
    boundaryMarkers.forEach(m => gpsMap.removeLayer(m));
    boundaryMarkers = [];
    if (boundaryPolygon) {
        gpsMap.removeLayer(boundaryPolygon);
        boundaryPolygon = null;
    }
    document.getElementById('coverageControls').style.display = 'none';
    document.getElementById('clearBoundaryBtn').style.display = 'none';
}

function clearGpsTrail() {
    gpsTrailPoints = [];
    if (gpsTrailLayer) {
        gpsTrailLayer.setLatLngs([]);
    }
}

function addGpsPoint(lat, lon, acc, fixType) {
    if (!lat || !lon || Math.abs(lat) < 0.001) return;
    if (!gpsMap) {
        initGpsMap();
        return;
    }

    // Add to trail
    gpsTrailPoints.push([lat, lon]);
    while (gpsTrailPoints.length > MAX_TRAIL_POINTS) {
        gpsTrailPoints.shift();
    }

    // Update trail polyline (only every 5 points for performance)
    if (gpsTrailPoints.length % 5 === 0) {
        gpsTrailLayer.setLatLngs(gpsTrailPoints);
    }

    // Update robot marker
    if (!robotMarker._map) {
        robotMarker.addTo(gpsMap);
        accuracyCircle.addTo(gpsMap);
    }
    robotMarker.setLatLng([lat, lon]);

    // Update accuracy circle
    accuracyCircle.setLatLng([lat, lon]);
    if (acc && acc > 0 && acc < 50) {
        accuracyCircle.setRadius(acc);
    }

    // Color robot marker by fix type
    let color = '#ef4444';
    if (fixType >= 6) color = '#00ffff';
    else if (fixType >= 5) color = '#22d97b';
    else if (fixType >= 4) color = '#4ade80';
    else if (fixType >= 3) color = '#fbbf24';
    robotMarker.setStyle({fillColor: color});

    // Pan map to follow robot (if not drawing boundary)
    if (!isDrawingBoundary && gpsTrailPoints.length <= 10) {
        gpsMap.setView([lat, lon], 18);
    }

    // Update stats
    document.getElementById('gpsTrailStats').textContent = gpsTrailPoints.length + ' pts';
}

async function sendBoundary() {
    if (boundaryPoints.length < 3) {
        console.warn('Cannot send boundary: need at least 3 points');
        return false;
    }

    try {
        console.log('Sending boundary to Jetson: ' + boundaryPoints.length + ' points');
        const resp = await fetch('/api/boundary', {
            method: 'POST',
            headers: {'Content-Type': 'application/json'},
            body: JSON.stringify({points: boundaryPoints})
        });
        if (resp.ok) {
            console.log('✅ Boundary sent to Jetson successfully');
            return true;
        } else {
            console.error('Failed to send boundary: ' + resp.status);
            return false;
        }
    } catch (e) {
        console.error('Failed to send boundary:', e);
        return false;
    }
}

async function startCoverage() {
    if (boundaryPoints.length < 3) {
        alert('Draw a boundary first (at least 3 points)');
        return;
    }

    // Always send boundary first to ensure Jetson has it
    await sendBoundary();

    const speed = document.getElementById('coverageSpeed').value / 100;

    try {
        const resp = await fetch('/api/coverage/start', {
            method: 'POST',
            headers: {'Content-Type': 'application/json'},
            body: JSON.stringify({speed: speed})
        });

        const result = await resp.json();
        
        if (resp.ok && result.ok) {
            document.getElementById('startCoverageBtn').style.display = 'none';
            document.getElementById('stopCoverageBtn').style.display = 'inline';
            document.getElementById('coverageStatus').textContent = 'Running...';
            document.getElementById('coverageStatus').style.color = 'var(--accent)';
        } else {
            alert('Failed to start coverage: ' + (result.error || 'Unknown error'));
            console.error('Coverage start failed:', result);
        }
    } catch (e) {
        console.error('Failed to start coverage:', e);
        alert('Failed to start coverage: ' + e.message);
    }
}

async function stopCoverage() {
    try {
        await fetch('/api/coverage/stop', {method: 'POST'});
    } catch (e) {}

    document.getElementById('startCoverageBtn').style.display = 'inline';
    document.getElementById('stopCoverageBtn').style.display = 'none';
    document.getElementById('coverageStatus').textContent = 'Stopped';
    document.getElementById('coverageStatus').style.color = 'var(--dim)';
}

// Coverage speed slider
document.getElementById('coverageSpeed')?.addEventListener('input', e => {
    document.getElementById('coverageSpeedVal').textContent = e.target.value + '%';
});

// === Data Recording Controls ===

function initRecording() {
    // Check recording status periodically
    setInterval(async () => {
        try {
            const resp = await fetch('/api/recording/status');
            if (resp.ok) {
                const status = await resp.json();
                const newStatus = status.status;
                if (newStatus !== recordingStatus) {
                    recordingStatus = newStatus;
                    updateRecordingUI();
                }
            }
        } catch (e) {
            // Ignore errors
        }
    }, 2000);
}

async function startRecording() {
    try {
        const resp = await fetch('/api/recording/start', {method: 'POST'});
        if (resp.ok) {
            recordingStatus = 'recording';
            updateRecordingUI();
            console.log('Recording started');
        }
    } catch (e) {
        console.error('Failed to start recording:', e);
    }
}

async function stopRecording() {
    try {
        const resp = await fetch('/api/recording/stop', {method: 'POST'});
        if (resp.ok) {
            recordingStatus = 'stopped';
            updateRecordingUI();
            console.log('Recording stopped');
        }
    } catch (e) {
        console.error('Failed to stop recording:', e);
    }
}

async function pauseRecording() {
    try {
        const resp = await fetch('/api/recording/pause', {method: 'POST'});
        if (resp.ok) {
            recordingStatus = 'paused';
            updateRecordingUI();
            console.log('Recording paused');
        }
    } catch (e) {
        console.error('Failed to pause recording:', e);
    }
}

async function resumeRecording() {
    try {
        const resp = await fetch('/api/recording/resume', {method: 'POST'});
        if (resp.ok) {
            recordingStatus = 'recording';
            updateRecordingUI();
            console.log('Recording resumed');
        }
    } catch (e) {
        console.error('Failed to resume recording:', e);
    }
}

function updateRecordingUI() {
    const statusEl = document.getElementById('recordingStatus');
    const startBtn = document.getElementById('startRecordingBtn');
    const stopBtn = document.getElementById('stopRecordingBtn');
    const pauseBtn = document.getElementById('pauseRecordingBtn');
    const resumeBtn = document.getElementById('resumeRecordingBtn');

    switch (recordingStatus) {
        case 'stopped':
            statusEl.textContent = 'Stopped';
            statusEl.style.color = 'var(--dim)';
            startBtn.style.display = 'inline';
            stopBtn.style.display = 'none';
            pauseBtn.style.display = 'none';
            resumeBtn.style.display = 'none';
            break;
        case 'recording':
            statusEl.textContent = '● Recording';
            statusEl.style.color = 'var(--danger)';
            startBtn.style.display = 'none';
            stopBtn.style.display = 'inline';
            pauseBtn.style.display = 'inline';
            resumeBtn.style.display = 'none';
            break;
        case 'paused':
            statusEl.textContent = '⏸️ Paused';
            statusEl.style.color = '#f59e0b';
            startBtn.style.display = 'none';
            stopBtn.style.display = 'inline';
            pauseBtn.style.display = 'none';
            resumeBtn.style.display = 'inline';
            break;
    }
}
