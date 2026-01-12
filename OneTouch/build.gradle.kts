plugins {
    java
    `java-library`
    id("com.google.protobuf") version "0.9.4"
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
    
    // SLF4J for logging
    implementation("org.slf4j:slf4j-api:2.0.9")
    implementation("ch.qos.logback:logback-classic:1.4.14")
    
    // Testing
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.1")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

protobuf {
    protoc {
        artifact = "com.google.protobuf:protoc:3.25.1"
    }
}

tasks.test {
    useJUnitPlatform()
}

tasks.withType<JavaCompile> {
    options.compilerArgs.addAll(listOf(
        "--enable-preview"
    ))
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

