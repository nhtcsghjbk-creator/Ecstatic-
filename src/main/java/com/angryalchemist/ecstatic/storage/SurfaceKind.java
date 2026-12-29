package com.angryalchemist.ecstatic.storage;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

public enum SurfaceKind {
   GRASS,
   DIRT,
   STONE,
   SAND,
   SNOW,
   SNOW_ON_STONE,
   RED_SAND,
   TERRACOTTA,
   GRAVEL,
   PODZOL,
   MYCELIUM,
   ICE,
   MUD,
   MOSS,
   CLAY;

   private static final SurfaceKind[] VALUES = values();

   public static SurfaceKind fromOrdinal(int ordinal) {
      return ordinal >= 0 && ordinal < VALUES.length ? VALUES[ordinal] : GRASS;
   }

   public static SurfaceKind fromBlockState(BlockState state) {
      if (state == null) {
         return GRASS;
      } else if (state.is(Blocks.GRASS_BLOCK)) {
         return GRASS;
      } else if (state.is(Blocks.PODZOL)) {
         return PODZOL;
      } else if (state.is(Blocks.MYCELIUM)) {
         return MYCELIUM;
      } else if (state.is(Blocks.MUD) || state.is(Blocks.MUDDY_MANGROVE_ROOTS)) {
         return MUD;
      } else if (state.is(Blocks.MOSS_BLOCK)) {
         return MOSS;
      } else if (state.is(Blocks.DIRT) || state.is(Blocks.COARSE_DIRT) || state.is(Blocks.ROOTED_DIRT)) {
         return DIRT;
      } else if (state.is(Blocks.RED_SAND)) {
         return RED_SAND;
      } else if (state.is(BlockTags.SAND)) {
         return SAND;
      } else if (state.is(Blocks.GRAVEL)) {
         return GRAVEL;
      } else if (state.is(Blocks.CLAY)) {
         return CLAY;
      } else if (state.is(BlockTags.SNOW)) {
         return SNOW;
      } else if (state.is(BlockTags.ICE)) {
         return ICE;
      } else if (state.is(BlockTags.TERRACOTTA)) {
         return TERRACOTTA;
      } else {
         return !state.is(Blocks.STONE)
               && !state.is(Blocks.DEEPSLATE)
               && !state.is(Blocks.ANDESITE)
               && !state.is(Blocks.GRANITE)
               && !state.is(Blocks.DIORITE)
               && !state.is(Blocks.TUFF)
               && !state.is(Blocks.CALCITE)
               && !state.is(Blocks.BASALT)
               && !state.is(Blocks.BLACKSTONE)
            ? GRASS
            : STONE;
      }
   }

   public static SurfaceKind heuristic(Biome biome, Identifier biomeKey, int height, int blockX, int blockZ) {
      if (biomeKey != null) {
         if (biomeKey.equals(Biomes.BADLANDS.identifier())
            || biomeKey.equals(Biomes.ERODED_BADLANDS.identifier())
            || biomeKey.equals(Biomes.WOODED_BADLANDS.identifier())) {
            return RED_SAND;
         }

         if (biomeKey.equals(Biomes.STONY_SHORE.identifier())) {
            return STONE;
         }

         if (biomeKey.equals(Biomes.OLD_GROWTH_PINE_TAIGA.identifier()) || biomeKey.equals(Biomes.OLD_GROWTH_SPRUCE_TAIGA.identifier())) {
            return PODZOL;
         }

         if (biomeKey.equals(Biomes.MUSHROOM_FIELDS.identifier())) {
            return MYCELIUM;
         }

         if (biomeKey.equals(Biomes.MANGROVE_SWAMP.identifier())) {
            return MUD;
         }
      }

      boolean cold = biome != null && biome.coldEnoughToSnow(new BlockPos(blockX, height, blockZ), 63);
      if (height < 63) {
         if (biomeKey != null && (biomeKey.equals(Biomes.RIVER.identifier()) || biomeKey.equals(Biomes.FROZEN_RIVER.identifier()))) {
            return GRAVEL;
         }

         if (biomeKey != null && isOcean(biomeKey)) {
            return cold ? GRAVEL : SAND;
         }
      }

      if (cold) {
         return SNOW;
      } else {
         return biomeKey == null
               || !biomeKey.equals(Biomes.DESERT.identifier()) && !biomeKey.equals(Biomes.BEACH.identifier()) && !biomeKey.equals(Biomes.SNOWY_BEACH.identifier())
            ? GRASS
            : SAND;
      }
   }

   private static boolean isOcean(Identifier key) {
      return key.equals(Biomes.OCEAN.identifier())
         || key.equals(Biomes.DEEP_OCEAN.identifier())
         || key.equals(Biomes.COLD_OCEAN.identifier())
         || key.equals(Biomes.DEEP_COLD_OCEAN.identifier())
         || key.equals(Biomes.FROZEN_OCEAN.identifier())
         || key.equals(Biomes.DEEP_FROZEN_OCEAN.identifier())
         || key.equals(Biomes.LUKEWARM_OCEAN.identifier())
         || key.equals(Biomes.DEEP_LUKEWARM_OCEAN.identifier())
         || key.equals(Biomes.WARM_OCEAN.identifier());
   }

   public static int colorFor(SurfaceKind kind, BlockState state, int grassColor, Identifier biomeKey) {
      return switch (kind) {
         case GRASS -> grassColor;
         case DIRT -> 7165246;
         case STONE -> 9079426;
         case SAND -> 14274464;
         case SNOW, SNOW_ON_STONE -> 15789021;
         case RED_SAND -> 12081706;
         case TERRACOTTA -> terracottaColor(state);
         case GRAVEL -> mapColor(state, 8353378);
         case PODZOL -> mapColor(state, 7095082);
         case MYCELIUM -> mapColor(state, 7367532);
         case ICE -> 11062752;
         case MUD -> mapColor(state, 3296331);
         case MOSS -> mapColor(state, 5934410);
         case CLAY -> mapColor(state, 10329501);
      };
   }

   public static int baseColor(SurfaceKind kind) {
      return switch (kind) {
         case GRASS, RED_SAND, TERRACOTTA -> -1;
         case DIRT -> 7165246;
         case STONE -> 9079426;
         case SAND -> 14274464;
         case SNOW, SNOW_ON_STONE -> 15789021;
         case GRAVEL -> 8353378;
         case PODZOL -> 7095082;
         case MYCELIUM -> 7367532;
         case ICE -> 11062752;
         case MUD -> 3296331;
         case MOSS -> 5934410;
         case CLAY -> 10329501;
      };
   }

   public static boolean canGrowTree(SurfaceKind kind) {
      return switch (kind) {
         case GRASS, DIRT, SNOW, PODZOL, MYCELIUM, MUD, MOSS -> true;
         default -> false;
      };
   }

   private static int mapColor(BlockState state, int fallback) {
      if (state == null) {
         return fallback;
      } else {
         int color = state.getBlock().defaultMapColor().col;
         return color == 0 ? fallback : color;
      }
   }

   private static int terracottaColor(BlockState state) {
      if (state != null) {
         if (state.is(Blocks.ORANGE_TERRACOTTA)) {
            return 10703913;
         }

         if (state.is(Blocks.YELLOW_TERRACOTTA)) {
            return 12099634;
         }

         if (state.is(Blocks.BROWN_TERRACOTTA)) {
            return 5059364;
         }

         if (state.is(Blocks.RED_TERRACOTTA)) {
            return 9387310;
         }

         if (state.is(Blocks.WHITE_TERRACOTTA)) {
            return 13743267;
         }

         if (state.is(Blocks.LIGHT_GRAY_TERRACOTTA)) {
            return 10257528;
         }

         if (state.is(Blocks.TERRACOTTA)) {
            return 10117462;
         }

         int color = state.getBlock().defaultMapColor().col;
         if (color != 0) {
            return color;
         }
      }

      return 10117462;
   }
}
