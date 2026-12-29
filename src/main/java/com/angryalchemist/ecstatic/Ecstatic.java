package com.angryalchemist.ecstatic;

import com.angryalchemist.ecstatic.lod.RegionLodCoordinator;
import com.angryalchemist.ecstatic.lod.RingConfig;
import com.angryalchemist.ecstatic.platform.Services;
import com.angryalchemist.ecstatic.render.LodSettingsConfig;
import com.angryalchemist.ecstatic.sample.FixedHeightAccessor;
import com.angryalchemist.ecstatic.storage.LodStoragePaths;
import java.io.IOException;
import java.nio.file.Path;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.storage.LevelResource;

public class Ecstatic {
   private static final int LOD1_RING_WIDTH_CHUNKS = 28;
   private static final int LOD2_RING_WIDTH_CHUNKS = 20;
   private static final int LOD3_RING_WIDTH_CHUNKS = 32;
   private static final int LOD4_RING_WIDTH_CHUNKS = 64;
   private static final int LOD5_RING_WIDTH_CHUNKS = 34;
   private static final int LOD6_RING_WIDTH_CHUNKS = 104;
   private static final int RING_HYSTERESIS_CHUNKS = 4;
   private static volatile MinecraftServer startingServer;
   private static volatile RegionLodCoordinator activeCoordinator;
   private static int cachedRingDistance = -1;
   private static float cachedRingScale = Float.NaN;
   private static RingConfig cachedRingConfig;

   public static RingConfig currentRingConfig(int clientRenderDistanceChunks) {
      float scale = LodSettingsConfig.get().lodRenderDistanceScale();
      RingConfig cached = cachedRingConfig;
      if (cached != null && cachedRingDistance == clientRenderDistanceChunks && cachedRingScale == scale) {
         return cached;
      } else {
         int ring1StartChunks = RingConfig.ring1StartChunks(clientRenderDistanceChunks);
         RingConfig config = RingConfig.scaled(ring1StartChunks, 28, 20, 32, 64, 34, 104, 4, scale);
         cachedRingConfig = config;
         cachedRingDistance = clientRenderDistanceChunks;
         cachedRingScale = scale;
         return config;
      }
   }

   public static RegionLodCoordinator activeCoordinator() {
      return activeCoordinator;
   }

   public static void init() {
      Constants.LOG.info("Ecstatic initializing on {} ({})", Services.PLATFORM.getPlatformName(), Services.PLATFORM.getEnvironmentName());
   }

   public static synchronized void onServerStarted(ServerLevel overworld) {
      MinecraftServer server = overworld.getServer();
      if (startingServer == server) {
         Constants.LOG.warn("Ecstatic dynamic coordinator already starting for this server, skipping duplicate run");
      } else if (activeCoordinator != null) {
         Constants.LOG.warn("Ecstatic dynamic coordinator already running for this server, skipping duplicate run");
      } else {
         startingServer = server;
         Path worldRoot = overworld.getServer().getWorldPath(LevelResource.ROOT);
         Path storageDir = LodStoragePaths.dimensionStorageDir(worldRoot, overworld.dimension());
         int workerThreadCount = LodSettingsConfig.get().workerThreadCount();
         ChunkGenerator generator = overworld.getChunkSource().getGenerator();
         RandomState randomState = overworld.getChunkSource().randomState();
         Registry<Biome> biomeRegistry = overworld.registryAccess().lookupOrThrow(Registries.BIOME);
         LevelHeightAccessor heightAccessor = new FixedHeightAccessor(overworld.getMinY(), (overworld.getMaxY() + 1));
         Thread startupThread = new Thread(
            () -> {
               RegionLodCoordinator coordinator = null;

               try {
                  coordinator = new RegionLodCoordinator(
                     generator, randomState, biomeRegistry, heightAccessor, worldRoot, storageDir, 28, 20, 32, 64, 34, 104, 4, workerThreadCount
                  );
               } catch (IOException var12) {
                  Constants.LOG.error("Ecstatic failed to start the dynamic region coordinator", var12);
               }

               RegionLodCoordinator discarded = null;
               synchronized (Ecstatic.class) {
                  if (coordinator != null && startingServer == server && activeCoordinator == null) {
                     activeCoordinator = coordinator;
                  } else {
                     discarded = coordinator;
                  }

                  if (startingServer == server) {
                     startingServer = null;
                  }
               }

               if (discarded != null) {
                  discarded.shutdown();
               }
            },
            "Ecstatic-CoordinatorStartup"
         );
         startupThread.setDaemon(true);
         startupThread.start();
      }
   }

   public static void onServerStopping(MinecraftServer server) {
      RegionLodCoordinator coordinator;
      synchronized (Ecstatic.class) {
         startingServer = null;
         coordinator = activeCoordinator;
         activeCoordinator = null;
      }

      if (coordinator != null) {
         coordinator.shutdown();
      }
   }
}
