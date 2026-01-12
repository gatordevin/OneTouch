package com.onetouch.sim;

import com.jme3.app.SimpleApplication;
import com.jme3.bullet.BulletAppState;
import com.jme3.bullet.collision.shapes.BoxCollisionShape;
import com.jme3.bullet.collision.shapes.MeshCollisionShape;
import com.jme3.bullet.control.RigidBodyControl;
import com.jme3.font.BitmapFont;
import com.jme3.font.BitmapText;
import com.jme3.input.KeyInput;
import com.jme3.input.controls.ActionListener;
import com.jme3.input.controls.KeyTrigger;
import com.jme3.light.AmbientLight;
import com.jme3.light.DirectionalLight;
import com.jme3.material.Material;
import com.jme3.math.ColorRGBA;
import com.jme3.math.FastMath;
import com.jme3.math.Quaternion;
import com.jme3.math.Vector3f;
import com.jme3.post.FilterPostProcessor;
import com.jme3.post.filters.FXAAFilter;
import com.jme3.post.filters.ToneMapFilter;
import com.jme3.post.ssao.SSAOFilter;
import com.jme3.scene.Geometry;
import com.jme3.scene.Mesh;
import com.jme3.scene.Node;
import com.jme3.scene.VertexBuffer;
import com.jme3.renderer.queue.RenderQueue;
import com.jme3.scene.shape.Box;
import com.jme3.scene.shape.Cylinder;
import com.jme3.shadow.DirectionalLightShadowRenderer;
import com.jme3.system.AppSettings;
import com.jme3.texture.Image;
import com.jme3.texture.Texture;
import com.jme3.texture.Texture2D;
import com.jme3.util.BufferUtils;
import com.onetouch.OneTouch;
import com.onetouch.core.OneTouchContext;
import com.onetouch.core.Publisher;
import com.onetouch.core.Subscriber;
import com.onetouch.serial.JsonSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Random;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.nio.ByteBuffer;

/**
 * 3D Robot Simulator with OneTouch messaging integration.
 */
public class RobotSimulator extends SimpleApplication implements ActionListener {
    
    private static final Logger log = LoggerFactory.getLogger(RobotSimulator.class);
    
    // Terrain settings
    private static final int TERRAIN_SIZE = 128;  // Higher resolution for fine bumps
    private static final float TERRAIN_SCALE = 0.75f;  // Smaller grid = more detail
    private static final float MAX_HEIGHT = 4f;
    private static final float TERRAIN_TEX_REPEAT = 28f; // higher = more detail per meter
    private static final boolean SHOW_TERRAIN_GRID = false;
    
    // Messaging
    private OneTouchContext otCtx;
    private Publisher commandPublisher;
    private Publisher telemetryPublisher;
    private Subscriber commandSubscriber;
    private final JsonSerializer serializer = new JsonSerializer();
    
    // Physics
    private BulletAppState bulletAppState;
    private SimulatedRobot robot;
    private float[] heightData;
    
    // Input state
    private boolean forward, backward, left, right;
    
    // HUD
    private BitmapText hudText;
    private BitmapText latencyText;
    
    // Metrics
    private final AtomicInteger commandsSent = new AtomicInteger(0);
    private final AtomicInteger commandsReceived = new AtomicInteger(0);
    private final ConcurrentLinkedQueue<Long> latencySamples = new ConcurrentLinkedQueue<>();
    private final AtomicLong lastTelemetryTime = new AtomicLong(0);
    private double avgLatencyMicros = 0;
    private int msgSentPerSec = 0;
    private int msgRecvPerSec = 0;
    private float metricTimer = 0;
    private int lastSent = 0;
    private int lastRecv = 0;
    private double physicsStepMs = 0;
    
    // Virtual Camera & AI
    private VirtualCamera robotCamera;
    private AIClient aiClient;
    private BitmapText aiText;
    private final AtomicReference<AIClient.AIResponse> lastAIResponse = new AtomicReference<>();
    private float aiProcessTimer = 0;
    private static final float AI_PROCESS_INTERVAL = 0.1f; // 10 Hz AI processing
    private static final String AI_SERVER_ENDPOINT = "tcp://127.0.0.1:5570";
    
    public static void main(String[] args) {
        RobotSimulator app = new RobotSimulator();
        
        AppSettings settings = new AppSettings(true);
        settings.setTitle("OneTouch Robot Simulator");
        settings.setWidth(1600);
        settings.setHeight(900);
        settings.setVSync(true);
        settings.setSamples(4);
        settings.setGammaCorrection(true);
        
        app.setSettings(settings);
        app.setShowSettings(false);
        app.start();
    }
    
    @Override
    public void simpleInitApp() {
        initMessaging();
        initPhysics();
        createScene();
        createRobot();
        setupCamera();
        setupInput();
        setupHUD();
        initVirtualCamera();
        initAIClient();
        log.info("Robot Simulator initialized!");
    }
    
    private void initMessaging() {
        otCtx = OneTouch.context(2);
        
        commandPublisher = otCtx.publisher("robot/commands")
            .bind("tcp://127.0.0.1:5560");
        
        commandSubscriber = otCtx.subscriber("robot/commands")
            .connect("tcp://127.0.0.1:5560")
            .onMessage(msg -> {
                try {
                    byte[] data = msg.payload();
                    DriveCommand cmd = serializer.deserialize(data, DriveCommand.class);
                    commandsReceived.incrementAndGet();
                    
                    long latencyNanos = System.nanoTime() - cmd.timestampNanos();
                    latencySamples.add(latencyNanos / 1000);
                    while (latencySamples.size() > 100) latencySamples.poll();
                    
                    enqueue(() -> robot.setCommand(cmd));
                } catch (Exception e) {
                    log.error("Failed to process command: {}", e.getMessage());
                }
            });
        
        telemetryPublisher = otCtx.publisher("robot/telemetry")
            .bind("tcp://127.0.0.1:5561");
        
        log.info("OneTouch messaging initialized");
    }
    
    private void initVirtualCamera() {
        // Create a virtual camera mounted on the robot (640x480 @ 15fps for AI)
        robotCamera = new VirtualCamera("robot_front", 640, 480, 15);
        robotCamera.attachToApp(this);
        robotCamera.startContinuousCapture();
        log.info("Virtual camera initialized: 640x480 @ 15fps");
    }
    
    private void initAIClient() {
        try {
            aiClient = new AIClient(otCtx, AI_SERVER_ENDPOINT);
            log.info("AI client connected to {}", AI_SERVER_ENDPOINT);
        } catch (Exception e) {
            log.warn("AI server not available at {} - AI features disabled", AI_SERVER_ENDPOINT);
            aiClient = null;
        }
    }
    
    private void initPhysics() {
        bulletAppState = new BulletAppState();
        bulletAppState.setDebugEnabled(false);
        stateManager.attach(bulletAppState);
        bulletAppState.getPhysicsSpace().setGravity(new Vector3f(0, -9.81f, 0));
        bulletAppState.getPhysicsSpace().setAccuracy(1f / 120f);
    }
    
    private void createScene() {
        // Ambient light - lower for more contrast
        AmbientLight ambient = new AmbientLight();
        // Ambient sets overall exposure floor. Too low => everything looks crushed/dark.
        ambient.setColor(new ColorRGBA(0.9f, 0.95f, 1.0f, 1f).mult(0.14f));
        rootNode.addLight(ambient);
        
        // Main sun light - from above-left
        DirectionalLight sun = new DirectionalLight();
        // Slightly lower angle ("grazing light") makes bumps much easier to read
        sun.setDirection(new Vector3f(-0.35f, -0.85f, -0.25f).normalizeLocal());
        // Main key light. Keep it strong enough to read terrain normals without blowing out.
        sun.setColor(new ColorRGBA(1.0f, 0.98f, 0.92f, 1f).mult(0.95f));
        rootNode.addLight(sun);
        
        // Secondary fill light - from opposite side for depth
        DirectionalLight fill = new DirectionalLight();
        fill.setDirection(new Vector3f(0.5f, -0.3f, 0.5f).normalizeLocal());
        fill.setColor(new ColorRGBA(0.7f, 0.8f, 1f, 1f).mult(0.10f));
        rootNode.addLight(fill);

        // Real-time shadows (huge improvement for terrain relief)
        DirectionalLightShadowRenderer dlsr = new DirectionalLightShadowRenderer(assetManager, 2048, 3);
        dlsr.setLight(sun);
        // Too high = everything looks dark. Keep shadows present but not crushing.
        dlsr.setShadowIntensity(0.50f);
        viewPort.addProcessor(dlsr);

        // Tone mapping + SSAO + FXAA:
        // Tone mapping prevents the "blown out" look by compressing highlights.
        FilterPostProcessor fpp = new FilterPostProcessor(assetManager);
        // jME 3.8 ToneMapFilter uses a white point (Reinhard-like) rather than exposure/gamma.
        // Larger white point -> brighter overall (less crushed mids).
        ToneMapFilter tone = new ToneMapFilter();
        tone.setWhitePoint(new Vector3f(2.6f, 2.6f, 2.6f));
        fpp.addFilter(tone);
        // Tone SSAO down slightly now that lighting is less blown out.
        fpp.addFilter(new SSAOFilter(5.0f, 2.0f, 0.12f, 0.22f));
        fpp.addFilter(new FXAAFilter());
        viewPort.addProcessor(fpp);
        
        // Create smooth terrain
        createSmoothTerrain();
        
        // Add obstacles
        createObstacles();
        
        // Sky gradient color
        // Darker sky so the scene doesn't feel washed out.
        viewPort.setBackgroundColor(new ColorRGBA(0.28f, 0.42f, 0.65f, 1f));
    }
    
    private void createSmoothTerrain() {
        heightData = generateHeightmap(TERRAIN_SIZE + 1, TERRAIN_SIZE + 1);
        
        int width = TERRAIN_SIZE + 1;
        int height = TERRAIN_SIZE + 1;
        int vertexCount = width * height;
        int triangleCount = TERRAIN_SIZE * TERRAIN_SIZE * 2;
        
        float[] positions = new float[vertexCount * 3];
        float[] normals = new float[vertexCount * 3];
        float[] texCoords = new float[vertexCount * 2];
        float[] colors = new float[vertexCount * 4];  // Vertex colors for height-based coloring
        int[] indices = new int[triangleCount * 3];
        
        float halfSize = TERRAIN_SIZE * TERRAIN_SCALE / 2f;
        
        // Generate vertices with height-based coloring
        for (int z = 0; z < height; z++) {
            for (int x = 0; x < width; x++) {
                int idx = z * width + x;
                float h = heightData[idx];
                
                positions[idx * 3] = x * TERRAIN_SCALE - halfSize;
                positions[idx * 3 + 1] = h;
                positions[idx * 3 + 2] = z * TERRAIN_SCALE - halfSize;
                
                // Tile textures so you can read small bumps at robot-scale
                texCoords[idx * 2] = ((float) x / TERRAIN_SIZE) * TERRAIN_TEX_REPEAT;
                texCoords[idx * 2 + 1] = ((float) z / TERRAIN_SIZE) * TERRAIN_TEX_REPEAT;
                
                // Height-based coloring (green grass -> brown -> gray rock)
                float t = h / MAX_HEIGHT;
                float r, g, b;
                if (t < 0.25f) {
                    // Low - lush green grass
                    r = 0.2f + t * 0.4f;
                    g = 0.5f + t * 0.3f;
                    b = 0.15f;
                } else if (t < 0.5f) {
                    // Mid-low - yellow-green
                    float mt = (t - 0.25f) / 0.25f;
                    r = 0.3f + mt * 0.25f;
                    g = 0.575f - mt * 0.1f;
                    b = 0.15f + mt * 0.05f;
                } else if (t < 0.75f) {
                    // Mid-high - brown dirt
                    float mt = (t - 0.5f) / 0.25f;
                    r = 0.55f + mt * 0.1f;
                    g = 0.475f - mt * 0.15f;
                    b = 0.2f + mt * 0.1f;
                } else {
                    // High - gray rock
                    float mt = (t - 0.75f) / 0.25f;
                    r = 0.65f + mt * 0.15f;
                    g = 0.325f + mt * 0.2f;
                    b = 0.3f + mt * 0.25f;
                }
                colors[idx * 4] = r;
                colors[idx * 4 + 1] = g;
                colors[idx * 4 + 2] = b;
                colors[idx * 4 + 3] = 1f;
            }
        }
        
        // Generate indices
        int idx = 0;
        for (int z = 0; z < TERRAIN_SIZE; z++) {
            for (int x = 0; x < TERRAIN_SIZE; x++) {
                int topLeft = z * width + x;
                int topRight = topLeft + 1;
                int bottomLeft = (z + 1) * width + x;
                int bottomRight = bottomLeft + 1;
                
                indices[idx++] = topLeft;
                indices[idx++] = bottomLeft;
                indices[idx++] = topRight;
                
                indices[idx++] = topRight;
                indices[idx++] = bottomLeft;
                indices[idx++] = bottomRight;
            }
        }
        
        // Calculate smooth normals
        Vector3f[] normalVecs = new Vector3f[vertexCount];
        for (int i = 0; i < vertexCount; i++) {
            normalVecs[i] = new Vector3f(0, 0, 0);
        }
        
        for (int i = 0; i < triangleCount; i++) {
            int i0 = indices[i * 3];
            int i1 = indices[i * 3 + 1];
            int i2 = indices[i * 3 + 2];
            
            Vector3f v0 = new Vector3f(positions[i0*3], positions[i0*3+1], positions[i0*3+2]);
            Vector3f v1 = new Vector3f(positions[i1*3], positions[i1*3+1], positions[i1*3+2]);
            Vector3f v2 = new Vector3f(positions[i2*3], positions[i2*3+1], positions[i2*3+2]);
            
            Vector3f edge1 = v1.subtract(v0);
            Vector3f edge2 = v2.subtract(v0);
            Vector3f faceNormal = edge1.cross(edge2);
            
            normalVecs[i0].addLocal(faceNormal);
            normalVecs[i1].addLocal(faceNormal);
            normalVecs[i2].addLocal(faceNormal);
        }
        
        for (int i = 0; i < vertexCount; i++) {
            normalVecs[i].normalizeLocal();
            normals[i * 3] = normalVecs[i].x;
            normals[i * 3 + 1] = normalVecs[i].y;
            normals[i * 3 + 2] = normalVecs[i].z;
        }
        
        // Create mesh
        Mesh terrainMesh = new Mesh();
        terrainMesh.setBuffer(VertexBuffer.Type.Position, 3, BufferUtils.createFloatBuffer(positions));
        terrainMesh.setBuffer(VertexBuffer.Type.Normal, 3, BufferUtils.createFloatBuffer(normals));
        terrainMesh.setBuffer(VertexBuffer.Type.TexCoord, 2, BufferUtils.createFloatBuffer(texCoords));
        terrainMesh.setBuffer(VertexBuffer.Type.Color, 4, BufferUtils.createFloatBuffer(colors));
        terrainMesh.setBuffer(VertexBuffer.Type.Index, 3, BufferUtils.createIntBuffer(indices));
        terrainMesh.updateBound();
        
        Geometry terrainGeom = new Geometry("Terrain", terrainMesh);
        
        // Material: splat-blended ground (grass/dirt/rock) with normal maps.
        // Also removes the "shiny" look by keeping specular near-zero.
        terrainGeom.setMaterial(createTerrainMaterial(width, height, normals));
        terrainGeom.setShadowMode(RenderQueue.ShadowMode.Receive);
        
        rootNode.attachChild(terrainGeom);
        
        // Optional grid overlay (disabled by default)
        if (SHOW_TERRAIN_GRID) {
            addTerrainGridLines(halfSize);
        }
        
        // Physics
        MeshCollisionShape terrainShape = new MeshCollisionShape(terrainMesh);
        RigidBodyControl terrainPhysics = new RigidBodyControl(terrainShape, 0);
        terrainGeom.addControl(terrainPhysics);
        // Bullet often combines frictions multiplicatively. Keep this moderate so the robot can
        // break static friction with realistic forces, while lateral grip is simulated in code.
        terrainPhysics.setFriction(0.8f);
        bulletAppState.getPhysicsSpace().add(terrainPhysics);
    }
    
    private void addTerrainGridLines(float halfSize) {
        Material lineMat = new Material(assetManager, "Common/MatDefs/Misc/Unshaded.j3md");
        lineMat.setColor("Color", new ColorRGBA(0.2f, 0.2f, 0.2f, 0.5f));
        
        // Add grid lines every 8 meters
        float gridSpacing = 8f;
        for (float i = -halfSize; i <= halfSize; i += gridSpacing) {
            // X-axis lines (running along Z)
            float h1 = getTerrainHeight(i, -halfSize + 1) + 0.05f;
            float h2 = getTerrainHeight(i, halfSize - 1) + 0.05f;
            float avgH = (h1 + h2) / 2f;
            
            Box lineX = new Box(0.03f, 0.02f, halfSize - 1);
            Geometry lineXGeom = new Geometry("GridX" + i, lineX);
            lineXGeom.setMaterial(lineMat);
            lineXGeom.setLocalTranslation(i, avgH + 0.02f, 0);
            rootNode.attachChild(lineXGeom);
            
            // Z-axis lines (running along X)
            h1 = getTerrainHeight(-halfSize + 1, i) + 0.05f;
            h2 = getTerrainHeight(halfSize - 1, i) + 0.05f;
            avgH = (h1 + h2) / 2f;
            
            Box lineZ = new Box(halfSize - 1, 0.02f, 0.03f);
            Geometry lineZGeom = new Geometry("GridZ" + i, lineZ);
            lineZGeom.setMaterial(lineMat);
            lineZGeom.setLocalTranslation(0, avgH + 0.02f, i);
            rootNode.attachChild(lineZGeom);
        }
    }

    private Material createTerrainMaterial(int width, int height, float[] normals) {
        // Try high-quality terrain splat blending using TerrainLighting.
        // If any assets are missing, fall back to vertex colors (still readable).
        try {
            Material mat = new Material(assetManager, "Common/MatDefs/Terrain/TerrainLighting.j3md");

            // Textures (from jme3-testdata).
            // Verified in jme3-testdata-3.8.1-stable.jar:
            // - Textures/Terrain/splat/grass.jpg
            // - Textures/Terrain/splat/dirt.jpg
            // - Textures/Terrain/splat/mountains1024.jpg (use as "rocky" layer)
            Texture grass = assetManager.loadTexture("Textures/Terrain/splat/grass.jpg");
            Texture dirt = assetManager.loadTexture("Textures/Terrain/splat/dirt.jpg");
            Texture rock = assetManager.loadTexture("Textures/Terrain/splat/mountains1024.jpg");
            grass.setWrap(Texture.WrapMode.Repeat);
            dirt.setWrap(Texture.WrapMode.Repeat);
            rock.setWrap(Texture.WrapMode.Repeat);

            mat.setTexture("DiffuseMap", grass);
            mat.setTexture("DiffuseMap_1", dirt);
            mat.setTexture("DiffuseMap_2", rock);
            // Higher scale => more repeats (more detail at robot scale).
            mat.setFloat("DiffuseMap_0_scale", 64f);
            mat.setFloat("DiffuseMap_1_scale", 64f);
            mat.setFloat("DiffuseMap_2_scale", 48f);

            // Normal maps are optional, but they help a ton with bump readability.
            try {
                // grass normal is a JPG in testdata for 3.8.1
                Texture grassN = assetManager.loadTexture("Textures/Terrain/splat/grass_normal.jpg");
                Texture dirtN = assetManager.loadTexture("Textures/Terrain/splat/dirt_normal.png");
                // No dedicated mountains normal in testdata; use road normal as a reasonable high-frequency normal.
                Texture rockN = assetManager.loadTexture("Textures/Terrain/splat/road_normal.png");
                grassN.setWrap(Texture.WrapMode.Repeat);
                dirtN.setWrap(Texture.WrapMode.Repeat);
                rockN.setWrap(Texture.WrapMode.Repeat);
                mat.setTexture("NormalMap", grassN);
                mat.setTexture("NormalMap_1", dirtN);
                mat.setTexture("NormalMap_2", rockN);
                mat.setFloat("NormalScale", 3.0f);
            } catch (Exception ignored) {
                // ok
            }

            // Use known-good alpha map from testdata to avoid "black terrain" if procedural alpha is wrong.
            // (We can reintroduce a procedural alpha map after everything is stable.)
            Texture alphaMap = assetManager.loadTexture("Textures/Terrain/splat/alphamap.png");
            mat.setTexture("AlphaMap", alphaMap);

            // Reduce any specular “plastic shine” on the ground.
            try {
                mat.setColor("Specular", ColorRGBA.Black);
                mat.setFloat("Shininess", 1f);
            } catch (Exception ignored) {
                // ok if the param doesn't exist for this material
            }

            // TerrainLighting uses a separate UV scale concept; we already tiled the mesh UVs,
            // so keep these at 1 to avoid double-tiling.
            log.info("Terrain material: using TerrainLighting splat textures");
            return mat;
        } catch (Exception e) {
            // Fallback: vertex colors + non-shiny lighting
            log.warn("Terrain material: falling back to vertex colors ({})", e.toString());
            Material mat = new Material(assetManager, "Common/MatDefs/Light/Lighting.j3md");
            mat.setBoolean("UseMaterialColors", true);
            mat.setBoolean("UseVertexColor", true);
            mat.setColor("Diffuse", ColorRGBA.White);
            mat.setColor("Ambient", new ColorRGBA(0.35f, 0.35f, 0.35f, 1f));
            mat.setColor("Specular", ColorRGBA.Black); // kill shininess
            mat.setFloat("Shininess", 1f);
            return mat;
        }
    }
    
    private float[] generateHeightmap(int width, int height) {
        float[] heights = new float[width * height];
        
        // Scale factor - terrain is ~96m, robot is ~0.6m
        // We want bumps every 1-3 meters to feel them while driving
        float terrainWidth = TERRAIN_SIZE * TERRAIN_SCALE;  // ~96m
        
        for (int z = 0; z < height; z++) {
            for (int x = 0; x < width; x++) {
                float nx = (float) x / width;
                float nz = (float) z / height;
                
                // Base terrain - gentle rolling hills (every ~30m)
                float h = 0;
                h += noise(nx * 3, nz * 3) * 0.5f;
                
                // Medium hills (every ~15m)
                h += noise(nx * 6, nz * 6) * 0.3f;
                
                // Bumps the robot will feel (every ~3-5m) 
                h += noise(nx * 20, nz * 20) * 0.15f;
                h += noise(nx * 30, nz * 30) * 0.12f;
                
                // Small rough bumps (every ~1-2m) - robot bounces over these
                h += noise(nx * 50, nz * 50) * 0.08f;
                h += noise(nx * 80, nz * 80) * 0.05f;
                
                // Fine gravel texture (every ~0.5m)
                h += noise(nx * 120, nz * 120) * 0.03f;
                
                // Normalize
                h = (h + 1.23f) / 2.46f;
                h = Math.max(0, Math.min(1, h));
                
                heights[z * width + x] = h * MAX_HEIGHT;
            }
        }
        
        return heights;
    }
    
    private float smoothstep(float edge0, float edge1, float x) {
        float t = Math.max(0, Math.min(1, (x - edge0) / (edge1 - edge0)));
        return t * t * (3 - 2 * t);
    }
    
    private float noise(float x, float z) {
        int ix = (int) Math.floor(x);
        int iz = (int) Math.floor(z);
        float fx = x - ix;
        float fz = z - iz;
        
        fx = fx * fx * (3 - 2 * fx);
        fz = fz * fz * (3 - 2 * fz);
        
        float v00 = hash(ix, iz);
        float v10 = hash(ix + 1, iz);
        float v01 = hash(ix, iz + 1);
        float v11 = hash(ix + 1, iz + 1);
        
        float v0 = v00 + fx * (v10 - v00);
        float v1 = v01 + fx * (v11 - v01);
        return v0 + fz * (v1 - v0);
    }
    
    private float hash(int x, int z) {
        int n = x + z * 57;
        n = (n << 13) ^ n;
        return (1.0f - ((n * (n * n * 15731 + 789221) + 1376312589) & 0x7fffffff) / 1073741824.0f);
    }
    
    private float distance(float x, float z) {
        return (float) Math.sqrt(x * x + z * z);
    }
    
    private float getTerrainHeight(float worldX, float worldZ) {
        float halfSize = TERRAIN_SIZE * TERRAIN_SCALE / 2f;
        int width = TERRAIN_SIZE + 1;
        
        float hx = (worldX + halfSize) / TERRAIN_SCALE;
        float hz = (worldZ + halfSize) / TERRAIN_SCALE;
        
        hx = Math.max(0, Math.min(TERRAIN_SIZE - 1, hx));
        hz = Math.max(0, Math.min(TERRAIN_SIZE - 1, hz));
        
        int ix = (int) hx;
        int iz = (int) hz;
        float fx = hx - ix;
        float fz = hz - iz;
        
        // Clamp indices
        int ix1 = Math.min(ix + 1, TERRAIN_SIZE);
        int iz1 = Math.min(iz + 1, TERRAIN_SIZE);
        
        float h00 = heightData[iz * width + ix];
        float h10 = heightData[iz * width + ix1];
        float h01 = heightData[iz1 * width + ix];
        float h11 = heightData[iz1 * width + ix1];
        
        float h0 = h00 + fx * (h10 - h00);
        float h1 = h01 + fx * (h11 - h01);
        return h0 + fz * (h1 - h0);
    }
    
    private void createObstacles() {
        Random rand = new Random(123);
        Material rockMat = new Material(assetManager, "Common/MatDefs/Light/Lighting.j3md");
        rockMat.setBoolean("UseMaterialColors", true);
        rockMat.setColor("Diffuse", new ColorRGBA(0.5f, 0.45f, 0.4f, 1f));
        rockMat.setColor("Ambient", new ColorRGBA(0.2f, 0.18f, 0.16f, 1f));
        
        float halfSize = TERRAIN_SIZE * TERRAIN_SCALE / 2f;
        
        for (int i = 0; i < 12; i++) {
            float x, z;
            do {
                x = (rand.nextFloat() - 0.5f) * halfSize * 1.6f;
                z = (rand.nextFloat() - 0.5f) * halfSize * 1.6f;
            } while (Math.abs(x) < 8 && Math.abs(z) < 8);
            
            float y = getTerrainHeight(x, z) + 0.3f;
            float size = 0.4f + rand.nextFloat() * 0.6f;
            
            Box rock = new Box(size, size * 0.6f, size);
            Geometry rockGeom = new Geometry("Rock" + i, rock);
            rockGeom.setMaterial(rockMat);
            rockGeom.setLocalTranslation(x, y, z);
            rockGeom.rotate(rand.nextFloat() * 0.2f, rand.nextFloat() * FastMath.TWO_PI, rand.nextFloat() * 0.2f);
            rockGeom.setShadowMode(RenderQueue.ShadowMode.CastAndReceive);
            rootNode.attachChild(rockGeom);
            
            RigidBodyControl rockPhysics = new RigidBodyControl(
                new BoxCollisionShape(new Vector3f(size, size * 0.6f, size)), 0);
            rockGeom.addControl(rockPhysics);
            bulletAppState.getPhysicsSpace().add(rockPhysics);
        }
    }
    
    private void createRobot() {
        Node robotNode = new Node("Robot");
        
        // Chassis (slightly longer/wider for a more robot-like silhouette)
        Box bodyBox = new Box(0.34f, 0.14f, 0.44f);
        Geometry bodyGeom = new Geometry("RobotChassis", bodyBox);
        Material bodyMat = new Material(assetManager, "Common/MatDefs/Light/Lighting.j3md");
        bodyMat.setBoolean("UseMaterialColors", true);
        bodyMat.setColor("Diffuse", new ColorRGBA(0.2f, 0.4f, 0.8f, 1f));
        bodyMat.setColor("Ambient", new ColorRGBA(0.1f, 0.2f, 0.4f, 1f));
        bodyGeom.setMaterial(bodyMat);
        robotNode.attachChild(bodyGeom);

        // Top deck / electronics bay
        Box topBox = new Box(0.22f, 0.06f, 0.22f);
        Geometry topGeom = new Geometry("RobotTop", topBox);
        Material topMat = new Material(assetManager, "Common/MatDefs/Light/Lighting.j3md");
        topMat.setBoolean("UseMaterialColors", true);
        topMat.setColor("Diffuse", new ColorRGBA(0.12f, 0.14f, 0.18f, 1f));
        topMat.setColor("Ambient", new ColorRGBA(0.06f, 0.07f, 0.09f, 1f));
        topGeom.setMaterial(topMat);
        topGeom.setLocalTranslation(0, 0.12f, -0.05f);
        robotNode.attachChild(topGeom);
        
        Box frontBox = new Box(0.1f, 0.08f, 0.05f);
        Geometry frontGeom = new Geometry("RobotFront", frontBox);
        Material frontMat = new Material(assetManager, "Common/MatDefs/Light/Lighting.j3md");
        frontMat.setBoolean("UseMaterialColors", true);
        frontMat.setColor("Diffuse", ColorRGBA.Yellow);
        frontMat.setColor("Ambient", new ColorRGBA(0.5f, 0.5f, 0f, 1f));
        frontGeom.setMaterial(frontMat);
        frontGeom.setLocalTranslation(0, 0.05f, 0.35f);
        robotNode.attachChild(frontGeom);
        
        Material wheelMat = new Material(assetManager, "Common/MatDefs/Light/Lighting.j3md");
        wheelMat.setBoolean("UseMaterialColors", true);
        wheelMat.setColor("Diffuse", ColorRGBA.DarkGray);
        wheelMat.setColor("Ambient", new ColorRGBA(0.1f, 0.1f, 0.1f, 1f));
        
        // Wheels (visual) - cylinders so they look like real wheels (circles)
        float wheelRadius = 0.11f;
        float wheelWidth = 0.06f;
        Cylinder wheelMesh = new Cylinder(20, 20, wheelRadius, wheelWidth, true);

        float wheelY = -(0.14f + wheelRadius * 0.75f); // slightly below chassis center
        float xOffset = 0.34f + wheelWidth * 0.35f;
        float zOffset = 0.30f;

        float[][] wheelPos = {
            {-xOffset, wheelY,  zOffset},
            { xOffset, wheelY,  zOffset},
            {-xOffset, wheelY, -zOffset},
            { xOffset, wheelY, -zOffset}
        };

        for (int i = 0; i < wheelPos.length; i++) {
            Geometry wheelGeom = new Geometry("Wheel" + i, wheelMesh);
            wheelGeom.setMaterial(wheelMat);
            // Cylinder axis is Y; rotate so wheel spins around X (rolls along Z)
            wheelGeom.rotate(0, 0, FastMath.HALF_PI);
            wheelGeom.setLocalTranslation(wheelPos[i][0], wheelPos[i][1], wheelPos[i][2]);
            robotNode.attachChild(wheelGeom);
        }
        
        rootNode.attachChild(robotNode);
        robotNode.setShadowMode(RenderQueue.ShadowMode.CastAndReceive);
        
        // Mass of 10kg for realistic force response (F=ma)
        RigidBodyControl robotPhysics = new RigidBodyControl(
            new BoxCollisionShape(new Vector3f(0.34f, 0.14f, 0.44f)), 10f);
        robotNode.addControl(robotPhysics);
        bulletAppState.getPhysicsSpace().add(robotPhysics);
        
        float startHeight = getTerrainHeight(0, 0) + 0.3f;
        robotPhysics.setPhysicsLocation(new Vector3f(0, startHeight, 0));
        // Too-high friction + too-low drive force can prevent motion entirely (static friction threshold).
        // We'll use moderate friction and simulate grip in code (lateral friction in SimulatedRobot).
        robotPhysics.setFriction(0.8f);
        robotPhysics.setLinearDamping(0.1f);  // Small air resistance
        robotPhysics.setAngularDamping(0.3f); // Rotational resistance
        robotPhysics.setRestitution(0.1f);    // Low bounce

        // Prevent Bullet from putting the chassis to sleep (otherwise small inputs can feel like "stutter").
        robotPhysics.setSleepingThresholds(0f, 0f);
        
        robot = new SimulatedRobot(robotNode, robotPhysics);
    }
    
    private void setupCamera() {
        flyCam.setEnabled(false);
        cam.setLocation(new Vector3f(0, 12, -18));
        cam.lookAt(new Vector3f(0, 0, 0), Vector3f.UNIT_Y);
    }
    
    private void setupInput() {
        inputManager.addMapping("Forward", new KeyTrigger(KeyInput.KEY_W));
        inputManager.addMapping("Backward", new KeyTrigger(KeyInput.KEY_S));
        inputManager.addMapping("Left", new KeyTrigger(KeyInput.KEY_A));
        inputManager.addMapping("Right", new KeyTrigger(KeyInput.KEY_D));
        inputManager.addMapping("Reset", new KeyTrigger(KeyInput.KEY_R));
        inputManager.addMapping("CamFollow", new KeyTrigger(KeyInput.KEY_F));
        inputManager.addListener(this, "Forward", "Backward", "Left", "Right", "Reset", "CamFollow");
    }
    
    private void setupHUD() {
        BitmapFont font = assetManager.loadFont("Interface/Fonts/Console.fnt");
        
        hudText = new BitmapText(font, false);
        hudText.setSize(font.getCharSet().getRenderedSize());
        hudText.setColor(ColorRGBA.White);
        hudText.setLocalTranslation(10, settings.getHeight() - 10, 0);
        guiNode.attachChild(hudText);
        
        latencyText = new BitmapText(font, false);
        latencyText.setSize(font.getCharSet().getRenderedSize() * 1.2f);
        latencyText.setLocalTranslation(settings.getWidth() - 250, settings.getHeight() - 10, 0);
        guiNode.attachChild(latencyText);
        
        aiText = new BitmapText(font, false);
        aiText.setSize(font.getCharSet().getRenderedSize());
        aiText.setColor(ColorRGBA.Cyan);
        aiText.setLocalTranslation(10, settings.getHeight() - 280, 0);
        guiNode.attachChild(aiText);
        
        BitmapText helpText = new BitmapText(font, false);
        helpText.setSize(font.getCharSet().getRenderedSize() * 0.9f);
        helpText.setColor(ColorRGBA.LightGray);
        helpText.setText("Controls: WASD=Drive | R=Reset | F=Follow Cam");
        helpText.setLocalTranslation(10, 30, 0);
        guiNode.attachChild(helpText);
    }
    
    private boolean followCam = false;
    
    @Override
    public void onAction(String name, boolean isPressed, float tpf) {
        switch (name) {
            case "Forward" -> forward = isPressed;
            case "Backward" -> backward = isPressed;
            case "Left" -> left = isPressed;
            case "Right" -> right = isPressed;
            case "Reset" -> { if (isPressed) resetRobot(); }
            case "CamFollow" -> { if (isPressed) followCam = !followCam; }
        }
    }
    
    private void resetRobot() {
        float startHeight = getTerrainHeight(0, 0) + 0.5f;
        robot.getPhysicsControl().setPhysicsLocation(new Vector3f(0, startHeight, 0));
        robot.getPhysicsControl().setPhysicsRotation(new Quaternion());
        robot.getPhysicsControl().setLinearVelocity(Vector3f.ZERO);
        robot.getPhysicsControl().setAngularVelocity(Vector3f.ZERO);
        robot.setCommand(DriveCommand.stop());
    }
    
    private float commandTimer = 0;
    private static final float COMMAND_RATE = 1f / 60f;
    
    @Override
    public void simpleUpdate(float tpf) {
        long physicsStart = System.nanoTime();
        robot.update(tpf);
        physicsStepMs = (System.nanoTime() - physicsStart) / 1_000_000.0;
        
        commandTimer += tpf;
        if (commandTimer >= COMMAND_RATE) {
            commandTimer = 0;
            sendDriveCommand();
        }
        
        metricTimer += tpf;
        if (metricTimer >= 1.0f) {
            metricTimer = 0;
            msgSentPerSec = commandsSent.get() - lastSent;
            msgRecvPerSec = commandsReceived.get() - lastRecv;
            lastSent = commandsSent.get();
            lastRecv = commandsReceived.get();
            
            if (!latencySamples.isEmpty()) {
                avgLatencyMicros = latencySamples.stream()
                    .mapToLong(Long::longValue).average().orElse(0);
            }
        }
        
        if (followCam) {
            Vector3f robotPos = robot.getPhysicsControl().getPhysicsLocation();
            Quaternion robotRot = robot.getPhysicsControl().getPhysicsRotation();
            Vector3f back = robotRot.mult(new Vector3f(0, 4, -8));
            cam.setLocation(robotPos.add(back));
            cam.lookAt(robotPos, Vector3f.UNIT_Y);
        }
        
        // Update virtual camera position (mounted on robot front)
        updateVirtualCamera();
        
        // Process AI at lower rate
        aiProcessTimer += tpf;
        if (aiProcessTimer >= AI_PROCESS_INTERVAL) {
            aiProcessTimer = 0;
            processAI();
        }
        
        updateHUD(tpf);
        publishTelemetry();
    }
    
    private void updateVirtualCamera() {
        if (robotCamera == null) return;
        
        Vector3f robotPos = robot.getPhysicsControl().getPhysicsLocation();
        Quaternion robotRot = robot.getPhysicsControl().getPhysicsRotation();
        
        // Camera mounted at front of robot, looking forward
        Vector3f cameraOffset = robotRot.mult(new Vector3f(0, 0.3f, 0.5f));
        Vector3f cameraPos = robotPos.add(cameraOffset);
        
        // Look slightly downward (typical robot camera angle)
        Vector3f lookTarget = cameraPos.add(robotRot.mult(new Vector3f(0, -0.1f, 2f)));
        
        robotCamera.setTransform(cameraPos, robotRot);
        robotCamera.lookAt(lookTarget, Vector3f.UNIT_Y);
    }
    
    private void processAI() {
        if (aiClient == null || robotCamera == null) return;
        
        VirtualCamera.CapturedFrame frame = robotCamera.pollFrame();
        if (frame == null) return;
        
        // Process asynchronously to avoid blocking render
        aiClient.processFrameAsync(frame).thenAccept(response -> {
            response.ifPresent(lastAIResponse::set);
        });
    }
    
    private void sendDriveCommand() {
        float leftPower = 0, rightPower = 0;
        
        if (forward) { leftPower += 1; rightPower += 1; }
        if (backward) { leftPower -= 1; rightPower -= 1; }
        if (left) { leftPower -= 0.5f; rightPower += 0.5f; }
        if (right) { leftPower += 0.5f; rightPower -= 0.5f; }
        
        leftPower = Math.max(-1, Math.min(1, leftPower));
        rightPower = Math.max(-1, Math.min(1, rightPower));
        
        DriveCommand cmd = DriveCommand.tank(leftPower, rightPower);
        commandPublisher.send(serializer.serialize(cmd));
        commandsSent.incrementAndGet();
    }
    
    private void publishTelemetry() {
        long now = System.nanoTime();
        if (now - lastTelemetryTime.get() > 50_000_000) {
            lastTelemetryTime.set(now);
            RobotState state = robot.getState(physicsStepMs, 1.0 / timer.getTimePerFrame(),
                msgSentPerSec, msgRecvPerSec, avgLatencyMicros);
            telemetryPublisher.send(serializer.serialize(state));
        }
    }
    
    private void updateHUD(float tpf) {
        RobotState state = robot.getState(physicsStepMs, 1.0 / tpf, 
            msgSentPerSec, msgRecvPerSec, avgLatencyMicros);
        
        hudText.setText(String.format("""
            === ROBOT TELEMETRY ===
            Position: (%.2f, %.2f, %.2f)
            Heading:  %.1f°
            Velocity: %.2f m/s
            
            === MOTORS ===
            Left:  %+.0f RPM (%.0f%% power)
            Right: %+.0f RPM (%.0f%% power)
            
            === PERFORMANCE ===
            Render:  %.1f FPS
            Physics: %.2f ms/step
            """,
            state.x(), state.y(), state.z(), state.yaw(),
            Math.sqrt(state.velocityX() * state.velocityX() + state.velocityZ() * state.velocityZ()),
            state.leftMotorRpm(), state.leftMotorPower() * 100,
            state.rightMotorRpm(), state.rightMotorPower() * 100,
            state.renderFps(), state.physicsStepMs()));
        
        latencyText.setText(String.format("""
            === MESSAGING ===
            Sent:     %d msg/s
            Received: %d msg/s
            Latency:  %.0f µs
            """, msgSentPerSec, msgRecvPerSec, avgLatencyMicros));
        
        latencyText.setColor(avgLatencyMicros < 100 ? ColorRGBA.Green : 
                            avgLatencyMicros < 500 ? ColorRGBA.Yellow : ColorRGBA.Red);
        
        // AI detection display
        AIClient.AIResponse aiResponse = lastAIResponse.get();
        if (aiClient != null) {
            StringBuilder sb = new StringBuilder();
            sb.append("=== AI VISION ===\n");
            
            if (!aiClient.isServerAvailable()) {
                // Server unavailable - show backoff status
                long retryIn = aiClient.getTimeUntilRetryMs();
                sb.append(String.format("Status: DISCONNECTED\n"));
                sb.append(String.format("Failures: %d\n", aiClient.getConsecutiveFailures()));
                if (retryIn > 0) {
                    sb.append(String.format("Retry in: %.1fs\n", retryIn / 1000.0));
                } else {
                    sb.append("Retrying...\n");
                }
                sb.append("\n(Start ai_server.py)");
                aiText.setColor(ColorRGBA.Red);
            } else if (aiResponse != null) {
                // Server connected and responding
                sb.append(String.format("Status: CONNECTED\n"));
                sb.append(String.format("Model: %s\n", aiResponse.modelName()));
                sb.append(String.format("Inference: %.1f ms\n", aiResponse.inferenceTimeMs()));
                sb.append(String.format("Latency: %.1f ms\n", aiClient.getAverageLatencyMs()));
                sb.append(String.format("Detections: %d\n", aiResponse.detections().size()));
                
                for (AIClient.Detection det : aiResponse.detections()) {
                    sb.append(String.format("  • %s (%.0f%%)\n", det.label(), det.confidence() * 100));
                }
                aiText.setColor(ColorRGBA.Green);
            } else {
                sb.append("Waiting for frames...");
                aiText.setColor(ColorRGBA.Yellow);
            }
            aiText.setText(sb.toString());
        } else {
            aiText.setText("=== AI VISION ===\nClient not initialized");
            aiText.setColor(ColorRGBA.Gray);
        }
    }
    
    @Override
    public void destroy() {
        if (robotCamera != null) robotCamera.detach();
        if (aiClient != null) aiClient.close();
        if (commandPublisher != null) commandPublisher.close();
        if (commandSubscriber != null) commandSubscriber.close();
        if (telemetryPublisher != null) telemetryPublisher.close();
        if (otCtx != null) otCtx.close();
        super.destroy();
    }
}
