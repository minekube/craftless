package com.minekube.craftless.driver.fabric.official

import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.time.Instant
import kotlin.concurrent.thread

/**
 * Standalone official-lane client smoke: connect, join, chat, and stop a real 26.x client
 * without a Craftless daemon.
 *
 * This exists because compatibility harnesses that launch the client themselves (for
 * example a protocol-translation matrix that dials a translated listener) need client-side
 * evidence but do not run a daemon to drive the lane. It reuses the lane's existing
 * connect/state boundaries and adds only the env-driven choreography, so the packaged
 * daemon path keeps behaving exactly as before.
 */
internal object OfficialFabricClientSmoke {
    private const val SUMMARY_ARTIFACT = "official-client-smoke.json"
    private const val EVIDENCE_ARTIFACT = "official-client-smoke.jsonl"

    fun startFromEnvironment(
        env: Map<String, String> = System.getenv(),
        clientProvider: () -> Minecraft = Minecraft::getInstance,
        connectorFactory: () -> OfficialFabricClientConnector = ::MinecraftOfficialFabricClientConnector,
        stateProviderFactory: () -> OfficialFabricClientStateProvider = ::MinecraftOfficialFabricClientStateProvider,
    ): Boolean {
        val config = OfficialFabricClientSmokeConfig.fromEnvironment(env) ?: return false
        thread(name = "craftless-official-client-smoke", isDaemon = true) {
            run(
                config = config,
                clientProvider = clientProvider,
                connector = connectorFactory(),
                stateProvider = stateProviderFactory(),
            )
        }
        return true
    }

    @Suppress("TooGenericExceptionCaught")
    private fun run(
        config: OfficialFabricClientSmokeConfig,
        clientProvider: () -> Minecraft,
        connector: OfficialFabricClientConnector,
        stateProvider: OfficialFabricClientStateProvider,
    ) {
        val startedAt = Instant.now()
        try {
            val client = awaitLoadedClient(config, clientProvider)
            record(config, "client-loaded", mapOf("minecraftVersion" to minecraftVersion()))
            check(connector.connect(config.target)) {
                "official client smoke could not schedule a connect to ${config.target.host}:${config.target.port}"
            }
            record(config, "connect-requested", targetRecord(config))
            awaitJoined(config, stateProvider)
            record(config, "joined", targetRecord(config))
            Thread.sleep(config.startupSettleDelay.inWholeMilliseconds)
            sendChat(config, client)
            record(config, "chat-sent", mapOf("message" to config.chatMessage))
            if (config.holdAfterChat.isPositive()) {
                Thread.sleep(config.holdAfterChat.inWholeMilliseconds)
            }
            stopClient(config, client)
            record(config, "client-stopping", mapOf("expectDisconnect" to config.expectDisconnect.toString()))
            writeSummary(config, startedAt, outcome = "completed")
        } catch (failure: Exception) {
            val message = failure.message ?: failure::class.java.simpleName
            System.err.println("official client smoke failed: $message")
            runCatching { record(config, "failed", mapOf("message" to message)) }
            runCatching { writeSummary(config, startedAt, outcome = "failed", failure = message) }
            runCatching { stopClient(config, Minecraft.getInstance()) }
            Runtime.getRuntime().halt(1)
        }
    }

    private fun awaitLoadedClient(
        config: OfficialFabricClientSmokeConfig,
        clientProvider: () -> Minecraft,
    ): Minecraft {
        val deadline = System.nanoTime() + config.connectTimeout.inWholeNanoseconds
        while (System.nanoTime() < deadline) {
            val client = runCatching { clientProvider() }.getOrNull()
            val loaded =
                client != null &&
                    runCatching { client.isGameLoadFinished && client.connection == null }.getOrDefault(false)
            if (loaded) {
                return client
            }
            Thread.sleep(config.pollInterval.inWholeMilliseconds)
        }
        error("official client smoke waited ${config.connectTimeout} for a loaded client")
    }

    private fun awaitJoined(
        config: OfficialFabricClientSmokeConfig,
        stateProvider: OfficialFabricClientStateProvider,
    ) {
        val deadline = System.nanoTime() + config.joinTimeout.inWholeNanoseconds
        while (System.nanoTime() < deadline) {
            if (runCatching { stateProvider.snapshot().connected }.getOrDefault(false)) {
                return
            }
            Thread.sleep(config.pollInterval.inWholeMilliseconds)
        }
        error(
            "official client smoke did not join ${config.target.host}:${config.target.port} within ${config.joinTimeout}",
        )
    }

    private fun sendChat(
        config: OfficialFabricClientSmokeConfig,
        client: Minecraft,
    ) {
        queryOfficialMinecraftClient(client) {
            val joinedPlayer = player ?: error("official client smoke joined without a local player")
            joinedPlayer.connection.sendChat(config.chatMessage)
        }
    }

    private fun stopClient(
        config: OfficialFabricClientSmokeConfig,
        client: Minecraft,
    ) {
        runCatching {
            queryOfficialMinecraftClient(client) {
                stop()
            }
        }.onFailure { failure ->
            System.err.println(
                "official client smoke stop failed for ${config.target.host}:${config.target.port}: ${failure.message}",
            )
        }
    }

    private fun targetRecord(config: OfficialFabricClientSmokeConfig): Map<String, String> =
        mapOf("host" to config.target.host, "port" to config.target.port.toString())

    private fun record(
        config: OfficialFabricClientSmokeConfig,
        event: String,
        fields: Map<String, String>,
    ) {
        val dir = config.artifactsDir ?: return
        Files.createDirectories(dir)
        val line =
            buildString {
                append("{\"event\":\"$event\"")
                append(",\"minecraftVersion\":\"${minecraftVersion()}\"")
                fields.forEach { (key, value) ->
                    val escaped = escape(value)
                    append(",\"$key\":\"$escaped\"")
                }
                append('}')
            }
        Files.writeString(
            dir.resolve(EVIDENCE_ARTIFACT),
            line + "\n",
            StandardOpenOption.CREATE,
            StandardOpenOption.APPEND,
        )
    }

    private fun writeSummary(
        config: OfficialFabricClientSmokeConfig,
        startedAt: Instant,
        outcome: String,
        failure: String? = null,
    ) {
        val dir = config.artifactsDir ?: return
        Files.createDirectories(dir)
        val target = "${config.target.host}:${config.target.port}"
        val summary =
            buildString {
                append("{\n")
                append("  \"schemaVersion\": 1,\n")
                append("  \"outcome\": \"").append(escape(outcome)).append("\",\n")
                append("  \"minecraftVersion\": \"")
                append(escape(minecraftVersion()))
                append("\",\n")
                append("  \"target\": \"").append(escape(target)).append("\",\n")
                append("  \"chatMessage\": \"").append(escape(config.chatMessage)).append("\",\n")
                append("  \"expectDisconnect\": ").append(config.expectDisconnect).append(",\n")
                append("  \"startedAt\": \"").append(startedAt).append("\",\n")
                append("  \"finishedAt\": \"").append(Instant.now()).append("\"")
                failure?.let { append(",\n  \"failure\": \"").append(escape(it)).append("\"") }
                append("\n}\n")
            }
        Files.writeString(dir.resolve(SUMMARY_ARTIFACT), summary)
    }

    private fun minecraftVersion(): String =
        runCatching {
            FabricLoader
                .getInstance()
                .getModContainer("minecraft")
                .map { container -> container.metadata.version.friendlyString }
                .orElse("unknown")
        }.getOrDefault("unknown")

    private fun escape(value: String): String =
        value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\t", "\\t")
}
