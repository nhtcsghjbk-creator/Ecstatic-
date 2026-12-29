package com.angryalchemist.ecstatic.sample;

import com.angryalchemist.ecstatic.Constants;
import com.angryalchemist.ecstatic.render.TreeDensityEstimator;
import com.angryalchemist.ecstatic.render.TreeStyle;
import com.angryalchemist.ecstatic.storage.SavedChunkAccess;
import com.angryalchemist.ecstatic.storage.SurfaceKind;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.BiomeSpecialEffects.GrassColorModifier;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.SurfaceSystem;
import net.minecraft.world.level.levelgen.DensityFunction.SinglePointContext;

public final class SurfaceSampler {
   private static final int MARCH_STEP = 8;
   public static final int NO_HEIGHT_HINT = Integer.MIN_VALUE;
   private static final int FLOATING_OUTLIER_THRESHOLD_BLOCKS = 24;
   private static final int GRASS_COLOR_BLEND_RADIUS = 1;
   private static final Map<Biome, Integer> constantGrassColorCache = new ConcurrentHashMap<>();
   private static final Method SURFACE_SYSTEM_GET_BAND = resolveGetBandMethod();
   private static final Set<Identifier> BADLANDS_BIOMES = Set.of(
      Biomes.BADLANDS.identifier(), Biomes.ERODED_BADLANDS.identifier(), Biomes.WOODED_BADLANDS.identifier()
   );

   private SurfaceSampler() {
   }

   public static void clearCaches() {
      constantGrassColorCache.clear();
      TreeDensityEstimator.clearCaches();
      TreeStyle.clearCaches();
   }

   private static Method resolveGetBandMethod() {
      try {
         for (Method method : SurfaceSystem.class.getDeclaredMethods()) {
            if (method.getReturnType() == BlockState.class) {
               Class<?>[] params = method.getParameterTypes();
               if (params.length == 3 && params[0] == int.class && params[1] == int.class && params[2] == int.class) {
                  method.trySetAccessible();
                  return method;
               }
            }
         }
      } catch (Exception var5) {
         Constants.LOG.warn("Ecstatic: Exception while scanning SurfaceSystem methods", var5);
      }

      Constants.LOG.warn("Ecstatic: Could not resolve SurfaceSystem#getBand via reflection; badlands terrain will fall back to plain sampled grass color");
      return null;
   }

   public static SurfaceSample sample(ServerLevel level, int blockX, int blockZ) {
      ChunkGenerator generator = level.getChunkSource().getGenerator();
      RandomState randomState = level.getChunkSource().randomState();
      Registry<Biome> biomeRegistry = level.registryAccess().lookupOrThrow(Registries.BIOME);
      return sample(generator, randomState, biomeRegistry, level, blockX, blockZ, Integer.MIN_VALUE, null);
   }

   public static SurfaceSample sample(
      ChunkGenerator generator, RandomState randomState, Registry<Biome> biomeRegistry, LevelHeightAccessor heightAccessor, int blockX, int blockZ
   ) {
      return sample(generator, randomState, biomeRegistry, heightAccessor, blockX, blockZ, Integer.MIN_VALUE, null);
   }

   public static SurfaceSample sample(
      ChunkGenerator generator,
      RandomState randomState,
      Registry<Biome> biomeRegistry,
      LevelHeightAccessor heightAccessor,
      int blockX,
      int blockZ,
      int expectedHeightHint
   ) {
      return sample(generator, randomState, biomeRegistry, heightAccessor, blockX, blockZ, expectedHeightHint, null);
   }

   public static SurfaceSample sample(
      ChunkGenerator generator,
      RandomState randomState,
      Registry<Biome> biomeRegistry,
      LevelHeightAccessor heightAccessor,
      int blockX,
      int blockZ,
      int expectedHeightHint,
      SavedChunkAccess savedChunks
   ) {
      SavedChunkAccess.SavedColumn saved = savedChunks != null ? savedChunks.savedColumn(blockX, blockZ) : null;
      return saved != null
         ? sampleSaved(generator, randomState, biomeRegistry, blockX, blockZ, saved)
         : sampleNoise(generator, randomState, biomeRegistry, heightAccessor, blockX, blockZ, expectedHeightHint);
   }

   private static SurfaceSample sampleSaved(
      ChunkGenerator generator, RandomState randomState, Registry<Biome> biomeRegistry, int blockX, int blockZ, SavedChunkAccess.SavedColumn saved
   ) {
      int height = saved.groundY() + 1;
      Holder<Biome> biomeHolder = saved.biome();
      if (biomeHolder == null) {
         biomeHolder = generator.getBiomeSource()
            .getNoiseBiome(QuartPos.fromBlock(blockX), QuartPos.fromBlock(height), QuartPos.fromBlock(blockZ), randomState.sampler());
      }

      Biome biome = (Biome)biomeHolder.value();
      int biomeRawId = biomeRegistry.getId(biome);
      Identifier biomeKey = biomeRegistry.getKey(biome);
      int grassColor = averagedGrassColor(biome, blockX, blockZ);
      int colorRgb = SurfaceKind.colorFor(saved.surfaceKind(), saved.groundState(), grassColor, biomeKey);
      float treeDensity = TreeDensityEstimator.densityPerBlockArea(biomeRegistry, biomeRawId, blockX & -16, blockZ & -16);
      int treeStyleGroup = TreeStyle.forBiome(biomeRegistry, biomeRawId).group().ordinal();
      return new SurfaceSample(
         height, biomeRawId, colorRgb, treeDensity, saved.surfaceKind(), treeStyleGroup, saved.hasWater(), saved.frozen(), true, saved.hasTree()
      );
   }

   private static SurfaceSample sampleNoise(
      ChunkGenerator generator,
      RandomState randomState,
      Registry<Biome> biomeRegistry,
      LevelHeightAccessor heightAccessor,
      int blockX,
      int blockZ,
      int expectedHeightHint
   ) {
      DensityFunction finalDensity = randomState.router().finalDensity();
      int height = findSurfaceHeight(finalDensity, heightAccessor, blockX, blockZ, expectedHeightHint);
      BiomeSource biomeSource = generator.getBiomeSource();
      Holder<Biome> biomeHolder = biomeSource.getNoiseBiome(
         QuartPos.fromBlock(blockX), QuartPos.fromBlock(height), QuartPos.fromBlock(blockZ), randomState.sampler()
      );
      Biome biome = (Biome)biomeHolder.value();
      int biomeRawId = biomeRegistry.getId(biome);
      Identifier biomeKey = biomeRegistry.getKey(biome);
      SurfaceKind surfaceKind = SurfaceKind.heuristic(biome, biomeKey, height, blockX, blockZ);
      int grassColor = averagedGrassColor(biome, blockX, blockZ);
      int colorRgb = biomeKey != null && BADLANDS_BIOMES.contains(biomeKey) ? badlandsColor(randomState, biome, blockX, height, blockZ) : grassColor;
      float treeDensity = TreeDensityEstimator.densityPerBlockArea(biomeRegistry, biomeRawId, blockX & -16, blockZ & -16);
      int treeStyleGroup = TreeStyle.forBiome(biomeRegistry, biomeRawId).group().ordinal();
      boolean hasWater = height < 63;
      boolean frozen = hasWater && biome.coldEnoughToSnow(new BlockPos(blockX, 62, blockZ), 63);
      return new SurfaceSample(height, biomeRawId, colorRgb, treeDensity, surfaceKind, treeStyleGroup, hasWater, frozen, false, false);
   }

   private static int badlandsColor(RandomState randomState, Biome biome, int blockX, int height, int blockZ) {
      BlockState band = badlandsBand(randomState, blockX, height, blockZ);
      return band != null ? terracottaColor(band) : averagedGrassColor(biome, blockX, blockZ);
   }

   private static BlockState badlandsBand(RandomState randomState, int blockX, int blockY, int blockZ) {
      if (SURFACE_SYSTEM_GET_BAND == null) {
         return null;
      } else {
         try {
            return (BlockState)SURFACE_SYSTEM_GET_BAND.invoke(randomState.surfaceSystem(), blockX, blockY, blockZ);
         } catch (RuntimeException | ReflectiveOperationException var5) {
            return null;
         }
      }
   }

   private static int terracottaColor(BlockState band) {
      if (band.is(Blocks.ORANGE_TERRACOTTA)) {
         return 10703913;
      } else if (band.is(Blocks.YELLOW_TERRACOTTA)) {
         return 12099634;
      } else if (band.is(Blocks.BROWN_TERRACOTTA)) {
         return 5059364;
      } else if (band.is(Blocks.RED_TERRACOTTA)) {
         return 9387310;
      } else if (band.is(Blocks.WHITE_TERRACOTTA)) {
         return 13743267;
      } else {
         return band.is(Blocks.LIGHT_GRAY_TERRACOTTA) ? 10257528 : 10117462;
      }
   }

   private static int averagedGrassColor(Biome biome, int blockX, int blockZ) {
      if (biome.getSpecialEffects().getGrassColorModifier() == GrassColorModifier.NONE) {
         return constantGrassColorCache.computeIfAbsent(biome, b -> b.getGrassColor(0.0, 0.0));
      } else {
         int rSum = 0;
         int gSum = 0;
         int bSum = 0;
         int count = 0;

         for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
               int sampleColor = biome.getGrassColor(blockX + dx, blockZ + dz);
               rSum += sampleColor >> 16 & 0xFF;
               gSum += sampleColor >> 8 & 0xFF;
               bSum += sampleColor & 0xFF;
               count++;
            }
         }

         int rAvg = rSum / count;
         int gAvg = gSum / count;
         int bAvg = bSum / count;
         return rAvg << 16 | gAvg << 8 | bAvg;
      }
   }

   private static int findSurfaceHeight(DensityFunction finalDensity, LevelHeightAccessor heightAccessor, int blockX, int blockZ, int expectedHeightHint) {
      int bottom = heightAccessor.getMinY();
      int top = (heightAccessor.getMaxY() + 1) - 1;
      int start = expectedHeightHint == Integer.MIN_VALUE ? top : Mth.clamp(expectedHeightHint, bottom, top);
      if (!isSolid(finalDensity, blockX, start, blockZ)) {
         int highNonSolid = start;
         int limit = Math.min(top, start + 24);

         for (int y = start + 8; y <= limit; y += 8) {
            if (isSolid(finalDensity, blockX, y, blockZ)) {
               return binaryRefine(finalDensity, blockX, blockZ, highNonSolid, y) + 1;
            }

            highNonSolid = y;
         }

         highNonSolid = start;

         for (int var15 = start - 8; var15 >= bottom; var15 -= 8) {
            if (isSolid(finalDensity, blockX, var15, blockZ)) {
               return binaryRefine(finalDensity, blockX, blockZ, highNonSolid, var15) + 1;
            }

            highNonSolid = var15;
         }

         return bottom;
      } else {
         int lowSolid = start;
         int highNonSolid = top + 1;

         for (int y = start + 8; y <= top; y += 8) {
            if (!isSolid(finalDensity, blockX, y, blockZ)) {
               highNonSolid = y;
               break;
            }

            lowSolid = y;
         }

         return highNonSolid == top + 1 ? top + 1 : binaryRefine(finalDensity, blockX, blockZ, highNonSolid, lowSolid) + 1;
      }
   }

   private static int binaryRefine(DensityFunction finalDensity, int blockX, int blockZ, int highNonSolidY, int lowSolidY) {
      while (highNonSolidY - lowSolidY > 1) {
         int mid = highNonSolidY + lowSolidY >>> 1;
         if (isSolid(finalDensity, blockX, mid, blockZ)) {
            lowSolidY = mid;
         } else {
            highNonSolidY = mid;
         }
      }

      return lowSolidY;
   }

   private static boolean isSolid(DensityFunction finalDensity, int blockX, int blockY, int blockZ) {
      return finalDensity.compute(new SinglePointContext(blockX, blockY, blockZ)) > 0.0;
   }
}
