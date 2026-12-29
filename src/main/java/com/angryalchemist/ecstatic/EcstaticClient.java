package com.angryalchemist.ecstatic;

import net.fabricmc.api.ClientModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class EcstaticClient implements ClientModInitializer {
    private static final Logger LOG = LoggerFactory.getLogger("ecstatic");

    @Override
    public void onInitializeClient() {
        LOG.info("Ecstatic Fabric port loaded (starter build, no LOD rendering yet)");
    }
}
