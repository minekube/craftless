package com.minekube.craftless.daemon

import com.minekube.craftless.driver.api.ConnectionTarget
import com.minekube.craftless.driver.api.DriverActionInvocation
import com.minekube.craftless.driver.api.DriverActionResult
import com.minekube.craftless.driver.api.DriverActionStatus
import com.minekube.craftless.driver.api.DriverClientSnapshot
import com.minekube.craftless.driver.api.DriverEvent
import com.minekube.craftless.driver.api.DriverEventType
import com.minekube.craftless.driver.api.DriverOperationAdapters
import com.minekube.craftless.driver.api.DriverRuntimeMetadata
import com.minekube.craftless.driver.api.DriverSession
import com.minekube.craftless.protocol.CacheLaunchPlan
import com.minekube.craftless.protocol.CachePrepareRequest
import com.minekube.craftless.protocol.CachePrepareResult
import com.minekube.craftless.protocol.CachePreparedArtifact
import com.minekube.craftless.protocol.CachePreparedArtifactKind
import com.minekube.craftless.protocol.CachePreparedArtifactStatus
import com.minekube.craftless.protocol.ClientAudioMode
import com.minekube.craftless.protocol.ClientState
import com.minekube.craftless.protocol.ClientWindowMode
import com.minekube.craftless.protocol.CreateClientRequest
import com.minekube.craftless.protocol.DriverModVersionDescriptor
import com.minekube.craftless.protocol.DriverModVersionListResult
import com.minekube.craftless.protocol.FabricSupportReason
import com.minekube.craftless.protocol.InstanceFiles
import com.minekube.craftless.protocol.Loader
import com.minekube.craftless.protocol.RuntimeCapabilityGraph
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit

class WorkspaceClientRuntimeDriverFactory(
    private val workspaceRoot: Path,
    private val launcher: ClientRuntimeLauncher = ProcessClientRuntimeLauncher(),
    private val driverModProvider: ClientRuntimeDriverModProvider = ConfiguredClientRuntimeDriverModProvider(),
    private val startupProbeMillis: Long = defaultStartupProbeMillis(),
) : DriverSessionFactory {
    private val root = workspaceRoot.toAbsolutePath().normalize()
    private val prepared = linkedMapOf<String, PreparedClientRuntime>()

    suspend fun prepare(
        request: CreateClientRequest,
        cachePreparationService: CachePreparationService,
        attachEnvironment: ClientDriverAttachEnvironment? = null,
    ): PreparedClientRuntime {
        val loaderVersion = request.loaderVersion ?: preferredLoaderVersion(request, cachePreparationService)
        val driverModRequest =
            cachePreparationService.resolveClientRuntimeDriverModRequest(
                CachePrepareRequest(
                    minecraftVersion = request.version,
                    loader = request.loader,
                    loaderVersion = loaderVersion,
                ),
            )
        val driverMods = driverModProvider.modsFor(driverModRequest)
        val cache =
            cachePreparationService
                .prepare(
                    CachePrepareRequest(
                        minecraftVersion = request.version,
                        loader = request.loader,
                        loaderVersion = loaderVersion,
                    ),
                ).withConfiguredDriverMods(driverMods)
        val files = request.instanceFiles()
        val launch = launcher.launch(request, cache, files, root, attachEnvironment)
        return PreparedClientRuntime(
            request = request,
            prepared = cache,
            files = files,
            launch = launch,
        ).also { runtime ->
            synchronized(prepared) {
                prepared[request.id] = runtime
            }
        }
    }

    private suspend fun preferredLoaderVersion(
        request: CreateClientRequest,
        cachePreparationService: CachePreparationService,
    ): String? {
        val directRequest =
            ClientRuntimeDriverModRequest(
                loader = request.loader,
                minecraftVersion = request.version,
                loaderVersion = null,
            )
        driverModProvider.preferredLoaderVersion(directRequest)?.let { return it }
        val resolvedVersion = cachePreparationService.resolveMinecraftVersionAlias(request.version)
        if (resolvedVersion == request.version) return null
        return driverModProvider.preferredLoaderVersion(directRequest.copy(minecraftVersion = resolvedVersion))
    }

    private fun CachePrepareResult.withConfiguredDriverMods(driverMods: ClientRuntimeDriverMods): CachePrepareResult {
        val sources = driverMods.all().map { it.toAbsolutePath().normalize() }
        if (sources.isEmpty()) return this
        val preparedMods =
            sources.distinct().map { source ->
                require(Files.isRegularFile(source)) { "configured Craftless runtime mod does not exist: $source" }
                val handle = "cache/mods/craftless/${source.sha256Hex()}.jar"
                val target = root.resolveHandleOrPath(handle)
                Files.createDirectories(target.parent)
                if (source != target) {
                    Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING)
                }
                CachePreparedArtifact(
                    kind = CachePreparedArtifactKind.FABRIC_MOD,
                    handle = handle,
                    source = source.toUri().toString(),
                    status = CachePreparedArtifactStatus.CACHED,
                )
            }
        val augmentedArtifacts = artifacts + preparedMods
        return copy(
            artifacts = augmentedArtifacts,
            launch =
                launch.copy(
                    mods = (launch.mods + preparedMods.map { it.handle }).distinct(),
                ),
        )
    }

    override fun create(request: CreateClientRequest): DriverSession {
        val runtime =
            synchronized(prepared) {
                prepared.remove(request.id)
            } ?: error("client ${request.id} runtime was not prepared")
        runtime.awaitStartupSettle(startupProbeMillis)
        return PreparedClientRuntimeDriverSession(
            clientId = request.id,
            runtime = runtime,
            logFile = root.resolveHandleOrPath(runtime.files.logs).resolve(CLIENT_LOG_FILE_NAME),
        )
    }
}

/**
 * How long client creation waits for a freshly launched client runtime to survive startup.
 *
 * A loader that rejects the driver mod kills the process within the first seconds, so the
 * create response reports that failure instead of an optimistic `RUNNING`. Set
 * `CRAFTLESS_CLIENT_STARTUP_PROBE_MS=0` to return as soon as the process is spawned.
 */
fun defaultStartupProbeMillis(environment: Map<String, String> = System.getenv()): Long =
    environment[CRAFTLESS_CLIENT_STARTUP_PROBE_MS]
        ?.trim()
        ?.takeIf { it.isNotBlank() }
        ?.toLongOrNull()
        ?.takeIf { it >= 0 }
        ?: DEFAULT_CLIENT_STARTUP_PROBE_MILLIS

data class ClientDriverAttachEnvironment(
    val clientId: String,
    val daemonUrl: String,
) {
    init {
        require(clientId.isNotBlank()) { "attach client id must not be blank" }
        require(daemonUrl.isNotBlank()) { "attach daemon url must not be blank" }
    }
}

fun interface ClientRuntimeDriverModProvider {
    fun modFor(request: ClientRuntimeDriverModRequest): Path?

    fun modsFor(request: ClientRuntimeDriverModRequest): ClientRuntimeDriverMods = ClientRuntimeDriverMods(primary = modFor(request))

    fun preferredLoaderVersion(request: ClientRuntimeDriverModRequest): String? = null

    fun driverModVersions(): DriverModVersionListResult = DriverModVersionListResult(entries = emptyList())
}

data class ClientRuntimeDriverMods(
    val primary: Path?,
    val runtimeMods: List<Path> = emptyList(),
) {
    init {
        runtimeMods.forEach { mod ->
            require(mod.toString().isNotBlank()) { "runtime mod path must not be blank" }
        }
    }

    fun all(): List<Path> = listOfNotNull(primary) + runtimeMods
}

data class ClientRuntimeDriverModRequest(
    val loader: Loader,
    val minecraftVersion: String,
    val loaderVersion: String?,
    val fabricApiVersion: String? = null,
    val javaMajorVersion: Int? = null,
    val mappingsFingerprint: String? = null,
) {
    init {
        require(minecraftVersion.isNotBlank()) { "driver mod Minecraft version is required" }
        fabricApiVersion?.let { require(it.isNotBlank()) { "driver mod Fabric API version must not be blank" } }
        javaMajorVersion?.let { require(it > 0) { "driver mod Java major version must be positive" } }
        mappingsFingerprint?.let { require(it.isNotBlank()) { "driver mod mappings fingerprint must not be blank" } }
    }
}

class UnsupportedClientRuntimeTarget(
    val reason: FabricSupportReason,
    val request: ClientRuntimeDriverModRequest,
    val availableLoaderVersions: List<String>,
) : RuntimeException(
        buildString {
            append(reason.name)
            append(": ")
            if (reason == FabricSupportReason.NO_COMPATIBLE_FABRIC_LOADER) {
                append("Fabric metadata does not list a compatible loader for ")
            } else {
                append("no Craftless driver lane supports ")
            }
            append(request.runtimeIdentityLabel())
            if (availableLoaderVersions.isNotEmpty()) {
                append("; available Fabric loader versions for this Minecraft target: ")
                append(availableLoaderVersions.joinToString(", "))
            }
        },
    )

object NoClientRuntimeDriverModProvider : ClientRuntimeDriverModProvider {
    override fun modFor(request: ClientRuntimeDriverModRequest): Path? = null
}

class ConfiguredClientRuntimeDriverModProvider(
    private val environment: Map<String, String> = System.getenv(),
) : ClientRuntimeDriverModProvider {
    override fun preferredLoaderVersion(request: ClientRuntimeDriverModRequest): String? {
        if (request.loader != Loader.FABRIC || request.loaderVersion != null) return null
        val manifestPath = configuredManifestPath() ?: return null
        return manifestEntriesFor(request, manifestPath)
            .firstOrNull { entry -> entry.loaderVersion != null }
            ?.loaderVersion
    }

    override fun modFor(request: ClientRuntimeDriverModRequest): Path? = modsFor(request).primary

    override fun modsFor(request: ClientRuntimeDriverModRequest): ClientRuntimeDriverMods {
        val manifestPath = configuredManifestPath()
        if (manifestPath != null) {
            return manifestModsFor(request, manifestPath)
                ?: if (request.loader == Loader.FABRIC) {
                    throw unsupportedRuntimeTarget(request, manifestPath)
                } else {
                    ClientRuntimeDriverMods(primary = null)
                }
        }
        return when (request.loader) {
            Loader.FABRIC ->
                ClientRuntimeDriverMods(
                    primary = environment[CRAFTLESS_FABRIC_DRIVER_MOD]?.takeIf { it.isNotBlank() }?.let(Path::of),
                )
            else -> ClientRuntimeDriverMods(primary = null)
        }
    }

    override fun driverModVersions(): DriverModVersionListResult {
        val manifestPath = configuredManifestPath()
        if (manifestPath != null) {
            val manifest = launcherJson.decodeFromString<ConfiguredDriverModManifest>(Files.readString(manifestPath))
            return DriverModVersionListResult(
                source = "manifest",
                entries =
                    manifest.entries.map { entry ->
                        DriverModVersionDescriptor(
                            loader = entry.loader,
                            minecraftVersion = entry.minecraftVersion,
                            loaderVersion = entry.loaderVersion,
                            fabricApiVersion = entry.fabricApiVersion,
                            javaMajorVersion = entry.javaMajorVersion,
                            mappingsFingerprint = entry.mappingsFingerprint,
                            path = entry.path,
                            runtimeMods = entry.runtimeMods,
                        )
                    },
            )
        }
        return DriverModVersionListResult(
            source = environment[CRAFTLESS_FABRIC_DRIVER_MOD]?.takeIf { it.isNotBlank() }?.let { "environment" },
            entries = emptyList(),
        )
    }

    private fun configuredManifestPath(): Path? =
        environment[CRAFTLESS_DRIVER_MOD_MANIFEST]
            ?.takeIf { it.isNotBlank() }
            ?.let(Path::of)
            ?.toAbsolutePath()
            ?.normalize()

    private fun manifestModsFor(
        request: ClientRuntimeDriverModRequest,
        manifestPath: Path,
    ): ClientRuntimeDriverMods? {
        val entry =
            manifestEntriesFor(request, manifestPath)
                .filter { entry -> entry.matches(request) }
                .maxWithOrNull(
                    compareBy<ConfiguredDriverModManifestEntry> { entry -> if (entry.loaderVersion == request.loaderVersion) 1 else 0 }
                        .thenBy { entry -> entry.fabricApiExactness(request) }
                        .thenBy { entry -> entry.runtimeIdentitySpecificity() },
                )
                ?: return null
        return ClientRuntimeDriverMods(
            primary = entry.path.resolveManifestEntryPath(manifestPath),
            runtimeMods = entry.runtimeMods.map { runtimeMod -> runtimeMod.resolveManifestEntryPath(manifestPath) },
        )
    }

    private fun manifestEntriesFor(
        request: ClientRuntimeDriverModRequest,
        manifestPath: Path,
    ): List<ConfiguredDriverModManifestEntry> {
        val manifest = launcherJson.decodeFromString<ConfiguredDriverModManifest>(Files.readString(manifestPath))
        return manifest
            .entries
            .filter { entry ->
                entry.loader == request.loader &&
                    entry.minecraftVersion == request.minecraftVersion
            }
    }

    private fun unsupportedRuntimeTarget(
        request: ClientRuntimeDriverModRequest,
        manifestPath: Path,
    ): UnsupportedClientRuntimeTarget {
        val entries = manifestEntriesFor(request, manifestPath)
        return UnsupportedClientRuntimeTarget(
            reason =
                if (entries.isEmpty()) {
                    FabricSupportReason.NO_DRIVER_MOD
                } else {
                    FabricSupportReason.NO_COMPATIBLE_DRIVER_MOD
                },
            request = request,
            availableLoaderVersions = entries.mapNotNull { entry -> entry.loaderVersion }.distinct().sorted(),
        )
    }

    companion object {
        const val CRAFTLESS_DRIVER_MOD_MANIFEST: String = "CRAFTLESS_DRIVER_MOD_MANIFEST"
        const val CRAFTLESS_FABRIC_DRIVER_MOD: String = "CRAFTLESS_FABRIC_DRIVER_MOD"
    }
}

@Serializable
private data class ConfiguredDriverModManifest(
    val entries: List<ConfiguredDriverModManifestEntry> = emptyList(),
)

@Serializable
private data class ConfiguredDriverModManifestEntry(
    val loader: Loader,
    val minecraftVersion: String,
    val loaderVersion: String? = null,
    val fabricApiVersion: String? = null,
    val javaMajorVersion: Int? = null,
    val mappingsFingerprint: String? = null,
    val path: String,
    val runtimeMods: List<String> = emptyList(),
) {
    fun matches(request: ClientRuntimeDriverModRequest): Boolean =
        (loaderVersion == request.loaderVersion || loaderVersion == null) &&
            fabricApiMatches(fabricApiVersion, request.fabricApiVersion, request.minecraftVersion) &&
            optionalMatches(javaMajorVersion, request.javaMajorVersion) &&
            optionalMatches(mappingsFingerprint, request.mappingsFingerprint)

    fun runtimeIdentitySpecificity(): Int = listOfNotNull(loaderVersion, fabricApiVersion, javaMajorVersion, mappingsFingerprint).size

    fun fabricApiExactness(request: ClientRuntimeDriverModRequest): Int =
        if (fabricApiVersion != null && fabricApiVersion == request.fabricApiVersion) 1 else 0
}

private fun String.resolveManifestEntryPath(manifestPath: Path): Path {
    val path = Path.of(this)
    return if (path.isAbsolute) path.normalize() else manifestPath.parent.resolve(path).normalize()
}

private fun <T> optionalMatches(
    manifestValue: T?,
    requestValue: T?,
): Boolean = manifestValue == null || requestValue == null || manifestValue == requestValue

private fun fabricApiMatches(
    manifestValue: String?,
    requestValue: String?,
    minecraftVersion: String,
): Boolean {
    if (manifestValue == null || requestValue == null || manifestValue == requestValue) return true
    return manifestValue.fabricApiMinecraftTarget() == minecraftVersion &&
        requestValue.fabricApiMinecraftTarget() == minecraftVersion
}

private fun String.fabricApiMinecraftTarget(): String? = substringAfterLast('+', missingDelimiterValue = "").takeIf { it.isNotBlank() }

private fun ClientRuntimeDriverModRequest.runtimeIdentityLabel(): String =
    buildString {
        append(minecraftVersion)
        append(' ')
        append(loaderVersion ?: "default-loader")
        fabricApiVersion?.let { append(" fabricApiVersion=").append(it) }
        javaMajorVersion?.let { append(" javaMajorVersion=").append(it) }
        mappingsFingerprint?.let { append(" mappingsFingerprint=").append(it) }
    }

private val fabricApiArtifactVersionPattern = Regex("/fabric-api/([^/]+)/fabric-api-[^/]+\\.jar$")

private fun CachePrepareResult.fabricApiVersion(): String? =
    artifacts.firstNotNullOfOrNull { artifact ->
        if (artifact.kind != CachePreparedArtifactKind.FABRIC_MOD) {
            null
        } else {
            artifact.source?.let { source ->
                fabricApiArtifactVersionPattern.find(source)?.groupValues?.get(1)
            }
        }
    }

interface ClientRuntimeLauncher {
    fun launch(
        request: CreateClientRequest,
        prepared: CachePrepareResult,
        files: InstanceFiles,
        workspaceRoot: Path,
        attachEnvironment: ClientDriverAttachEnvironment? = null,
    ): ClientRuntimeLaunch
}

data class ClientRuntimeLaunch(
    val status: ClientRuntimeLaunchStatus,
    val pid: Long? = null,
    val command: List<String> = emptyList(),
    val message: String? = null,
    val process: Process? = null,
)

enum class ClientRuntimeLaunchStatus {
    LAUNCHED,
}

data class PreparedClientRuntime(
    val request: CreateClientRequest,
    val prepared: CachePrepareResult,
    val files: InstanceFiles,
    val launch: ClientRuntimeLaunch,
)

/**
 * A cheap, local check of whether a launched client runtime is still alive.
 *
 * Sessions that own an operating system process implement this so the daemon can report a
 * client that died at startup instead of the state it was launched with. Attached in-client
 * driver sessions do not implement it; their state comes from the driver itself.
 */
interface ClientRuntimeLiveness {
    fun liveState(): ClientState

    fun failureMessage(): String?
}

class ProcessClientRuntimeLauncher(
    private val environment: Map<String, String> = System.getenv(),
    private val windowlessCommandPrefix: List<String>? = null,
) : ClientRuntimeLauncher {
    override fun launch(
        request: CreateClientRequest,
        prepared: CachePrepareResult,
        files: InstanceFiles,
        workspaceRoot: Path,
        attachEnvironment: ClientDriverAttachEnvironment?,
    ): ClientRuntimeLaunch {
        val command = launchCommand(request, prepared.launch, files, workspaceRoot)
        val prefix = windowlessCommandPrefix ?: defaultWindowlessCommandPrefix(prepared.minecraftVersion, environment)
        val effectiveCommand = command.withPresentationWindow(request.presentation.window, prefix)
        materializeLaunchMods(prepared.launch, files, workspaceRoot)
        materializePresentationOptions(request, files, workspaceRoot)
        val logs = workspaceRoot.resolve(files.logs).normalize()
        Files.createDirectories(logs)
        val log = logs.resolve("client.log")
        val processBuilder =
            ProcessBuilder(effectiveCommand)
                .directory(workspaceRoot.toFile())
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile()))
        attachEnvironment?.let { environment ->
            processBuilder.environment()[CRAFTLESS_CLIENT_ID] = environment.clientId
            processBuilder.environment()[CRAFTLESS_DAEMON_URL] = environment.daemonUrl
        }
        val process = processBuilder.start()
        return ClientRuntimeLaunch(
            status = ClientRuntimeLaunchStatus.LAUNCHED,
            pid = process.pid(),
            command = effectiveCommand,
            message = "launched client ${request.id}",
            process = process,
        )
    }

    private fun List<String>.withPresentationWindow(
        window: ClientWindowMode,
        windowlessCommandPrefix: List<String>,
    ): List<String> =
        when (window) {
            ClientWindowMode.VISIBLE -> this
            ClientWindowMode.NONE -> {
                require(windowlessCommandPrefix.isNotEmpty()) {
                    "windowless presentation requires a windowless launcher strategy; " +
                        "configure CRAFTLESS_WINDOWLESS_WRAPPER or create the client with presentation.window=VISIBLE " +
                        "(Minecraft 26.x lanes additionally need a headless Wayland compositor: install weston, or set " +
                        "CRAFTLESS_WESTON_WRAPPER to a wrapper such as the shipped craftless-weston-windowless)"
                }
                windowlessCommandPrefix + this
            }
        }

    private fun materializeLaunchMods(
        launch: CacheLaunchPlan,
        files: InstanceFiles,
        workspaceRoot: Path,
    ) {
        if (launch.mods.isEmpty()) return
        val modsDirectory = workspaceRoot.resolveHandleOrPath(files.mods)
        Files.createDirectories(modsDirectory)
        launch.mods.forEach { handle ->
            val source = workspaceRoot.resolveHandleOrPath(handle)
            require(Files.isRegularFile(source)) { "prepared mod artifact does not exist: $handle" }
            val target = modsDirectory.resolve(source.fileName.toString()).normalize()
            require(target.startsWith(modsDirectory)) { "materialized mod target must stay under mods directory" }
            Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun materializePresentationOptions(
        request: CreateClientRequest,
        files: InstanceFiles,
        workspaceRoot: Path,
    ) {
        if (request.presentation.audio != ClientAudioMode.MUTED) return
        val gameRoot = workspaceRoot.resolveHandleOrPath(files.gameRoot)
        Files.createDirectories(gameRoot)
        val options = gameRoot.resolve("options.txt")
        val existing = if (Files.isRegularFile(options)) Files.readAllLines(options, StandardCharsets.UTF_8) else emptyList()
        val preserved = existing.filter { line -> line.substringBefore(":") !in mutedSoundOptionKeys }
        Files.write(options, preserved + mutedSoundOptions.map { (key, value) -> "$key:$value" }, StandardCharsets.UTF_8)
    }

    private fun launchCommand(
        request: CreateClientRequest,
        launch: CacheLaunchPlan,
        files: InstanceFiles,
        workspaceRoot: Path,
    ): List<String> {
        val javaExecutable = requireNotNull(launch.javaExecutable) { "prepared client launch plan is missing javaExecutable" }
        val argumentsHandle = requireNotNull(launch.arguments) { "prepared client launch plan is missing arguments" }
        val java = workspaceRoot.resolveHandleOrPath(javaExecutable).toString()
        val argumentsFile = workspaceRoot.resolveHandleOrPath(argumentsHandle)
        val arguments = launcherJson.decodeFromString<ClientLaunchArgumentsFile>(Files.readString(argumentsFile))
        val variables = request.clientLaunchVariables(files)
        return listOf(java) +
            arguments.jvm.resolveClientLaunchVariables(variables) +
            request.windowlessLoaderProperties() +
            arguments.mainClass +
            arguments.game.resolveClientLaunchVariables(variables)
    }
}

/**
 * A windowless client has a display nobody is looking at.
 *
 * Without this, a loader that rejects a mod opens an error window and waits for a
 * human forever, so the client never attaches and never exits, and the daemon can
 * only report the process it launched as still running. Failing loudly instead
 * turns that hang into a client runtime failure the API can surface.
 */
private fun CreateClientRequest.windowlessLoaderProperties(): List<String> =
    if (presentation.window == ClientWindowMode.NONE && loader == Loader.FABRIC) {
        listOf("-D$FABRIC_NO_GUI_PROPERTY=true")
    } else {
        emptyList()
    }

internal fun defaultWindowlessCommandPrefix(
    minecraftVersion: String,
    environment: Map<String, String>,
    osName: String = System.getProperty("os.name"),
): List<String> {
    if (environment.containsKey(CRAFTLESS_WINDOWLESS_WRAPPER)) {
        val configured = environment[CRAFTLESS_WINDOWLESS_WRAPPER].orEmpty().trim()
        return configured
            .takeUnless { it.isBlank() || it.equals("none", ignoreCase = true) || it.equals("disabled", ignoreCase = true) }
            ?.let(::listOf)
            .orEmpty()
    }
    if (!osName.contains("linux", ignoreCase = true)) return emptyList()
    // Minecraft 26.x cannot start on an X server at all, so an xvfb wrapper there
    // only turns a clear "no display" failure into a client that dies later.
    if (minecraftMajorVersion(minecraftVersion) >= WESTON_MINECRAFT_MAJOR) {
        return westonWindowlessCommandPrefix(environment)
    }
    if (!commandAvailable("xvfb-run", environment)) return emptyList()
    return listOf("xvfb-run", "-a", "--server-args=-screen 0 1280x720x24")
}

/**
 * The windowless display strategy for Minecraft lanes that need a Wayland compositor.
 *
 * Returns an empty list when no strategy is available: the caller then refuses the
 * windowless request instead of launching a client that is guaranteed to die.
 */
private fun westonWindowlessCommandPrefix(environment: Map<String, String>): List<String> {
    environment[CRAFTLESS_WESTON_WRAPPER]
        ?.trim()
        ?.takeIf { it.isNotBlank() }
        ?.let { configured ->
            if (configured.equals("none", ignoreCase = true) || configured.equals("disabled", ignoreCase = true)) {
                return emptyList()
            }
            return if (commandAvailable(configured, environment)) listOf(configured) else emptyList()
        }
    if (!commandAvailable("weston", environment)) return emptyList()
    if (!commandAvailable(DEFAULT_WESTON_WRAPPER, environment)) return emptyList()
    return listOf(DEFAULT_WESTON_WRAPPER)
}

/**
 * The leading numeric component of a Minecraft version, or 0 when it has none.
 *
 * Craftless resolves version aliases (for example `latest-release`) before it launches a
 * client, so the launched lane is always a concrete version here.
 */
internal fun minecraftMajorVersion(version: String): Int =
    version
        .trim()
        .substringBefore('.')
        .toIntOrNull()
        ?: 0

private fun commandAvailable(
    command: String,
    environment: Map<String, String>,
): Boolean =
    runCatching {
        val path = Path.of(command)
        if (path.isAbsolute || command.contains("/")) {
            return@runCatching Files.isExecutable(path)
        }
        environment["PATH"]
            .orEmpty()
            .split(System.getProperty("path.separator"))
            .filter { it.isNotBlank() }
            .any { directory -> Files.isExecutable(Path.of(directory).resolve(command)) }
    }.getOrDefault(false)

private class PreparedClientRuntimeDriverSession(
    override val clientId: String,
    private val runtime: PreparedClientRuntime,
    private val logFile: Path? = null,
) : DriverSession,
    ClientRuntimeLiveness {
    private var state = ClientState.RUNNING
    private var failure: String? = null
    private val events =
        mutableListOf(
            DriverEvent(
                type = DriverEventType.CLIENT_CREATED,
                client = clientId,
                message = "launched client $clientId from ${runtime.prepared.manifest}",
            ),
        )

    override fun liveState(): ClientState {
        if (state != ClientState.RUNNING) return state
        val process = runtime.launch.process ?: return state
        if (process.isAlive) return state
        state = ClientState.FAILED
        failure = clientRuntimeFailureMessage(clientId, process.exitValue(), logFile)
        events +=
            DriverEvent(
                type = DriverEventType.ERROR,
                client = clientId,
                message = failure,
            )
        return state
    }

    override fun failureMessage(): String? {
        liveState()
        return failure
    }

    override fun snapshot(): DriverClientSnapshot = DriverClientSnapshot(clientId, liveState())

    override fun connect(target: ConnectionTarget): DriverClientSnapshot = snapshot()

    override fun runtimeMetadata(): DriverRuntimeMetadata =
        DriverRuntimeMetadata(
            loaderVersion = runtime.loaderVersion(),
            driver = "craftless-prepared-client-runtime",
            mappings = "runtime-launch-plan",
            installedModsFingerprint = "mods:${runtime.prepared.loader.name.lowercase()}",
            registryFingerprint = "registries:unattached",
            serverFeatureFingerprint = "server-features:unattached",
            permissionsFingerprint = "permissions:workspace",
        )

    override fun runtimeGraph(): RuntimeCapabilityGraph = RuntimeCapabilityGraph(clientId = clientId)

    override fun operationAdapters(): DriverOperationAdapters = DriverOperationAdapters.empty()

    override fun invoke(invocation: DriverActionInvocation): DriverActionResult =
        DriverActionResult(
            action = invocation.action,
            status = DriverActionStatus.UNSUPPORTED,
            message = "client runtime is launched but no in-client driver is attached",
        )

    override fun stop(): DriverClientSnapshot {
        runtime.stopProcess()
        state = ClientState.STOPPED
        events +=
            DriverEvent(
                type = DriverEventType.CLIENT_STOPPED,
                client = clientId,
                message = "stopped client $clientId",
            )
        return snapshot()
    }

    override fun events(): List<DriverEvent> = events.toList()
}

@Serializable
private data class ClientLaunchArgumentsFile(
    val mainClass: String,
    val jvm: List<String> = emptyList(),
    val game: List<String> = emptyList(),
)

private fun CreateClientRequest.instanceFiles(): InstanceFiles = InstanceFiles.forInstance("$id-$version-${loader.name.lowercase()}")

private fun PreparedClientRuntime.loaderVersion(): String = prepared.loaderVersion ?: prepared.loader.name.lowercase()

private fun PreparedClientRuntime.awaitStartupSettle(startupProbeMillis: Long) {
    if (startupProbeMillis <= 0) return
    val process = launch.process ?: return
    process.waitFor(startupProbeMillis, TimeUnit.MILLISECONDS)
}

private fun clientRuntimeFailureMessage(
    clientId: String,
    exitCode: Int,
    logFile: Path?,
): String =
    buildString {
        append("client ")
        append(clientId)
        append(" runtime exited with code ")
        append(exitCode)
        append(" before the in-client driver attached")
        val tail = logFile?.tailLines(CLIENT_LOG_TAIL_LINES).orEmpty()
        if (tail.isNotEmpty()) {
            append("; last client log lines: ")
            append(tail.joinToString(" | "))
        }
    }

private fun Path.tailLines(limit: Int): List<String> =
    runCatching<List<String>> {
        if (limit <= 0) return@runCatching emptyList()
        Files.newByteChannel(this, StandardOpenOption.READ).use { channel ->
            val fileSize = channel.size()
            val windowSize = minOf(fileSize, CLIENT_LOG_TAIL_BYTES.toLong()).toInt()
            val bytes = ByteArray(windowSize)
            channel.position(fileSize - windowSize)
            val buffer = ByteBuffer.wrap(bytes)
            while (buffer.hasRemaining()) {
                if (channel.read(buffer) <= 0) break
            }
            String(bytes, StandardCharsets.UTF_8)
                .split('\n')
                .filter { line -> line.isNotBlank() }
                .takeLast(limit)
        }
    }.getOrDefault(emptyList())

private fun PreparedClientRuntime.stopProcess() {
    val process = launch.process ?: return
    if (!process.isAlive) {
        return
    }
    process.destroy()
    if (!process.waitFor(PROCESS_STOP_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
        process.destroyForcibly()
    }
}

private fun Path.resolveHandleOrPath(value: String): Path {
    val path = Path.of(value)
    return if (path.isAbsolute) path.normalize() else resolve(path).normalize()
}

private fun Path.sha256Hex(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    Files.newInputStream(this).use { input ->
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
}

private fun CreateClientRequest.clientLaunchVariables(files: InstanceFiles): Map<String, String> =
    resolvedProfile().let { launchProfile ->
        mapOf(
            "assets_index_name" to version,
            "auth_access_token" to "0",
            "auth_player_name" to launchProfile.name,
            "auth_uuid" to offlineUuid(launchProfile.name),
            "auth_xuid" to "",
            "clientid" to "",
            "gameRoot" to files.gameRoot,
            "launcher_name" to "craftless",
            "launcher_version" to "0",
            "quickPlayPath" to "${files.gameRoot}/quickplay",
            "quickPlayMultiplayer" to "",
            "quickPlayRealms" to "",
            "quickPlaySingleplayer" to "",
            "resolution_height" to "",
            "resolution_width" to "",
            "user_type" to "legacy",
            "version_type" to "release",
        )
    }

private fun offlineUuid(name: String): String = UUID.nameUUIDFromBytes("OfflinePlayer:$name".toByteArray(StandardCharsets.UTF_8)).toString()

private fun List<String>.resolveClientLaunchVariables(variables: Map<String, String>): List<String> {
    val resolved = map { argument -> argument.resolveClientLaunchVariables(variables) }
    return buildList {
        var index = 0
        while (index < resolved.size) {
            val current = resolved[index]
            val next = resolved.getOrNull(index + 1)
            if (current.startsWith("--") && next.isNullOrBlank()) {
                index += 2
                continue
            }
            if (current.isNotBlank()) {
                add(current)
            }
            index += 1
        }
    }
}

private fun String.resolveClientLaunchVariables(variables: Map<String, String>): String =
    CLIENT_LAUNCH_VARIABLE_PATTERN.replace(this) { match ->
        variables[match.groupValues[1]].orEmpty()
    }

private val launcherJson = Json { ignoreUnknownKeys = true }

private val mutedSoundOptions =
    linkedMapOf(
        "soundDevice" to "\"\"",
        "soundCategory_master" to "0.0",
        "soundCategory_music" to "0.0",
        "soundCategory_record" to "0.0",
        "soundCategory_weather" to "0.0",
        "soundCategory_block" to "0.0",
        "soundCategory_hostile" to "0.0",
        "soundCategory_neutral" to "0.0",
        "soundCategory_player" to "0.0",
        "soundCategory_ambient" to "0.0",
        "soundCategory_voice" to "0.0",
        "soundCategory_ui" to "0.0",
    )

private val mutedSoundOptionKeys = mutedSoundOptions.keys

private const val PROCESS_STOP_TIMEOUT_SECONDS = 2L
private const val DEFAULT_CLIENT_STARTUP_PROBE_MILLIS = 8_000L
private const val CLIENT_LOG_TAIL_LINES = 12
private const val CLIENT_LOG_TAIL_BYTES = 64 * 1024
private const val CLIENT_LOG_FILE_NAME = "client.log"
private const val FABRIC_NO_GUI_PROPERTY = "fabric.noGui"
const val CRAFTLESS_CLIENT_STARTUP_PROBE_MS: String = "CRAFTLESS_CLIENT_STARTUP_PROBE_MS"
private const val CRAFTLESS_CLIENT_ID = "CRAFTLESS_CLIENT_ID"
private const val CRAFTLESS_DAEMON_URL = "CRAFTLESS_DAEMON_URL"
private const val CRAFTLESS_WINDOWLESS_WRAPPER = "CRAFTLESS_WINDOWLESS_WRAPPER"
private const val CRAFTLESS_WESTON_WRAPPER = "CRAFTLESS_WESTON_WRAPPER"

/** The first Minecraft major that renders on SDL3 and cannot start on an X server. */
private const val WESTON_MINECRAFT_MAJOR = 26
private const val DEFAULT_WESTON_WRAPPER = "craftless-weston-windowless"

private val CLIENT_LAUNCH_VARIABLE_PATTERN = Regex("""\{\{([^}]+)}}""")
