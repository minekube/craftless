package com.minekube.craftless.driver.fabric.official

import com.minekube.craftless.driver.fabric.attach.FabricDriverSelfAttach
import com.minekube.craftless.driver.runtime.BackendDriverSession
import net.fabricmc.api.ClientModInitializer

class CraftlessFabricOfficialEntrypoint : ClientModInitializer {
    override fun onInitializeClient() {
        MinecraftOfficialFabricEventSources.register()
        if (OfficialFabricClientSmoke.startFromEnvironment()) {
            // A standalone smoke owns the client lifecycle and has no daemon to attach to.
            return
        }
        val backend = OfficialFabricDriverBackend()
        FabricDriverSelfAttach.startFromEnvironment(
            sessionFactory = { clientId ->
                BackendDriverSession(clientId = clientId, backend = backend)
            },
        )
    }
}
