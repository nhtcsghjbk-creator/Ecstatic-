package com.angryalchemist.ecstatic.render;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.util.random.SimpleWeightedRandomList;
import net.minecraft.util.random.WeightedEntry.Wrapper;
import net.minecraft.util.valueproviders.BiasedToBottomInt;
import net.minecraft.util.valueproviders.IntProvider;
import net.minecraft.util.valueproviders.UniformInt;
import net.minecraft.util.valueproviders.WeightedListInt;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.WeightedPlacedFeature;
import net.minecraft.world.level.levelgen.feature.configurations.RandomFeatureConfiguration;
import net.minecraft.world.level.levelgen.placement.CountPlacement;
import net.minecraft.world.level.levelgen.placement.NoiseBasedCountPlacement;
import net.minecraft.world.level.levelgen.placement.NoiseThresholdCountPlacement;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.placement.PlacementModifier;
import net.minecraft.world.level.levelgen.placement.RarityFilter;

public final class TreeDensityEstimator {
   private static final float BLOCKS_PER_CHUNK_AREA = 256.0F;
   private static final int COUNT_SAMPLES = 1024;
   private static final Field COUNT_PLACEMENT_COUNT_FIELD = resolveField(CountPlacement.class, "count");
   private static final Field WEIGHTED_LIST_DISTRIBUTION_FIELD = resolveField(WeightedListInt.class, "distribution");
   private static final Field RARITY_FILTER_CHANCE_FIELD = resolveField(RarityFilter.class, "chance");
   private static final Field NOISE_BASED_RATIO_FIELD = resolveField(NoiseBasedCountPlacement.class, "noiseToCountRatio");
   private static final Field NOISE_BASED_FACTOR_FIELD = resolveField(NoiseBasedCountPlacement.class, "noiseFactor");
   private static final Field NOISE_BASED_OFFSET_FIELD = resolveField(NoiseBasedCountPlacement.class, "noiseOffset");
   private static final Field NOISE_THRESHOLD_LEVEL_FIELD = resolveField(NoiseThresholdCountPlacement.class, "noiseLevel");
   private static final Field NOISE_THRESHOLD_BELOW_FIELD = resolveField(NoiseThresholdCountPlacement.class, "belowNoise");
   private static final Field NOISE_THRESHOLD_ABOVE_FIELD = resolveField(NoiseThresholdCountPlacement.class, "aboveNoise");
   private static final Map<Biome, TreeDensityEstimator.BiomeTreeData> biomeDataCache = new ConcurrentHashMap<>();

   private TreeDensityEstimator() {
   }

   public static void clearCaches() {
      biomeDataCache.clear();
   }

   public static float densityPerBlockArea(Registry<Biome> biomeRegistry, int biomeRawId, int blockX, int blockZ) {
      if (biomeRegistry == null) {
         return 0.0F;
      } else {
         Biome biome = (Biome)biomeRegistry.byId(biomeRawId);
         if (biome == null) {
            return 0.0F;
         } else {
            TreeDensityEstimator.BiomeTreeData data = biomeDataCache.computeIfAbsent(biome, TreeDensityEstimator::estimate);
            float expectedTreesPerChunk = 0.0F;

            for (TreeDensityEstimator.TreeFeatureData feature : data.features()) {
               float noise = feature.noiseCount() == null ? 1.0F : feature.noiseCount().expectedCount(blockX, blockZ);
               expectedTreesPerChunk += feature.expectedPlacements() * feature.treeProbability() * noise;
            }

            return Mth.clamp(expectedTreesPerChunk / 256.0F, 0.0F, 1.0F);
         }
      }
   }

   public static float expectedPlacementsPerChunk(PlacedFeature placedFeature, int blockX, int blockZ) {
      TreeDensityEstimator.PlacementExpectation expectation = computeExpectation(placedFeature);
      float noise = expectation.noiseCount() == null ? 1.0F : expectation.noiseCount().expectedCount(blockX, blockZ);
      return Math.max(0.0F, expectation.baseExpected() * noise);
   }

   public static float treeProbability(ConfiguredFeature<?, ?> configured) {
      if (configured.feature() == Feature.RANDOM_SELECTOR && configured.config() instanceof RandomFeatureConfiguration random) {
         float remaining = 1.0F;
         float probability = 0.0F;

         for (WeightedPlacedFeature weighted : random.features) {
            float branchChance = remaining * weighted.chance;
            probability += branchChance * treeProbability((ConfiguredFeature<?, ?>)((PlacedFeature)weighted.feature.value()).feature().value());
            remaining *= 1.0F - weighted.chance;
         }

         return probability + remaining * treeProbability((ConfiguredFeature<?, ?>)((PlacedFeature)random.defaultFeature.value()).feature().value());
      } else {
         return containsTreeLike(configured) ? 1.0F : 0.0F;
      }
   }

   public static boolean containsTreeLike(ConfiguredFeature<?, ?> configured) {
      return configured.getFeatures().anyMatch(feature -> isTreeLike(feature.feature()));
   }

   private static boolean isTreeLike(Feature<?> feature) {
      return feature == Feature.TREE || feature == Feature.HUGE_BROWN_MUSHROOM || feature == Feature.HUGE_RED_MUSHROOM;
   }

   private static TreeDensityEstimator.BiomeTreeData estimate(Biome biome) {
      List<TreeDensityEstimator.TreeFeatureData> features = new ArrayList<>();

      for (HolderSet<PlacedFeature> step : biome.getGenerationSettings().features()) {
         for (Holder<PlacedFeature> holder : step) {
            PlacedFeature placed = (PlacedFeature)holder.value();
            ConfiguredFeature<?, ?> top = (ConfiguredFeature<?, ?>)placed.feature().value();
            float probability = treeProbability(top);
            if (!(probability <= 0.0F)) {
               TreeDensityEstimator.PlacementExpectation expectation = computeExpectation(placed);
               if (!(expectation.baseExpected() <= 0.0F)) {
                  features.add(new TreeDensityEstimator.TreeFeatureData(expectation.baseExpected(), probability, expectation.noiseCount()));
               }
            }
         }
      }

      return new TreeDensityEstimator.BiomeTreeData(List.copyOf(features));
   }

   private static TreeDensityEstimator.PlacementExpectation computeExpectation(PlacedFeature placedFeature) {
      float baseExpected = 1.0F;
      TreeDensityEstimator.NoiseCount noiseCount = null;

      for (PlacementModifier modifier : placedFeature.placement()) {
         if (COUNT_PLACEMENT_COUNT_FIELD != null && modifier instanceof CountPlacement) {
            try {
               IntProvider provider = (IntProvider)COUNT_PLACEMENT_COUNT_FIELD.get(modifier);
               baseExpected *= expectedIntProvider(provider);
            } catch (ClassCastException | ReflectiveOperationException var6) {
            }
         } else if (RARITY_FILTER_CHANCE_FIELD != null && modifier instanceof RarityFilter) {
            try {
               int chance = (Integer)RARITY_FILTER_CHANCE_FIELD.get(modifier);
               if (chance > 0) {
                  baseExpected /= chance;
               }
            } catch (ClassCastException | ReflectiveOperationException var7) {
            }
         } else if (modifier instanceof NoiseBasedCountPlacement) {
            TreeDensityEstimator.NoiseCount count = noiseBasedCount(modifier);
            noiseCount = combine(noiseCount, count);
         } else if (modifier instanceof NoiseThresholdCountPlacement) {
            TreeDensityEstimator.NoiseCount count = noiseThresholdCount(modifier);
            noiseCount = combine(noiseCount, count);
         }
      }

      return new TreeDensityEstimator.PlacementExpectation(baseExpected, noiseCount);
   }

   private static TreeDensityEstimator.NoiseCount combine(TreeDensityEstimator.NoiseCount first, TreeDensityEstimator.NoiseCount second) {
      if (first == null) {
         return second;
      } else {
         return second == null ? first : (blockX, blockZ) -> first.expectedCount(blockX, blockZ) * second.expectedCount(blockX, blockZ);
      }
   }

   private static float expectedIntProvider(IntProvider provider) {
      int min = provider.getMinValue();
      int max = provider.getMaxValue();
      if (min == max) {
         return min;
      } else if (provider instanceof UniformInt) {
         return (min + max) / 2.0F;
      } else if (provider instanceof BiasedToBottomInt) {
         return min + (max - min) / 4.0F;
      } else {
         if (provider instanceof WeightedListInt && WEIGHTED_LIST_DISTRIBUTION_FIELD != null) {
            try {
               SimpleWeightedRandomList<IntProvider> distribution = (SimpleWeightedRandomList<IntProvider>)WEIGHTED_LIST_DISTRIBUTION_FIELD.get(provider);
               float weightedSum = 0.0F;
               int totalWeight = 0;

               for (Wrapper<IntProvider> wrapper : distribution.unwrap()) {
                  int weight = wrapper.weight().asInt();
                  weightedSum += expectedIntProvider((IntProvider)wrapper.data()) * weight;
                  totalWeight += weight;
               }

               if (totalWeight > 0) {
                  return weightedSum / totalWeight;
               }
            } catch (ClassCastException | ReflectiveOperationException var9) {
            }
         }

         RandomSource random = RandomSource.create(0L);
         long sum = 0L;

         for (int i = 0; i < 1024; i++) {
            sum += provider.sample(random);
         }

         return (float)sum / 1024.0F;
      }
   }

   private static TreeDensityEstimator.NoiseCount noiseBasedCount(PlacementModifier modifier) {
      if (NOISE_BASED_RATIO_FIELD != null && NOISE_BASED_FACTOR_FIELD != null && NOISE_BASED_OFFSET_FIELD != null) {
         try {
            int ratio = (Integer)NOISE_BASED_RATIO_FIELD.get(modifier);
            double factor = (Double)NOISE_BASED_FACTOR_FIELD.get(modifier);
            double offset = (Double)NOISE_BASED_OFFSET_FIELD.get(modifier);
            return (blockX, blockZ) -> {
               double noise = Biome.BIOME_INFO_NOISE.getValue(blockX / factor, blockZ / factor, false);
               return (float)Math.ceil((noise + offset) * ratio);
            };
         } catch (ClassCastException | ReflectiveOperationException var6) {
            return null;
         }
      } else {
         return null;
      }
   }

   private static TreeDensityEstimator.NoiseCount noiseThresholdCount(PlacementModifier modifier) {
      if (NOISE_THRESHOLD_LEVEL_FIELD != null && NOISE_THRESHOLD_BELOW_FIELD != null && NOISE_THRESHOLD_ABOVE_FIELD != null) {
         try {
            double level = (Double)NOISE_THRESHOLD_LEVEL_FIELD.get(modifier);
            int below = (Integer)NOISE_THRESHOLD_BELOW_FIELD.get(modifier);
            int above = (Integer)NOISE_THRESHOLD_ABOVE_FIELD.get(modifier);
            return (blockX, blockZ) -> {
               double noise = Biome.BIOME_INFO_NOISE.getValue(blockX / 200.0, blockZ / 200.0, false);
               return noise < level ? below : above;
            };
         } catch (ClassCastException | ReflectiveOperationException var5) {
            return null;
         }
      } else {
         return null;
      }
   }

   private static Field resolveField(Class<?> owner, String name) {
      try {
         Field field = owner.getDeclaredField(name);
         field.setAccessible(true);
         return field;
      } catch (SecurityException | ReflectiveOperationException var3) {
         return null;
      }
   }

   private record BiomeTreeData(List<TreeDensityEstimator.TreeFeatureData> features) {
   }

   @FunctionalInterface
   private interface NoiseCount {
      float expectedCount(int var1, int var2);
   }

   private record PlacementExpectation(float baseExpected, TreeDensityEstimator.NoiseCount noiseCount) {
   }

   private record TreeFeatureData(float expectedPlacements, float treeProbability, TreeDensityEstimator.NoiseCount noiseCount) {
   }
}
