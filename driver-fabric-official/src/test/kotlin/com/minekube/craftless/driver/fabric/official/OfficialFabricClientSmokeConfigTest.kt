package com.minekube.craftless.driver.fabric.official

import com.minekube.craftless.driver.api.ConnectionTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OfficialFabricClientSmokeConfigTest {
    private fun environment(vararg entries: Pair<String, String>): Map<String, String> = mapOf(*entries)

    @Test
    fun `smoke stays inert without a smoke gate`() {
        val config =
            OfficialFabricClientSmokeConfig.fromEnvironment(
                environment(
                    "CRAFTLESS_SMOKE_SERVER_HOST" to "127.0.0.1",
                    "CRAFTLESS_SMOKE_SERVER_PORT" to "25565",
                ),
            )

        assertNull(config)
    }

    @Test
    fun `smoke stays inert without a target so daemon runs are untouched`() {
        assertNull(
            OfficialFabricClientSmokeConfig.fromEnvironment(
                environment("CRAFTLESS_FABRIC_CLIENT_SMOKE" to "1"),
            ),
        )
        assertNull(
            OfficialFabricClientSmokeConfig.fromEnvironment(
                environment(
                    "CRAFTLESS_FABRIC_CLIENT_SMOKE" to "1",
                    "CRAFTLESS_SMOKE_SERVER_HOST" to "127.0.0.1",
                ),
            ),
        )
        assertNull(
            OfficialFabricClientSmokeConfig.fromEnvironment(
                environment(
                    "CRAFTLESS_FABRIC_CLIENT_SMOKE" to "1",
                    "CRAFTLESS_SMOKE_SERVER_PORT" to "25565",
                ),
            ),
        )
    }

    @Test
    fun `smoke reads the harness target and shared chat contract`() {
        val config =
            OfficialFabricClientSmokeConfig.fromEnvironment(
                environment(
                    "CRAFTLESS_FABRIC_CLIENT_SMOKE" to "1",
                    "CRAFTLESS_SMOKE_SERVER_HOST" to "127.0.0.1",
                    "CRAFTLESS_SMOKE_SERVER_PORT" to "41234",
                    "CRAFTLESS_SMOKE_EXPECT_CHAT_MESSAGE" to "vialite subprocess newer-client-older-backend",
                    "CRAFTLESS_SMOKE_EXPECT_DISCONNECT" to "1",
                    "CRAFTLESS_SMOKE_ARTIFACTS_DIR" to "/tmp/craftless-official-smoke",
                ),
            )

        val parsed = config ?: error("expected a standalone official client smoke config")
        assertEquals("127.0.0.1", parsed.target.host)
        assertEquals(41234, parsed.target.port)
        assertEquals("vialite subprocess newer-client-older-backend", parsed.chatMessage)
        assertTrue(parsed.expectDisconnect)
        assertEquals("/tmp/craftless-official-smoke", parsed.artifactsDir.toString())
        assertEquals(120_000, parsed.connectTimeout.inWholeMilliseconds)
        assertEquals(180_000, parsed.joinTimeout.inWholeMilliseconds)
        assertEquals(3_000, parsed.startupSettleDelay.inWholeMilliseconds)
        assertEquals(0, parsed.holdAfterChat.inWholeMilliseconds)
    }

    @Test
    fun `smoke falls back to the fabric chat message and honours overrides`() {
        val config =
            OfficialFabricClientSmokeConfig.fromEnvironment(
                environment(
                    "CRAFTLESS_OFFICIAL_CLIENT_SMOKE" to "true",
                    "CRAFTLESS_SMOKE_SERVER_HOST" to "localhost",
                    "CRAFTLESS_SMOKE_SERVER_PORT" to "25565",
                    "CRAFTLESS_FABRIC_SMOKE_CHAT_MESSAGE" to "hello from the official lane",
                    "CRAFTLESS_FABRIC_SMOKE_CONNECT_TIMEOUT_MS" to "45000",
                    "CRAFTLESS_OFFICIAL_SMOKE_JOIN_TIMEOUT_MS" to "90000",
                    "CRAFTLESS_FABRIC_SMOKE_STARTUP_SETTLE_MS" to "500",
                    "CRAFTLESS_OFFICIAL_SMOKE_HOLD_MS" to "1500",
                ),
            )

        val parsed = config ?: error("expected a standalone official client smoke config")
        assertEquals("hello from the official lane", parsed.chatMessage)
        assertEquals(45_000, parsed.connectTimeout.inWholeMilliseconds)
        assertEquals(90_000, parsed.joinTimeout.inWholeMilliseconds)
        assertEquals(500, parsed.startupSettleDelay.inWholeMilliseconds)
        assertEquals(1_500, parsed.holdAfterChat.inWholeMilliseconds)
        assertEquals(false, parsed.expectDisconnect)
        assertNull(parsed.artifactsDir)
    }

    @Test
    fun `smoke rejects a non numeric port`() {
        assertFailsWith<IllegalStateException> {
            OfficialFabricClientSmokeConfig.fromEnvironment(
                environment(
                    "CRAFTLESS_FABRIC_CLIENT_SMOKE" to "1",
                    "CRAFTLESS_SMOKE_SERVER_HOST" to "127.0.0.1",
                    "CRAFTLESS_SMOKE_SERVER_PORT" to "not-a-port",
                ),
            )
        }
    }

    @Test
    fun `smoke rejects an out of range port`() {
        assertFailsWith<IllegalArgumentException> {
            OfficialFabricClientSmokeConfig(
                target = ConnectionTarget("127.0.0.1", 70000),
                chatMessage = "hello",
                expectDisconnect = true,
            )
        }
    }
}
