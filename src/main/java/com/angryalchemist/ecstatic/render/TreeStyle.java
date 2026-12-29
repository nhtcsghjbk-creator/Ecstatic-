package com.angryalchemist.ecstatic.render;

import java.util.HashMap;
import java.util.Map;
import java.util.Map.Entry;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.WeightedPlacedFeature;
import net.minecraft.world.level.levelgen.feature.configurations.HugeMushroomFeatureConfiguration;
import net.minecraft.world.level.levelgen.feature.configurations.RandomFeatureConfiguration;
import net.minecraft.world.level.levelgen.feature.configurations.TreeConfiguration;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;

public final class TreeStyle {
   final TreeStyle.Group group;
   final int trunkColor;
   final int foliageColor;
   final float trunkHeight;
   final float canopyHeight;
   final float canopyRadius;
   final TreeStyle.CanopyShape shape;
   private final BlockState trunkBlockState;
   private final BlockState foliageBlockState;
   private SurfaceMaterial.Sprite trunkSprite;
   private SurfaceMaterial.Sprite foliageSprite;
   private static final Map<Biome, TreeStyle> biomeStyleCache = new ConcurrentHashMap<>();
   private static final Map<String, TreeStyle> customStyleCache = new ConcurrentHashMap<>();
   private static final TreeStyle DEFAULT = new TreeStyle(
      TreeStyle.Group.DEFAULT,
      4861719,
      6985529,
      6.0F,
      4.0F,
      2.5F,
      TreeStyle.CanopyShape.ROUND,
      Blocks.OAK_LOG.defaultBlockState(),
      Blocks.OAK_LEAVES.defaultBlockState()
   );
   private static final TreeStyle CONIFER = new TreeStyle(
      TreeStyle.Group.CONIFER,
      3877404,
      6127969,
      6.0F,
      6.5F,
      2.9F,
      TreeStyle.CanopyShape.CONICAL,
      Blocks.SPRUCE_LOG.defaultBlockState(),
      Blocks.SPRUCE_LEAVES.defaultBlockState()
   );
   private static final TreeStyle BIRCH = new TreeStyle(
      TreeStyle.Group.BIRCH,
      11778739,
      9219676,
      5.5F,
      4.0F,
      3.1F,
      TreeStyle.CanopyShape.ROUND,
      Blocks.BIRCH_LOG.defaultBlockState(),
      Blocks.BIRCH_LEAVES.defaultBlockState()
   );
   private static final TreeStyle JUNGLE = new TreeStyle(
      TreeStyle.Group.JUNGLE,
      4862745,
      5220410,
      8.0F,
      6.0F,
      4.4F,
      TreeStyle.CanopyShape.ROUND,
      Blocks.JUNGLE_LOG.defaultBlockState(),
      Blocks.JUNGLE_LEAVES.defaultBlockState()
   );
   private static final TreeStyle SAVANNA = new TreeStyle(
      TreeStyle.Group.SAVANNA,
      6048302,
      10391114,
      6.5F,
      2.2F,
      4.7F,
      TreeStyle.CanopyShape.FLAT_TOP,
      Blocks.ACACIA_LOG.defaultBlockState(),
      Blocks.ACACIA_LEAVES.defaultBlockState()
   );
   private static final TreeStyle DARK_FOREST = new TreeStyle(
      TreeStyle.Group.DARK_FOREST,
      3811352,
      5208634,
      6.0F,
      5.5F,
      4.7F,
      TreeStyle.CanopyShape.ROUND,
      Blocks.DARK_OAK_LOG.defaultBlockState(),
      Blocks.DARK_OAK_LEAVES.defaultBlockState()
   );
   private static final TreeStyle SWAMP = new TreeStyle(
      TreeStyle.Group.SWAMP,
      4865322,
      6057538,
      5.0F,
      4.0F,
      3.8F,
      TreeStyle.CanopyShape.ROUND,
      Blocks.OAK_LOG.defaultBlockState(),
      Blocks.OAK_LEAVES.defaultBlockState()
   );
   private static final TreeStyle CHERRY = new TreeStyle(
      TreeStyle.Group.CHERRY,
      6046776,
      15180996,
      4.5F,
      4.0F,
      3.5F,
      TreeStyle.CanopyShape.ROUND,
      Blocks.CHERRY_LOG.defaultBlockState(),
      Blocks.CHERRY_LEAVES.defaultBlockState()
   );
   private static final TreeStyle BEACH = new TreeStyle(
      TreeStyle.Group.BEACH,
      9073493,
      12757352,
      3.5F,
      3.0F,
      2.6F,
      TreeStyle.CanopyShape.FLAT_TOP,
      Blocks.OAK_LOG.defaultBlockState(),
      Blocks.OAK_LEAVES.defaultBlockState()
   );
   private static final TreeStyle MANGROVE = new TreeStyle(
      TreeStyle.Group.MANGROVE,
      5917242,
      5143098,
      5.0F,
      4.0F,
      3.5F,
      TreeStyle.CanopyShape.ROUND,
      Blocks.MANGROVE_LOG.defaultBlockState(),
      Blocks.MANGROVE_LEAVES.defaultBlockState()
   );

   private TreeStyle(
      TreeStyle.Group group,
      int trunkColor,
      int foliageColor,
      float trunkHeight,
      float canopyHeight,
      float canopyRadius,
      TreeStyle.CanopyShape shape,
      BlockState trunkBlockState,
      BlockState foliageBlockState
   ) {
      this.group = group;
      this.trunkColor = trunkColor;
      this.foliageColor = foliageColor;
      this.trunkHeight = trunkHeight;
      this.canopyHeight = canopyHeight;
      this.canopyRadius = canopyRadius;
      this.shape = shape;
      this.trunkBlockState = trunkBlockState;
      this.foliageBlockState = foliageBlockState;
   }

   public TreeStyle.Group group() {
      return this.group;
   }

   SurfaceMaterial.Sprite trunkSprite() {
      if (this.trunkSprite == null) {
         this.trunkSprite = SurfaceMaterial.resolveSprite(this.trunkBlockState, Direction.NORTH);
      }

      return this.trunkSprite;
   }

   SurfaceMaterial.Sprite foliageSprite() {
      if (this.foliageSprite == null) {
         this.foliageSprite = SurfaceMaterial.resolveSprite(this.foliageBlockState, Direction.NORTH);
      }

      return this.foliageSprite;
   }

   public static void clearCaches() {
      biomeStyleCache.clear();
      customStyleCache.clear();
   }

   public static TreeStyle forBiome(Registry<Biome> biomeRegistry, int biomeRawId) {
      if (biomeRegistry == null) {
         return DEFAULT;
      } else {
         Biome biome = (Biome)biomeRegistry.byId(biomeRawId);
         return biome == null ? DEFAULT : biomeStyleCache.computeIfAbsent(biome, b -> resolveBiomeStyle(biomeRegistry, b));
      }
   }

   private static TreeStyle resolveBiomeStyle(Registry<Biome> biomeRegistry, Biome biome) {
      Identifier biomeKey = biomeRegistry.getKey(biome);
      Map<TreeStyle, Float> weights = new HashMap<>();

      for (HolderSet<PlacedFeature> step : biome.getGenerationSettings().features()) {
         for (Holder<PlacedFeature> holder : step) {
            PlacedFeature placed = (PlacedFeature)holder.value();
            ConfiguredFeature<?, ?> top = (ConfiguredFeature<?, ?>)placed.feature().value();
            if (TreeDensityEstimator.containsTreeLike(top)) {
               float expected = TreeDensityEstimator.expectedPlacementsPerChunk(placed, 0, 0);
               if (!(expected <= 0.0F)) {
                  collectStyles(top, expected, weights, biomeKey);
               }
            }
         }
      }

      TreeStyle best = DEFAULT;
      float bestWeight = 0.0F;

      for (Entry<TreeStyle, Float> entry : weights.entrySet()) {
         if (entry.getValue() > bestWeight) {
            bestWeight = entry.getValue();
            best = entry.getKey();
         }
      }

      return best;
   }

   private static void collectStyles(ConfiguredFeature<?, ?> configured, float weight, Map<TreeStyle, Float> weights, Identifier biomeKey) {
      if (configured.feature() == Feature.RANDOM_SELECTOR && configured.config() instanceof RandomFeatureConfiguration random) {
         float remaining = 1.0F;

         for (WeightedPlacedFeature weighted : random.features) {
            float branchChance = remaining * weighted.chance;

            for (ConfiguredFeature<?, ?> nested : ((PlacedFeature)weighted.feature.value()).getFeatures().toList()) {
               collectStyles(nested, weight * branchChance, weights, biomeKey);
            }

            remaining *= 1.0F - weighted.chance;
         }

         for (ConfiguredFeature<?, ?> nested : ((PlacedFeature)random.defaultFeature.value()).getFeatures().toList()) {
            collectStyles(nested, weight * remaining, weights, biomeKey);
         }
      } else if (configured.feature() == Feature.TREE && configured.config() instanceof TreeConfiguration tree) {
         BlockState trunk = tree.trunkProvider.getState(RandomSource.create(0L), BlockPos.ZERO);
         BlockState foliage = tree.foliageProvider.getState(RandomSource.create(0L), BlockPos.ZERO);
         weights.merge(fromBlocks(trunk, foliage, biomeKey), weight, Float::sum);
      } else if ((configured.feature() == Feature.HUGE_BROWN_MUSHROOM || configured.feature() == Feature.HUGE_RED_MUSHROOM)
         && configured.config() instanceof HugeMushroomFeatureConfiguration mushroom) {
         BlockState stem = mushroom.stemProvider.getState(RandomSource.create(0L), BlockPos.ZERO);
         BlockState cap = mushroom.capProvider.getState(RandomSource.create(0L), BlockPos.ZERO);
         weights.merge(fromBlocks(stem, cap, biomeKey), weight, Float::sum);
      } else {
         if (configured.feature() == Feature.SIMPLE_RANDOM_SELECTOR || configured.feature() == Feature.RANDOM_BOOLEAN_SELECTOR) {
            for (ConfiguredFeature<?, ?> nested : configured.config().getFeatures().toList()) {
               collectStyles(nested, weight, weights, biomeKey);
            }
         }
      }
   }

   public static TreeStyle fromBlocks(BlockState trunk, BlockState foliage, Identifier biomeKey) {
      if (trunk == null) {
         return DEFAULT;
      } else if (trunk.is(Blocks.SPRUCE_LOG)) {
         return CONIFER;
      } else if (trunk.is(Blocks.BIRCH_LOG)) {
         return BIRCH;
      } else if (trunk.is(Blocks.JUNGLE_LOG)) {
         return JUNGLE;
      } else if (trunk.is(Blocks.ACACIA_LOG)) {
         return SAVANNA;
      } else if (trunk.is(Blocks.DARK_OAK_LOG)) {
         return DARK_FOREST;
      } else if (trunk.is(Blocks.CHERRY_LOG)) {
         return CHERRY;
      } else if (trunk.is(Blocks.MANGROVE_LOG)) {
         return MANGROVE;
      } else if (!trunk.is(Blocks.OAK_LOG)) {
         return custom(trunk, foliage);
      } else {
         if (biomeKey != null) {
            if (biomeKey.equals(Biomes.SWAMP.identifier()) || biomeKey.equals(Biomes.MANGROVE_SWAMP.identifier())) {
               return SWAMP;
            }

            if (biomeKey.equals(Biomes.BEACH.identifier()) || biomeKey.equals(Biomes.SNOWY_BEACH.identifier())) {
               return BEACH;
            }
         }

         return DEFAULT;
      }
   }

   private static TreeStyle custom(BlockState trunk, BlockState foliage) {
      BlockState normalizedTrunk = trunk.getBlock().defaultBlockState();
      BlockState normalizedFoliage = foliage == null ? null : foliage.getBlock().defaultBlockState();
      String key = BuiltInRegistries.BLOCK.getKey(normalizedTrunk.getBlock())
         + "|"
         + (normalizedFoliage == null ? "" : BuiltInRegistries.BLOCK.getKey(normalizedFoliage.getBlock()));
      return customStyleCache.computeIfAbsent(
         key,
         ignored -> {
            int trunkColor = mapColor(normalizedTrunk, 4861719);
            int foliageColor = normalizedFoliage == null ? 6985529 : mapColor(normalizedFoliage, 6985529);
            return new TreeStyle(
               TreeStyle.Group.DEFAULT,
               trunkColor,
               foliageColor,
               6.0F,
               4.0F,
               2.5F,
               shapeFor(normalizedTrunk),
               normalizedTrunk,
               normalizedFoliage == null ? Blocks.OAK_LEAVES.defaultBlockState() : normalizedFoliage
            );
         }
      );
   }

   private static int mapColor(BlockState state, int fallback) {
      int color = state.getBlock().defaultMapColor().col;
      return color == 0 ? fallback : color;
   }

   private static TreeStyle.CanopyShape shapeFor(BlockState trunk) {
      String name = BuiltInRegistries.BLOCK.getKey(trunk.getBlock()).getPath();
      if (!name.contains("spruce") && !name.contains("pine") && !name.contains("fir") && !name.contains("conifer")) {
         return name.contains("acacia") ? TreeStyle.CanopyShape.FLAT_TOP : TreeStyle.CanopyShape.ROUND;
      } else {
         return TreeStyle.CanopyShape.CONICAL;
      }
   }

   static TreeStyle forGroup(TreeStyle.Group group) {
      return switch (group) {
         case DEFAULT -> DEFAULT;
         case CONIFER -> CONIFER;
         case BIRCH -> BIRCH;
         case JUNGLE -> JUNGLE;
         case SAVANNA -> SAVANNA;
         case DARK_FOREST -> DARK_FOREST;
         case SWAMP -> SWAMP;
         case CHERRY -> CHERRY;
         case BEACH -> BEACH;
         case MANGROVE -> MANGROVE;
      };
   }

   static enum CanopyShape {
      ROUND,
      CONICAL,
      FLAT_TOP;
   }

   public static enum Group {
      DEFAULT,
      CONIFER,
      BIRCH,
      JUNGLE,
      SAVANNA,
      DARK_FOREST,
      SWAMP,
      CHERRY,
      BEACH,
      MANGROVE;
   }
}
