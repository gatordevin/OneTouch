// OneTouch Telemetry Schema
// Defines field types, units, ranges, and visualization hints

const TelemetrySchema = {
    // Timestamp
    t: {
        name: "Time",
        type: "int",
        unit: "ms",
        description: "Elapsed time since session start"
    },
    
    // === VELOCITY ===
    linear: {
        name: "Linear Velocity",
        type: "float",
        unit: "m/s",
        min: -3.0,
        max: 3.0,
        precision: 3,
        chart: "line",
        color: "#58a6ff",
        description: "Robot linear velocity (forward/backward)"
    },
    angular: {
        name: "Angular Velocity",
        type: "float",
        unit: "rad/s",
        min: -6.0,
        max: 6.0,
        precision: 3,
        chart: "line",
        color: "#a371f7",
        description: "Robot angular velocity (turning)"
    },
    
    // === WHEEL VELOCITIES ===
    leftWheel: {
        name: "Left Wheel Command",
        type: "float",
        unit: "t/s",
        min: -3.0,
        max: 3.0,
        precision: 3,
        chart: "line",
        color: "#3fb950",
        lineStyle: "dashed",
        description: "Commanded left wheel velocity"
    },
    rightWheel: {
        name: "Right Wheel Command",
        type: "float",
        unit: "t/s",
        min: -3.0,
        max: 3.0,
        precision: 3,
        chart: "line",
        color: "#f85149",
        lineStyle: "dashed",
        description: "Commanded right wheel velocity"
    },
    leftActual: {
        name: "Left Wheel Actual",
        type: "float",
        unit: "t/s",
        min: -3.0,
        max: 3.0,
        precision: 3,
        chart: "line",
        color: "#3fb950",
        description: "Measured left wheel velocity from ODrive"
    },
    rightActual: {
        name: "Right Wheel Actual",
        type: "float",
        unit: "t/s",
        min: -3.0,
        max: 3.0,
        precision: 3,
        chart: "line",
        color: "#f85149",
        description: "Measured right wheel velocity from ODrive"
    },
    
    // === CONTROL INPUTS ===
    throttle: {
        name: "Throttle",
        type: "float",
        unit: "",
        min: -1.0,
        max: 1.0,
        precision: 2,
        chart: "line",
        color: "#58a6ff",
        fill: true,
        description: "Throttle input (-1 to 1)"
    },
    steering: {
        name: "Steering",
        type: "float",
        unit: "",
        min: -1.0,
        max: 1.0,
        precision: 2,
        chart: "line",
        color: "#d29922",
        fill: true,
        description: "Steering input (-1 to 1)"
    },
    
    // === STATUS FLAGS ===
    safety: {
        name: "Safety Enabled",
        type: "bool",
        chart: "status",
        color: "#3fb950",
        description: "Whether safety system is active"
    },
    ready: {
        name: "Motors Ready",
        type: "bool",
        chart: "status",
        color: "#3fb950",
        description: "Whether motors are ready to drive"
    },
    leftConnected: {
        name: "Left Connected",
        type: "bool",
        chart: "status",
        color: "#3fb950",
        description: "Left motor controller connection status"
    },
    rightConnected: {
        name: "Right Connected",
        type: "bool",
        chart: "status",
        color: "#3fb950",
        description: "Right motor controller connection status"
    },
    hasError: {
        name: "Has Error",
        type: "bool",
        chart: "status",
        color: "#f85149",
        description: "Whether any motor has an error"
    },
    
    // === CONFIGURATION ===
    maxSpeed: {
        name: "Max Speed",
        type: "float",
        unit: "m/s",
        min: 0,
        max: 5.0,
        precision: 2,
        chart: "value",
        description: "Maximum allowed linear speed"
    },
    linearAccel: {
        name: "Linear Accel",
        type: "float",
        unit: "m/s²",
        min: 0,
        max: 10.0,
        precision: 1,
        chart: "value",
        description: "Linear acceleration limit"
    },
    linearDecel: {
        name: "Linear Decel",
        type: "float",
        unit: "m/s²",
        min: 0,
        max: 20.0,
        precision: 1,
        chart: "value",
        description: "Linear deceleration limit"
    },
    
    // === ERROR INFO ===
    leftError: {
        name: "Left Error Code",
        type: "int",
        chart: "value",
        description: "ODrive error code for left motor"
    },
    rightError: {
        name: "Right Error Code",
        type: "int",
        chart: "value",
        description: "ODrive error code for right motor"
    },
    
    // === MOTOR STATE ===
    leftState: {
        name: "Left Motor State",
        type: "enum",
        values: {0: "UNKNOWN", 1: "IDLE", 2: "ENGAGED", 3: "ERROR", 4: "CALIBRATING"},
        chart: "status",
        description: "Left motor state"
    },
    rightState: {
        name: "Right Motor State",
        type: "enum",
        values: {0: "UNKNOWN", 1: "IDLE", 2: "ENGAGED", 3: "ERROR", 4: "CALIBRATING"},
        chart: "status",
        description: "Right motor state"
    },
    
    // === ELECTRICAL ===
    busVoltage: {
        name: "Bus Voltage",
        type: "float",
        unit: "V",
        min: 30.0,
        max: 60.0,
        warningLow: 36.0,
        warningHigh: 54.0,
        precision: 1,
        chart: "line",
        color: "#d29922",
        fill: true,
        description: "ODrive bus voltage (battery level)"
    },
    
    // === PHYSICAL CONFIG ===
    wheelDiameter: {
        name: "Wheel Diameter",
        type: "float",
        unit: "m",
        precision: 4,
        chart: "value",
        description: "Wheel diameter in meters"
    },
    wheelBase: {
        name: "Wheel Base",
        type: "float",
        unit: "m",
        precision: 4,
        chart: "value",
        description: "Distance between wheels"
    },
    
    // === ODRIVE LIMITS ===
    velLimit: {
        name: "Velocity Limit",
        type: "float",
        unit: "t/s",
        min: 0,
        max: 10.0,
        precision: 2,
        chart: "value",
        description: "ODrive velocity limit"
    },
    currentLimit: {
        name: "Current Limit",
        type: "float",
        unit: "A",
        min: 0,
        max: 60.0,
        precision: 1,
        chart: "value",
        description: "ODrive current limit"
    },
    accelLimit: {
        name: "Accel Limit",
        type: "float",
        unit: "t/s²",
        min: 0,
        max: 10.0,
        precision: 2,
        chart: "value",
        description: "ODrive acceleration limit"
    },
    decelLimit: {
        name: "Decel Limit",
        type: "float",
        unit: "t/s²",
        min: 0,
        max: 10.0,
        precision: 2,
        chart: "value",
        description: "ODrive deceleration limit"
    },
    
    // === CONNECTION QUALITY - LEFT ===
    leftLink: {
        name: "Left Link Quality",
        type: "enum",
        values: ["DISCONNECTED", "POOR", "FAIR", "GOOD", "EXCELLENT"],
        chart: "status",
        description: "Left motor connection quality"
    },
    leftTelHz: {
        name: "Left Telemetry Hz",
        type: "float",
        unit: "Hz",
        min: 0,
        max: 50.0,
        precision: 1,
        chart: "line",
        color: "#39c5cf",
        description: "Left motor telemetry rate"
    },
    leftTelAge: {
        name: "Left Telemetry Age",
        type: "int",
        unit: "ms",
        min: 0,
        max: 5000,
        chart: "line",
        description: "Time since last left motor telemetry"
    },
    leftDropRate: {
        name: "Left Drop Rate",
        type: "float",
        unit: "%",
        min: 0,
        max: 100.0,
        precision: 2,
        chart: "line",
        description: "Left motor packet drop rate"
    },
    leftCmdSent: {
        name: "Left Commands Sent",
        type: "int",
        chart: "value",
        description: "Total commands sent to left motor"
    },
    leftHbSuccess: {
        name: "Left Heartbeat Success",
        type: "float",
        unit: "%",
        min: 0,
        max: 100.0,
        precision: 1,
        chart: "line",
        description: "Left motor heartbeat success rate"
    },
    leftRttMs: {
        name: "Left RTT",
        type: "float",
        unit: "ms",
        min: 0,
        max: 500.0,
        precision: 1,
        chart: "line",
        color: "#3fb950",
        description: "Left motor round-trip time"
    },
    
    // === CONNECTION QUALITY - RIGHT ===
    rightLink: {
        name: "Right Link Quality",
        type: "enum",
        values: ["DISCONNECTED", "POOR", "FAIR", "GOOD", "EXCELLENT"],
        chart: "status",
        description: "Right motor connection quality"
    },
    rightTelHz: {
        name: "Right Telemetry Hz",
        type: "float",
        unit: "Hz",
        min: 0,
        max: 50.0,
        precision: 1,
        chart: "line",
        color: "#a371f7",
        description: "Right motor telemetry rate"
    },
    rightTelAge: {
        name: "Right Telemetry Age",
        type: "int",
        unit: "ms",
        min: 0,
        max: 5000,
        chart: "line",
        description: "Time since last right motor telemetry"
    },
    rightDropRate: {
        name: "Right Drop Rate",
        type: "float",
        unit: "%",
        min: 0,
        max: 100.0,
        precision: 2,
        chart: "line",
        description: "Right motor packet drop rate"
    },
    rightCmdSent: {
        name: "Right Commands Sent",
        type: "int",
        chart: "value",
        description: "Total commands sent to right motor"
    },
    rightHbSuccess: {
        name: "Right Heartbeat Success",
        type: "float",
        unit: "%",
        min: 0,
        max: 100.0,
        precision: 1,
        chart: "line",
        description: "Right motor heartbeat success rate"
    },
    rightRttMs: {
        name: "Right RTT",
        type: "float",
        unit: "ms",
        min: 0,
        max: 500.0,
        precision: 1,
        chart: "line",
        color: "#f85149",
        description: "Right motor round-trip time"
    }
};

// Chart group definitions - which fields go together
const ChartGroups = {
    velocity: {
        name: "Robot Velocity",
        fields: ["linear", "angular"],
        type: "line"
    },
    wheels: {
        name: "Wheel Speeds",
        fields: ["leftActual", "rightActual", "leftWheel", "rightWheel"],
        type: "line",
        description: "Actual vs Commanded wheel velocities"
    },
    control: {
        name: "Control Inputs",
        fields: ["throttle", "steering"],
        type: "line",
        yMin: -1.1,
        yMax: 1.1
    },
    connection: {
        name: "Connection Quality",
        fields: ["leftRttMs", "rightRttMs"],
        secondaryFields: ["leftTelHz", "rightTelHz"],
        type: "dual-axis"
    },
    voltage: {
        name: "Bus Voltage",
        fields: ["busVoltage"],
        type: "line"
    },
    status: {
        name: "Status",
        fields: ["safety", "ready", "leftConnected", "rightConnected", "hasError"],
        type: "status-bar"
    }
};

// Helper to format value with unit
function formatValue(fieldName, value) {
    const schema = TelemetrySchema[fieldName];
    if (!schema) return value;
    
    if (schema.type === 'bool') {
        return value ? 'Yes' : 'No';
    }
    if (schema.type === 'enum' && schema.values) {
        return schema.values[value] || value;
    }
    if (schema.type === 'float' && schema.precision !== undefined) {
        return value.toFixed(schema.precision) + (schema.unit ? ' ' + schema.unit : '');
    }
    if (schema.unit) {
        return value + ' ' + schema.unit;
    }
    return value;
}

// Export for use in viewer
if (typeof module !== 'undefined') {
    module.exports = { TelemetrySchema, ChartGroups, formatValue };
}

