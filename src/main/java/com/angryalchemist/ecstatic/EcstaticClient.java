package com.angryalchemist.ecstatic;

import com.angryalchemist.ecstatic.render.SimpleLodRenderer;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

public final class EcstaticClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        Ecstatic.init();
        ServerLifecycleEvents.SERVER_STARTED.register(server -> Ecstatic.onServerStarted(server.overworld()));
        ServerLifecycleEvents.SERVER_STOPPING.register(Ecstatic::onServerStopping);
        WorldRenderEvents.START_MAIN.register(context -> SimpleLodRenderer.render());
    }
}
