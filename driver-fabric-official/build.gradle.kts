plugins {
    id("net.fabricmc.fabric-loom")
}

fun officialLaneProperty(
    name: String,
    defaultValue: String,
): String = providers.gradleProperty(name).orElse(defaultValue).get()

fun officialLaneIntProperty(
    name: String,
    defaultValue: Int,
): Int = officialLaneProperty(name, defaultValue.toString()).toInt()

// The official lane is the latest/current Fabric lane: its defaults track the newest
// supported Minecraft release so a plain `:driver-fabric-official:runClient` is a real
// latest-release client. Every value stays overridable per lane build (see
// `docs/agent-module-contracts.md#driver-fabric-official`).
val officialCompiledMinecraftVersion =
    officialLaneProperty("craftless.official.minecraftVersion", "26.4")
val officialCompiledLoaderVersion =
    officialLaneProperty("craftless.official.loaderVersion", "0.20.1")
val officialCompiledApiVersion =
    officialLaneProperty("craftless.official.fabricApiVersion", "0.169.3+26.4")
val officialCompiledJavaMajorVersion =
    officialLaneIntProperty("craftless.official.javaMajorVersion", 25)
val officialCompiledLaneId =
    officialLaneProperty("craftless.official.laneId", "fabric-official-current-lane")
val officialCompiledProviderId =
    officialLaneProperty("craftless.official.providerId", "fabric-26-4-official-lane")
val officialCompiledArtifactKey =
    officialLaneProperty("craftless.official.artifactKey", "fabric-official-current-jar")
val officialCompiledMappingsFingerprint =
    officialLaneProperty("craftless.official.mappingsFingerprint", "craftless-fabric-official-26-4")
val officialCompiledDistributionPath =
    officialLaneProperty(
        "craftless.official.distributionPath",
        "mods/fabric-26.4/craftless-driver-fabric-official.jar",
    )

// Consumed by the CLI distribution staging so lane identity stays owned here.
extensions.extraProperties["officialCompiledArtifactKey"] = officialCompiledArtifactKey
extensions.extraProperties["officialCompiledMinecraftVersion"] = officialCompiledMinecraftVersion

fun jsonString(value: String): String =
    buildString {
        append('"')
        value.forEach { char ->
            when (char) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(char)
            }
        }
        append('"')
    }

fun jsonStringArray(values: List<String>): String = values.joinToString(prefix = "[", postfix = "]") { jsonString(it) }

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(officialCompiledJavaMajorVersion))
    }
}

dependencies {
    "minecraft"("com.mojang:minecraft:$officialCompiledMinecraftVersion")
    implementation("net.fabricmc:fabric-loader:$officialCompiledLoaderVersion")
    implementation("net.fabricmc.fabric-api:fabric-api:$officialCompiledApiVersion")
    implementation(project(":driver-api"))
    implementation(project(":driver-runtime"))
    implementation(project(":driver-fabric-attach"))
    implementation(project(":driver-fabric-discovery"))
    include(project(":protocol"))
    include(project(":driver-api"))
    include(project(":driver-runtime"))
    include(project(":driver-fabric-attach"))
    include(project(":driver-fabric-discovery"))
    include("io.ktor:ktor-client-core-jvm:3.5.0")
    include("io.ktor:ktor-client-cio-jvm:3.5.0")
    include("io.ktor:ktor-server-core-jvm:3.5.0")
    include("io.ktor:ktor-server-cio-jvm:3.5.0")
    include("org.jetbrains.kotlin:kotlin-stdlib:2.4.0")
    include("org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.11.0")
    include("org.jetbrains.kotlinx:kotlinx-serialization-core-jvm:1.11.0")
    include("org.jetbrains.kotlinx:kotlinx-serialization-json-jvm:1.11.0")
    include("org.jetbrains.kotlinx:kotlinx-io-core-jvm:0.9.0")
    include("org.jetbrains.kotlinx:kotlinx-io-bytestring-jvm:0.9.0")
    include("io.ktor:ktor-http-jvm:3.5.0")
    include("io.ktor:ktor-http-cio-jvm:3.5.0")
    include("io.ktor:ktor-utils-jvm:3.5.0")
    include("io.ktor:ktor-io-jvm:3.5.0")
    include("io.ktor:ktor-events-jvm:3.5.0")
    include("io.ktor:ktor-websocket-serialization-jvm:3.5.0")
    include("io.ktor:ktor-serialization-jvm:3.5.0")
    include("io.ktor:ktor-websockets-jvm:3.5.0")
    include("io.ktor:ktor-sse-jvm:3.5.0")
    include("io.ktor:ktor-network-jvm:3.5.0")
    include("io.ktor:ktor-network-tls-jvm:3.5.0")
    testImplementation(project(":daemon"))
    testImplementation(project(":testkit"))
    testImplementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    testImplementation("io.ktor:ktor-client-core-jvm:3.5.0")
    testImplementation("io.ktor:ktor-client-cio-jvm:3.5.0")
}

tasks.processResources {
    inputs.property("version", project.version)
    inputs.property("minecraftVersion", officialCompiledMinecraftVersion)
    inputs.property("fabricLoaderVersion", officialCompiledLoaderVersion)
    inputs.property("fabricApiVersion", officialCompiledApiVersion)
    inputs.property("javaMajorVersion", officialCompiledJavaMajorVersion)
    filesMatching("fabric.mod.json") {
        expand(
            "version" to project.version,
            "minecraftVersion" to officialCompiledMinecraftVersion,
            "fabricLoaderVersion" to officialCompiledLoaderVersion,
            "fabricApiVersion" to officialCompiledApiVersion,
            "javaMajorVersion" to officialCompiledJavaMajorVersion,
        )
    }
}

val generatedOfficialFabricDriverLaneCatalog = layout.buildDirectory.file("generated/driver-lanes/fabric-driver-lanes.json")

tasks.register("writeOfficialFabricDriverLaneCatalog") {
    group = "build"
    description = "Generates the packaged official Fabric latest/current driver lane catalog."

    inputs.property("officialCompiledMinecraftVersion", officialCompiledMinecraftVersion)
    inputs.property("officialCompiledLoaderVersion", officialCompiledLoaderVersion)
    inputs.property("officialCompiledApiVersion", officialCompiledApiVersion)
    inputs.property("officialCompiledJavaMajorVersion", officialCompiledJavaMajorVersion)
    inputs.property("officialCompiledLaneId", officialCompiledLaneId)
    inputs.property("officialCompiledProviderId", officialCompiledProviderId)
    inputs.property("officialCompiledArtifactKey", officialCompiledArtifactKey)
    inputs.property("officialCompiledMappingsFingerprint", officialCompiledMappingsFingerprint)
    inputs.property("officialCompiledDistributionPath", officialCompiledDistributionPath)
    outputs.file(generatedOfficialFabricDriverLaneCatalog)

    doLast {
        val output = generatedOfficialFabricDriverLaneCatalog.get().asFile
        output.parentFile.mkdirs()
        output.writeText(
            """
            {
              "entries": [
                {
                  "loader": "FABRIC",
                  "minecraftVersion": ${jsonString(officialCompiledMinecraftVersion)},
                  "loaderVersion": ${jsonString(officialCompiledLoaderVersion)},
                  "path": ${jsonString(officialCompiledDistributionPath)},
                  "providerId": ${jsonString(officialCompiledProviderId)},
                  "artifactKey": ${jsonString(officialCompiledArtifactKey)},
                  "fabricApiVersion": ${jsonString(officialCompiledApiVersion)},
                  "javaMajorVersion": $officialCompiledJavaMajorVersion,
                  "mappingsFingerprint": ${jsonString(officialCompiledMappingsFingerprint)},
                  "distributionPath": ${jsonString(officialCompiledDistributionPath)}
                }
              ]
            }
            """.trimIndent() + "\n",
        )
    }
}

tasks.register<JavaExec>("officialFabricAttachProbe") {
    group = "verification"
    description = "Opt-in official Fabric latest/current launch and self-attach probe."
    dependsOn("testClasses")
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("com.minekube.craftless.driver.fabric.official.probe.OfficialFabricAttachProbeKt")

    val rootProjectPath = rootProject.projectDir.absolutePath
    val defaultClientCommand =
        listOf(
            "mise",
            "-C",
            rootProjectPath,
            "exec",
            "java@temurin-25.0.3+9.0.LTS",
            "gradle@9.9.4",
            "--",
            "gradle",
            "-p",
            rootProjectPath,
            ":driver-fabric-official:runClient",
        )
    environment(
        "CRAFTLESS_OFFICIAL_ATTACH_PROBE_ARTIFACTS_DIR",
        layout.buildDirectory
            .dir("craftless-official-attach-probe")
            .get()
            .asFile
            .absolutePath,
    )
    environment(
        "CRAFTLESS_OFFICIAL_ATTACH_PROBE_CLIENT_COMMAND_JSON",
        System.getenv("CRAFTLESS_OFFICIAL_ATTACH_PROBE_CLIENT_COMMAND_JSON")
            ?: jsonStringArray(defaultClientCommand),
    )
    environment(
        "CRAFTLESS_OFFICIAL_FABRIC_ATTACH_PROBE",
        System.getenv("CRAFTLESS_OFFICIAL_FABRIC_ATTACH_PROBE").orEmpty(),
    )
    System.getenv("CRAFTLESS_OFFICIAL_ATTACH_PROBE_TIMEOUT_MS")?.takeIf { it.isNotBlank() }?.let { timeout ->
        environment("CRAFTLESS_OFFICIAL_ATTACH_PROBE_TIMEOUT_MS", timeout)
    }
}
