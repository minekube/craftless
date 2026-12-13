package com.minekube.craftless.testkit

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.APPEND
import java.nio.file.StandardOpenOption.CREATE
import java.util.Collections
import java.util.Comparator
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.io.path.readLines
import kotlin.io.path.writeText

private const val DEFAULT_OUTPUT_DRAIN_TIMEOUT_MILLIS = 10_000L

data class LocalServerFixture(
    val root: Path,
    val port: Int,
) {
    fun prepare(): LocalServerLayout {
        Files.createDirectories(root)
        val logsDir = root.resolve("logs")
        val artifactsDir = root.resolve("artifacts")
        artifactsDir.deleteChildrenIfExists()
        Files.createDirectories(logsDir)
        Files.createDirectories(artifactsDir)
        val serverLog = logsDir.resolve("server.log")
        val evidenceLog = artifactsDir.resolve("server-evidence.jsonl")
        Files.deleteIfExists(serverLog)
        Files.deleteIfExists(evidenceLog)

        val serverProperties = root.resolve("server.properties")
        serverProperties.writeText(
            """
            online-mode=false
            enforce-secure-profile=false
            server-port=$port
            enable-command-block=true
            spawn-protection=0
            difficulty=peaceful
            spawn-monsters=false
            # Minecraft 26.x defaults white-list to true, which kicks every smoke client.
            white-list=false
            """.trimIndent() + "\n",
        )

        return LocalServerLayout(
            root = root,
            serverProperties = serverProperties,
            eulaFile = root.resolve("eula.txt"),
            logsDir = logsDir,
            artifactsDir = artifactsDir,
            serverLog = serverLog,
            evidenceLog = evidenceLog,
        )
    }
}

private fun Path.deleteChildrenIfExists() {
    if (!Files.exists(this)) {
        return
    }
    Files
        .walk(this)
        .use { paths ->
            paths
                .filter { it != this }
                .sorted(Comparator.reverseOrder())
                .forEach(Files::deleteIfExists)
        }
}

data class LocalServerLayout(
    val root: Path,
    val serverProperties: Path,
    val eulaFile: Path,
    val logsDir: Path,
    val artifactsDir: Path,
    val serverLog: Path,
    val evidenceLog: Path,
) {
    @Synchronized
    fun recordEvidence(evidence: LocalServerEvidence) {
        Files.createDirectories(evidenceLog.parent)
        Files.writeString(
            evidenceLog,
            localServerEvidenceJson.encodeToString(evidence) + "\n",
            CREATE,
            APPEND,
        )
    }

    fun recordEvidenceFromLogLine(line: String): Boolean {
        val evidence = line.toLocalServerEvidence() ?: return false
        recordEvidence(evidence)
        return true
    }

    fun collectEvidenceFromProcess(
        command: List<String>,
        timeoutMillis: Long = 10_000,
    ): LocalServerProcessResult {
        require(command.isNotEmpty()) { "server process command is required" }
        require(timeoutMillis > 0) { "server process timeout must be positive" }
        Files.createDirectories(serverLog.parent)
        val process =
            ProcessBuilder(command)
                .directory(root.toFile())
                .redirectErrorStream(true)
                .start()
        val output = mutableListOf<String>()
        val outputReader =
            thread(name = "craftless-local-server-output") {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line -> output += line }
                }
            }

        val exited = process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS)
        if (!exited) {
            process.destroyForcibly()
            outputReader.join(1_000)
            error("server process timed out after ${timeoutMillis}ms")
        }
        outputReader.join()

        val imported = persistProcessOutput(output)
        return LocalServerProcessResult(
            exitCode = process.exitValue(),
            evidenceCount = imported,
        )
    }

    fun collectMinecraftServerEvidence(
        serverJar: Path,
        javaExecutable: Path = Path.of(System.getProperty("java.home")).resolve("bin").resolve("java"),
        minHeap: String = "512M",
        maxHeap: String = "1G",
        timeoutMillis: Long = 60_000,
    ): LocalServerProcessResult {
        require(Files.exists(serverJar)) { "minecraft server jar does not exist: $serverJar" }
        require(Files.exists(javaExecutable)) { "java executable does not exist: $javaExecutable" }
        require(minHeap.isNotBlank()) { "minecraft server minimum heap is required" }
        require(maxHeap.isNotBlank()) { "minecraft server maximum heap is required" }
        val javaPath = javaExecutable.toAbsolutePath().normalize()
        val serverJarPath = serverJar.toAbsolutePath().normalize()
        Files.writeString(eulaFile, "eula=true\n", CREATE)
        return collectEvidenceFromProcess(
            command =
                listOf(
                    javaPath.toString(),
                    "-Xms$minHeap",
                    "-Xmx$maxHeap",
                    "-jar",
                    serverJarPath.toString(),
                    "nogui",
                ),
            timeoutMillis = timeoutMillis,
        )
    }

    fun startMinecraftServer(
        serverJar: Path,
        javaExecutable: Path = Path.of(System.getProperty("java.home")).resolve("bin").resolve("java"),
        minHeap: String = "512M",
        maxHeap: String = "1G",
        readinessTimeoutMillis: Long = 120_000,
        shutdownTimeoutMillis: Long = 10_000,
        outputDrainTimeoutMillis: Long = DEFAULT_OUTPUT_DRAIN_TIMEOUT_MILLIS,
    ): LocalMinecraftServerHandle {
        require(Files.exists(serverJar)) { "minecraft server jar does not exist: $serverJar" }
        require(Files.exists(javaExecutable)) { "java executable does not exist: $javaExecutable" }
        require(minHeap.isNotBlank()) { "minecraft server minimum heap is required" }
        require(maxHeap.isNotBlank()) { "minecraft server maximum heap is required" }
        require(readinessTimeoutMillis > 0) { "minecraft server readiness timeout must be positive" }
        require(shutdownTimeoutMillis > 0) { "minecraft server shutdown timeout must be positive" }
        require(outputDrainTimeoutMillis > 0) { "minecraft server output drain timeout must be positive" }
        val javaPath = javaExecutable.toAbsolutePath().normalize()
        val serverJarPath = serverJar.toAbsolutePath().normalize()
        Files.writeString(eulaFile, "eula=true\n", CREATE)
        Files.createDirectories(serverLog.parent)

        val process =
            ProcessBuilder(
                javaPath.toString(),
                "-Xms$minHeap",
                "-Xmx$maxHeap",
                "-jar",
                serverJarPath.toString(),
                "nogui",
            ).directory(root.toFile())
                .redirectErrorStream(true)
                .start()
        val output = Collections.synchronizedList(mutableListOf<String>())
        val liveEvidenceCount = AtomicInteger()
        val ready = CountDownLatch(1)
        val outputReader =
            thread(name = "craftless-minecraft-server-output") {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        output += line
                        if (recordEvidenceFromLogLine(line)) {
                            liveEvidenceCount.incrementAndGet()
                        }
                        if (line.isMinecraftServerReadyLine()) {
                            ready.countDown()
                        }
                    }
                }
            }

        fun stopAndCollect(message: String): Nothing {
            process.destroyForcibly()
            outputReader.join(1_000)
            persistProcessOutput(output.snapshot(), importEvidence = false)
            error(message)
        }

        if (!ready.await(readinessTimeoutMillis, TimeUnit.MILLISECONDS)) {
            stopAndCollect("minecraft server did not become ready after ${readinessTimeoutMillis}ms")
        }

        return LocalMinecraftServerHandle(
            layout = this,
            process = process,
            outputReader = outputReader,
            output = output,
            shutdownTimeoutMillis = shutdownTimeoutMillis,
            outputDrainTimeoutMillis = outputDrainTimeoutMillis,
            liveEvidenceCount = liveEvidenceCount,
        )
    }

    fun collectMinecraftServerStartupEvidence(
        serverJar: Path,
        javaExecutable: Path = Path.of(System.getProperty("java.home")).resolve("bin").resolve("java"),
        minHeap: String = "512M",
        maxHeap: String = "1G",
        readinessTimeoutMillis: Long = 120_000,
        shutdownTimeoutMillis: Long = 10_000,
    ): LocalServerProcessResult {
        val handle =
            startMinecraftServer(
                serverJar = serverJar,
                javaExecutable = javaExecutable,
                minHeap = minHeap,
                maxHeap = maxHeap,
                readinessTimeoutMillis = readinessTimeoutMillis,
                shutdownTimeoutMillis = shutdownTimeoutMillis,
            )
        return handle.stopAndCollect()
    }

    fun readEvidence(): List<LocalServerEvidence> {
        if (!Files.exists(evidenceLog)) {
            return emptyList()
        }
        return evidenceLog
            .readLines()
            .filter { it.isNotBlank() }
            .map { line -> localServerEvidenceJson.decodeFromString<LocalServerEvidence>(line) }
    }

    internal fun persistProcessOutput(
        output: List<String>,
        importEvidence: Boolean = true,
    ): Int {
        Files.writeString(serverLog, output.joinToString("\n", postfix = "\n"), CREATE, APPEND)
        if (!importEvidence) {
            return 0
        }
        var imported = 0
        output.forEach { line ->
            if (recordEvidenceFromLogLine(line)) {
                imported += 1
            }
        }
        return imported
    }
}

class LocalMinecraftServerHandle internal constructor(
    private val layout: LocalServerLayout,
    private val process: Process,
    private val outputReader: Thread,
    private val output: MutableList<String>,
    private val shutdownTimeoutMillis: Long,
    private val outputDrainTimeoutMillis: Long,
    private val liveEvidenceCount: AtomicInteger,
) {
    private var collected = false
    private val commandLock = Any()

    fun isRunning(): Boolean = process.isAlive

    fun sendCommand(command: String) {
        require(command.isNotBlank()) { "minecraft server command must not be blank" }
        require('\n' !in command && '\r' !in command) { "minecraft server command must be a single line" }
        check(!collected) { "minecraft server output has already been collected" }
        check(process.isAlive) { "minecraft server is not running" }
        synchronized(commandLock) {
            process.outputStream.write((command + "\n").toByteArray(Charsets.UTF_8))
            process.outputStream.flush()
        }
    }

    fun provisionItem(
        player: String,
        item: LocalMinecraftSmokeProvisionedItem,
    ) {
        require(player.matches(PLAYER_NAME_PATTERN.toRegex())) { "minecraft provision target player is invalid: $player" }
        sendCommand("give $player ${item.itemId} ${item.count}")
        layout.recordEvidence(LocalServerEvidence.itemProvisioned(player, item.itemId, item.itemName, item.count))
    }

    fun awaitEvidence(
        timeoutMillis: Long,
        predicate: (LocalServerEvidence) -> Boolean,
    ): LocalServerEvidence? {
        require(timeoutMillis > 0) { "minecraft server evidence timeout must be positive" }
        val deadline = System.nanoTime() + timeoutMillis * 1_000_000
        while (System.nanoTime() < deadline) {
            output
                .snapshot()
                .asSequence()
                .mapNotNull { it.toLocalServerEvidence() }
                .firstOrNull(predicate)
                ?.let { return it }
            Thread.sleep(25)
        }
        return output
            .snapshot()
            .asSequence()
            .mapNotNull { it.toLocalServerEvidence() }
            .firstOrNull(predicate)
    }

    /**
     * Stops the server, drains its output and collects the run's evidence.
     *
     * A shutdown that overruns [shutdownTimeoutMillis] is reported through
     * [LocalServerProcessResult.cleanupFailure] rather than thrown. Teardown runs
     * after every product assertion has already been decided, so a slow or stuck
     * shutdown must not be able to invert a passing result — but it must still be
     * visible, which is what the returned cleanup failure is for.
     */
    fun stopAndCollect(): LocalServerProcessResult {
        check(!collected) { "minecraft server output has already been collected" }

        var cleanupFailure: String? = null
        if (process.isAlive) {
            sendCommand("stop")
            if (!process.waitFor(shutdownTimeoutMillis, TimeUnit.MILLISECONDS)) {
                cleanupFailure =
                    "minecraft server did not stop after ${shutdownTimeoutMillis}ms; forcibly terminated during teardown"
                process.destroyForcibly()
                process.waitFor(FORCED_TERMINATION_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
            }
        }

        outputReader.join(outputDrainTimeoutMillis)
        if (outputReader.isAlive) {
            val drainFailure = "minecraft server output reader did not finish draining after ${outputDrainTimeoutMillis}ms"
            cleanupFailure = listOfNotNull(cleanupFailure, drainFailure).joinToString("; ")
        }
        layout.persistProcessOutput(output.snapshot(), importEvidence = false)
        collected = true
        return LocalServerProcessResult(
            exitCode = runCatching { process.exitValue() }.getOrNull(),
            evidenceCount = liveEvidenceCount.get(),
            cleanupFailure = cleanupFailure,
        )
    }

    private companion object {
        const val FORCED_TERMINATION_TIMEOUT_MILLIS = 10_000L
    }
}

data class LocalServerProcessResult(
    val exitCode: Int?,
    val evidenceCount: Int,
    /** Set when teardown misbehaved. Never implies the product assertions failed. */
    val cleanupFailure: String? = null,
)

@Serializable
data class LocalServerEvidence(
    val type: LocalServerEvidenceType,
    val player: String,
    val message: String? = null,
    val from: LocalServerPosition? = null,
    val to: LocalServerPosition? = null,
    val itemId: String? = null,
    val itemName: String? = null,
    val count: Int? = null,
) {
    init {
        require(player.isNotBlank()) { "evidence player is required" }
    }

    companion object {
        fun playerJoined(player: String): LocalServerEvidence =
            LocalServerEvidence(type = LocalServerEvidenceType.PLAYER_JOINED, player = player)

        fun chat(
            player: String,
            message: String,
        ): LocalServerEvidence {
            require(message.isNotBlank()) { "chat evidence message is required" }
            return LocalServerEvidence(
                type = LocalServerEvidenceType.CHAT,
                player = player,
                message = message,
            )
        }

        fun movement(
            player: String,
            from: LocalServerPosition,
            to: LocalServerPosition,
        ): LocalServerEvidence =
            LocalServerEvidence(
                type = LocalServerEvidenceType.MOVEMENT,
                player = player,
                from = from,
                to = to,
            )

        fun playerDisconnected(player: String): LocalServerEvidence =
            LocalServerEvidence(type = LocalServerEvidenceType.PLAYER_DISCONNECTED, player = player)

        fun itemProvisioned(
            player: String,
            itemId: String,
            itemName: String,
            count: Int,
        ): LocalServerEvidence =
            LocalServerEvidence(
                type = LocalServerEvidenceType.ITEM_PROVISIONED,
                player = player,
                itemId = itemId,
                itemName = itemName,
                count = count,
            )
    }
}

@Serializable
enum class LocalServerEvidenceType {
    PLAYER_JOINED,
    CHAT,
    MOVEMENT,
    ITEM_PROVISIONED,
    PLAYER_DISCONNECTED,
}

@Serializable
data class LocalServerPosition(
    val x: Double,
    val y: Double,
    val z: Double,
)

private val localServerEvidenceJson =
    Json {
        encodeDefaults = false
        ignoreUnknownKeys = true
    }

private fun String.toLocalServerEvidence(): LocalServerEvidence? {
    val message = substringAfter("]: ", missingDelimiterValue = this)
    joinedGameRegex.matchEntire(message)?.let { match ->
        return LocalServerEvidence.playerJoined(match.groupValues[1])
    }
    leftGameRegex.matchEntire(message)?.let { match ->
        return LocalServerEvidence.playerDisconnected(match.groupValues[1])
    }
    chatRegex.matchEntire(message)?.let { match ->
        return LocalServerEvidence.chat(match.groupValues[1], match.groupValues[2])
    }
    movementRegex.matchEntire(message)?.let { match ->
        return LocalServerEvidence.movement(
            player = match.groupValues[1],
            from =
                LocalServerPosition(
                    x = match.groupValues[2].toDouble(),
                    y = match.groupValues[3].toDouble(),
                    z = match.groupValues[4].toDouble(),
                ),
            to =
                LocalServerPosition(
                    x = match.groupValues[5].toDouble(),
                    y = match.groupValues[6].toDouble(),
                    z = match.groupValues[7].toDouble(),
                ),
        )
    }
    return null
}

private const val PLAYER_NAME_PATTERN = "([A-Za-z0-9_]{1,16})"
private const val COORDINATE_PATTERN = "(-?\\d+(?:\\.\\d+)?)"

// Minecraft 26.x relays join/quit/chat lines as system chat, e.g.
// "[Server thread/INFO]: System chat: Player1 joined the game".
private const val SYSTEM_CHAT_PREFIX = "(?:System chat: )?"
private val joinedGameRegex = Regex("$SYSTEM_CHAT_PREFIX$PLAYER_NAME_PATTERN joined the game")
private val leftGameRegex = Regex("$SYSTEM_CHAT_PREFIX$PLAYER_NAME_PATTERN left the game")
private val chatRegex = Regex("$SYSTEM_CHAT_PREFIX(?:\\[Not Secure] )?<$PLAYER_NAME_PATTERN> (.+)")
private val movementRegex =
    Regex(
        "\\[Craftless] $PLAYER_NAME_PATTERN moved from " +
            "$COORDINATE_PATTERN $COORDINATE_PATTERN $COORDINATE_PATTERN to " +
            "$COORDINATE_PATTERN $COORDINATE_PATTERN $COORDINATE_PATTERN",
    )

private fun String.isMinecraftServerReadyLine(): Boolean = contains("Done (") && contains("For help, type")

private fun <T> MutableList<T>.snapshot(): List<T> = synchronized(this) { toList() }
