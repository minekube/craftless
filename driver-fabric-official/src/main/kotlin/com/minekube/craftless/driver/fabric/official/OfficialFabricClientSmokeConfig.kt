package com.minekube.craftless.driver.fabric.official

import com.minekube.craftless.driver.api.ConnectionTarget
import java.nio.file.Path
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * Environment contract for the standalone official-lane client smoke.
 *
 * The official lane is normally driven by the Craftless daemon (self-attach). Some
 * compatibility harnesses launch the client themselves and only need a real client
 * that joins a target, chats, and disconnects, so this smoke mode reuses the lane's
 * connect/state boundaries without a daemon.
 *
 * It is inert unless a smoke gate is enabled AND a target host/port is present, which
 * keeps daemon-driven runs and the packaged lane probes unchanged.
 */
data class OfficialFabricClientSmokeConfig(
    val target: ConnectionTarget,
    val chatMessage: String,
    val expectDisconnect: Boolean,
    val connectTimeout: Duration = 120_000.milliseconds,
    val joinTimeout: Duration = 180_000.milliseconds,
    val startupSettleDelay: Duration = 3_000.milliseconds,
    val holdAfterChat: Duration = 0.milliseconds,
    val pollInterval: Duration = 250.milliseconds,
    val artifactsDir: Path? = null,
) {
    init {
        require(target.host.isNotBlank()) { "official client smoke target host is required" }
        require(target.port in 1..65535) { "official client smoke target port must be between 1 and 65535" }
        require(chatMessage.isNotBlank()) { "official client smoke chat message is required" }
        require(!connectTimeout.isNegative() && connectTimeout.isPositive()) {
            "official client smoke connect timeout must be positive"
        }
        require(joinTimeout.isPositive()) { "official client smoke join timeout must be positive" }
        require(!startupSettleDelay.isNegative()) { "official client smoke startup settle delay must not be negative" }
        require(!holdAfterChat.isNegative()) { "official client smoke hold must not be negative" }
        require(pollInterval.isPositive()) { "official client smoke poll interval must be positive" }
    }

    companion object {
        const val SMOKE_GATE = "CRAFTLESS_FABRIC_CLIENT_SMOKE"
        const val OFFICIAL_SMOKE_GATE = "CRAFTLESS_OFFICIAL_CLIENT_SMOKE"
        const val HOST = "CRAFTLESS_SMOKE_SERVER_HOST"
        const val PORT = "CRAFTLESS_SMOKE_SERVER_PORT"
        const val EXPECT_CHAT_MESSAGE = "CRAFTLESS_SMOKE_EXPECT_CHAT_MESSAGE"
        const val CHAT_MESSAGE = "CRAFTLESS_FABRIC_SMOKE_CHAT_MESSAGE"
        const val EXPECT_DISCONNECT = "CRAFTLESS_SMOKE_EXPECT_DISCONNECT"
        const val ARTIFACTS_DIR = "CRAFTLESS_SMOKE_ARTIFACTS_DIR"
        const val CONNECT_TIMEOUT = "CRAFTLESS_FABRIC_SMOKE_CONNECT_TIMEOUT_MS"
        const val JOIN_TIMEOUT = "CRAFTLESS_OFFICIAL_SMOKE_JOIN_TIMEOUT_MS"
        const val STARTUP_SETTLE = "CRAFTLESS_FABRIC_SMOKE_STARTUP_SETTLE_MS"
        const val HOLD_AFTER_CHAT = "CRAFTLESS_OFFICIAL_SMOKE_HOLD_MS"
        const val DEFAULT_CHAT_MESSAGE = "hello from Craftless Fabric smoke"

        /**
         * Returns null when this process is not a standalone official-lane smoke run, so the
         * caller keeps the daemon attach path untouched.
         */
        fun fromEnvironment(env: Map<String, String> = System.getenv()): OfficialFabricClientSmokeConfig? {
            val gateEnabled = env.isEnabled(SMOKE_GATE) || env.isEnabled(OFFICIAL_SMOKE_GATE)
            if (!gateEnabled) {
                return null
            }
            val host = env[HOST]?.trim().orEmpty()
            val port = env[PORT]?.trim().orEmpty()
            if (host.isEmpty() || port.isEmpty()) {
                return null
            }
            return OfficialFabricClientSmokeConfig(
                target = ConnectionTarget(host, port.toIntStrict(PORT)),
                chatMessage =
                    env[EXPECT_CHAT_MESSAGE]?.takeIf { it.isNotBlank() }
                        ?: env[CHAT_MESSAGE]?.takeIf { it.isNotBlank() }
                        ?: DEFAULT_CHAT_MESSAGE,
                expectDisconnect = env.isEnabled(EXPECT_DISCONNECT),
                connectTimeout = env.durationOr(CONNECT_TIMEOUT, 120_000.milliseconds),
                joinTimeout = env.durationOr(JOIN_TIMEOUT, 180_000.milliseconds),
                startupSettleDelay = env.durationOr(STARTUP_SETTLE, 3_000.milliseconds),
                holdAfterChat = env.durationOr(HOLD_AFTER_CHAT, 0.milliseconds),
                artifactsDir = env[ARTIFACTS_DIR]?.takeIf { it.isNotBlank() }?.let(Path::of),
            )
        }

        private fun String.toIntStrict(name: String): Int = toIntOrNull() ?: error("$name must be an integer")

        private fun Map<String, String>.durationOr(
            name: String,
            fallback: Duration,
        ): Duration {
            val value = this[name]?.takeIf { it.isNotBlank() } ?: return fallback
            val millis = value.toLongOrNull() ?: error("$name must be a long integer")
            return millis.milliseconds
        }

        private fun Map<String, String>.isEnabled(name: String): Boolean = this[name] == "1" || this[name].equals("true", ignoreCase = true)
    }
}
