plugins {
    java
    `java-library`
    id("com.google.protobuf") version "0.9.4"
    id("io.github.goooler.shadow") version "8.1.8"  // Fork that supports Java 21
}

group = "com.onetouch"
version = "1.0.0"

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

repositories {
    mavenCentral()
}

dependencies {
    // ZeroMQ - Pure Java implementation (brokerless messaging)
    implementation("org.zeromq:jeromq:0.6.0")
    
    // Protocol Buffers - High-performance binary serialization
    implementation("com.google.protobuf:protobuf-java:3.25.1")
    implementation("com.google.protobuf:protobuf-java-util:3.25.1")
    
    // FlatBuffers - Zero-copy serialization for high-bandwidth data
    implementation("com.google.flatbuffers:flatbuffers-java:23.5.26")
    
    // SLF4J for logging
    implementation("org.slf4j:slf4j-api:2.0.9")
    implementation("ch.qos.logback:logback-classic:1.4.14")
    
    // JMonkeyEngine 3.7.0 - Modern 3D game engine with jBullet physics
    val jmeVersion = "3.8.1-stable"
    implementation("org.jmonkeyengine:jme3-core:$jmeVersion")
    runtimeOnly("org.jmonkeyengine:jme3-desktop:$jmeVersion")
    implementation("org.jmonkeyengine:jme3-lwjgl3:$jmeVersion")
    implementation("org.jmonkeyengine:jme3-jbullet:$jmeVersion")  // Java Bullet physics
    implementation("org.jmonkeyengine:jme3-effects:$jmeVersion")  // SSAO/filters
    implementation("org.jmonkeyengine:jme3-terrain:$jmeVersion")  // Terrain materials/shaders
    runtimeOnly("org.jmonkeyengine:jme3-testdata:$jmeVersion")    // handy textures/materials for demos
    
    // GSON for JSON serialization
    implementation("com.google.code.gson:gson:2.10.1")
    
    // Serial port communication (for GPS, Arduino, etc.)
    implementation("com.fazecast:jSerialComm:2.10.4")
    
    // Testing
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.1")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

protobuf {
    protoc {
        artifact = "com.google.protobuf:protoc:3.25.1"
    }
    
    // Configure generated source directory
    generateProtoTasks {
        all().forEach { task ->
            task.builtins {
                named("java") {
                    option("lite")  // Remove for full runtime
                }
            }
        }
    }
}

// Add generated sources to source sets
sourceSets {
    main {
        java {
            srcDir("build/generated/source/proto/main/java")
        }
    }
}

tasks.test {
    useJUnitPlatform()
}

tasks.withType<JavaCompile> {
    options.compilerArgs.addAll(listOf(
        "--enable-preview"
    ))
    // Ensure protobuf generates before compile
    dependsOn("generateProto")
}

tasks.withType<JavaExec> {
    jvmArgs = listOf(
        "--enable-preview",
        "-XX:+UseZGC",           // Z Garbage Collector for sub-ms pauses
        "-XX:+ZGenerational",    // Generational ZGC for better throughput
        "-Xms256m",
        "-Xmx2g"
    )
}

// Run task for examples
tasks.register<JavaExec>("run") {
    group = "application"
    description = "Run an example (use -PmainClass=...)"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set(project.findProperty("mainClass")?.toString() 
        ?: "com.onetouch.examples.HybridSystemExample")
    jvmArgs = listOf(
        "--enable-preview",
        "-XX:+UseZGC",
        "-XX:+ZGenerational"
    )
}

// Task to download dependencies for offline build
tasks.register("downloadDependencies") {
    doLast {
        configurations.compileClasspath.get().files
        configurations.runtimeClasspath.get().files
        configurations.testCompileClasspath.get().files
        configurations.testRuntimeClasspath.get().files
    }
}

// ==================== DEPLOYMENT ====================

// Core dependencies (no JME - for headless Jetson)
val coreOnly by configurations.creating {
    extendsFrom(configurations.implementation.get())
}

// Shadow JAR for Jetson Robot (headless, no JME graphics)
tasks.register<com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar>("robotJar") {
    group = "deployment"
    description = "Build fat JAR for Jetson robot"
    archiveBaseName.set("onetouch-robot")
    archiveClassifier.set("")
    
    manifest {
        attributes["Main-Class"] = "com.onetouch.robot.JetsonService"
        attributes["Implementation-Version"] = project.version
    }
    
    from(sourceSets.main.get().output)
    configurations = listOf(project.configurations.runtimeClasspath.get())
    
    // Exclude JME/LWJGL classes (not needed on headless Jetson)
    exclude("org/lwjgl/**")
    exclude("com/jme3/**")
    exclude("jme3tools/**")
    exclude("checkers/**")           // JME annotation checker
    
    // Exclude JME test data resources (textures, models, sounds - ~150MB!)
    exclude("Textures/**")
    exclude("Models/**")
    exclude("Sound/**")
    exclude("Sounds/**")
    exclude("Scenes/**")
    exclude("Common/**")
    exclude("Materials/**")
    exclude("Effects/**")
    exclude("Interface/**")
    exclude("MatDefs/**")
    exclude("Shaders/**")
    exclude("ShaderLib/**")
    exclude("OBJLoaderTest/**")
    exclude("TerrainGrid/**")
    
    // Exclude native libs for non-target platforms
    exclude("native/**")
    exclude("**/*.dll")              // Windows native libs
    exclude("**/*.dylib")            // macOS native libs
    exclude("FreeBSD/**")            // FreeBSD
    exclude("OpenBSD/**")            // OpenBSD
    exclude("OSX/**")                // macOS
    exclude("Solaris/**")            // Solaris
    exclude("Android/**")            // Android
    exclude("**/darwin/**")          // macOS (alternative path)
    exclude("**/freebsd/**")         // FreeBSD (alternative path)
    exclude("**/openbsd/**")         // OpenBSD (alternative path)
    exclude("**/windows/**")         // Windows (alternative path)
    exclude("**/macos*/**")          // macOS (alternative path)
    exclude("**/x86/**")             // 32-bit x86
    // Keep: linux/aarch64 (Jetson), linux/arm* (Pi), linux/x86_64 (dev PC)
    
    mergeServiceFiles()
    
    // Minimize JAR size - removes unused classes
    minimize {
        exclude(dependency("org.zeromq:.*"))
        exclude(dependency("com.google.protobuf:.*"))
        exclude(dependency("ch.qos.logback:.*"))
        exclude(dependency("org.slf4j:.*"))
        exclude(dependency("com.fazecast:.*"))  // jSerialComm - uses reflection
    }
}

// Shadow JAR for Laptop Controller (with JME for visualization if needed)
tasks.register<com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar>("controllerJar") {
    group = "deployment"
    description = "Build fat JAR for laptop controller"
    archiveBaseName.set("onetouch-controller")
    archiveClassifier.set("")
    
    manifest {
        attributes["Main-Class"] = "com.onetouch.robot.examples.LaptopController"
        attributes["Implementation-Version"] = project.version
    }
    
    from(sourceSets.main.get().output)
    configurations = listOf(project.configurations.runtimeClasspath.get())
    mergeServiceFiles()
}

// Build all deployment JARs
tasks.register("deployJars") {
    group = "deployment"
    description = "Build all deployment JARs"
    dependsOn("robotJar", "controllerJar")
}
