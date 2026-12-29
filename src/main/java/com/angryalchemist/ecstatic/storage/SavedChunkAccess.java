package com.angryalchemist.ecstatic.storage;

import com.angryalchemist.ecstatic.Constants;
import com.mojang.serialization.Codec;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Map.Entry;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerRO;
import net.minecraft.world.level.chunk.Strategy;

public final class SavedChunkAccess implements AutoCloseable {
   private static final int MAX_OPEN_REGION_FILES = 256;
   private static final int SECTION_SIZE = 16;
   private static final int BIOME_SECTION_SIZE = 4;
   private static final String INVALID_STRUCTURE_ID = "INVALID";
   private static final Codec<PalettedContainer<BlockState>> BLOCK_STATE_CODEC = PalettedContainer.codecRW(
      BlockState.CODEC, Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY), Blocks.AIR.defaultBlockState()
   );
   private final Path regionFolder;
   private final Codec<PalettedContainerRO<Holder<Biome>>> biomeCodec;
   private final Registry<Biome> biomeRegistry;
   private final int minBuildHeight;
   private final int maxBuildHeight;
   private final Map<Long, SavedChunkAccess.RegionReader> openRegionFiles = new LinkedHashMap<>(16, 0.75F, true);
   private final Map<Long, CompoundTag> rawTagCache = new LinkedHashMap<>(16, 0.75F, true);
   private final Map<Long, SavedChunkAccess.ChunkSections> sectionsCache = new LinkedHashMap<>(16, 0.75F, true);
   private final Set<Long> missingRegionFiles = new HashSet<>();
   private static final byte NBT_TAG_COMPOUND = 10;

   public SavedChunkAccess(Path dimensionRoot, Registry<Biome> biomeRegistry) {
      this(dimensionRoot, biomeRegistry, -64, 320);
   }

   public SavedChunkAccess(Path dimensionRoot, Registry<Biome> biomeRegistry, int minBuildHeight, int maxBuildHeight) {
      this.regionFolder = dimensionRoot.resolve("region");
      this.biomeCodec = PalettedContainer.codecRO(
         biomeRegistry.holderByNameCodec(), Strategy.createForBiomes(biomeRegistry.asHolderIdMap()), biomeRegistry.getOrThrow(Biomes.PLAINS)
      );
      this.biomeRegistry = biomeRegistry;
      this.minBuildHeight = minBuildHeight;
      this.maxBuildHeight = maxBuildHeight;
   }

   public boolean hasChunk(int chunkX, int chunkZ) {
      SavedChunkAccess.RegionReader regionFile = this.openRegionFile(chunkX, chunkZ);
      return regionFile != null && regionFile.hasChunk(chunkX, chunkZ);
   }

   public boolean hasStructure(int chunkX, int chunkZ) {
      return !this.structureIds(chunkX, chunkZ).isEmpty();
   }

   public SavedChunkAccess.StructureFootprint structureFootprint(int chunkX, int chunkZ) {
      CompoundTag chunkTag = this.rawTag(chunkX, chunkZ);
      if (chunkTag == null) {
         return null;
      } else {
         CompoundTag starts = chunkTag.getCompoundOrEmpty("structures").getCompoundOrEmpty("starts");
         Set<String> ids = new HashSet<>();
         int minX = Integer.MAX_VALUE;
         int minY = Integer.MAX_VALUE;
         int minZ = Integer.MAX_VALUE;
         int maxX = Integer.MIN_VALUE;
         int maxY = Integer.MIN_VALUE;
         int maxZ = Integer.MIN_VALUE;

         for (String key : starts.keySet()) {
            CompoundTag start = starts.getCompoundOrEmpty(key);
            String id = start.getStringOr("id", "");
            if (!id.isEmpty() && !"INVALID".equals(id)) {
               ids.add(id);
               ListTag children = start.getListOrEmpty("Children");

               for (int i = 0; i < children.size(); i++) {
                  int[] bb = children.getCompoundOrEmpty(i).getIntArray("BB").orElse(new int[0]);
                  if (bb.length == 6) {
                     minX = Math.min(minX, bb[0]);
                     minY = Math.min(minY, bb[1]);
                     minZ = Math.min(minZ, bb[2]);
                     maxX = Math.max(maxX, bb[3]);
                     maxY = Math.max(maxY, bb[4]);
                     maxZ = Math.max(maxZ, bb[5]);
                  }
               }
            }
         }

         if (ids.isEmpty()) {
            return null;
         } else {
            if (minX > maxX || minY > maxY || minZ > maxZ) {
               minX = chunkX << 4;
               minZ = chunkZ << 4;
               maxX = minX + 15;
               maxZ = minZ + 15;
               minY = this.minBuildHeight;
               maxY = this.maxBuildHeight;
            }

            return new SavedChunkAccess.StructureFootprint(ids, minX, minY, minZ, maxX, maxY, maxZ);
         }
      }
   }

   public Set<String> structureIds(int chunkX, int chunkZ) {
      CompoundTag chunkTag = this.rawTag(chunkX, chunkZ);
      if (chunkTag == null) {
         return Set.of();
      } else {
         CompoundTag starts = chunkTag.getCompoundOrEmpty("structures").getCompoundOrEmpty("starts");
         Set<String> ids = new HashSet<>();

         for (String key : starts.keySet()) {
            String id = starts.getCompoundOrEmpty(key).getStringOr("id", "");
            if (!id.isEmpty() && !"INVALID".equals(id)) {
               ids.add(id);
            }
         }

         return ids;
      }
   }

   public BlockState blockAt(int worldX, int worldY, int worldZ) {
      SavedChunkAccess.ChunkSections sections = this.chunkSections(worldX >> 4, worldZ >> 4);
      return sections == null ? Blocks.AIR.defaultBlockState() : sections.blockAtLocal(worldX & 15, worldY, worldZ & 15);
   }

   public Holder<Biome> biomeAt(int worldX, int worldY, int worldZ) {
      SavedChunkAccess.ChunkSections sections = this.chunkSections(worldX >> 4, worldZ >> 4);
      return sections == null ? null : sections.biomeAtLocal(worldX & 15, worldY, worldZ & 15);
   }

   public Identifier biomeKeyAt(int worldX, int worldY, int worldZ) {
      Holder<Biome> biome = this.biomeAt(worldX, worldY, worldZ);
      return biome != null && this.biomeRegistry != null ? this.biomeRegistry.getKey((Biome)biome.value()) : null;
   }

   public SavedChunkAccess.SavedColumn savedColumn(int worldX, int worldZ) {
      SavedChunkAccess.ChunkSections sections = this.chunkSections(worldX >> 4, worldZ >> 4);
      return sections == null ? null : sections.column(worldX & 15, worldZ & 15, this.minBuildHeight, this.maxBuildHeight);
   }

   public List<SavedChunkAccess.SavedTree> treesInRegion(int regionX, int regionZ) {
      List<SavedChunkAccess.SavedTree> trees = new ArrayList<>();
      int minChunkX = regionX * 32;
      int minChunkZ = regionZ * 32;

      for (int cz = minChunkZ; cz < minChunkZ + 32; cz++) {
         for (int cx = minChunkX; cx < minChunkX + 32; cx++) {
            SavedChunkAccess.ChunkSections sections = this.chunkSections(cx, cz);
            if (sections != null && sections.hasBlocks) {
               sections.collectTrees(cx, cz, this.minBuildHeight, trees);
            }
         }
      }

      return trees;
   }

   private SavedChunkAccess.ChunkSections chunkSections(int chunkX, int chunkZ) {
      long key = ChunkPos.asLong(chunkX, chunkZ);
      if (this.sectionsCache.containsKey(key)) {
         return this.sectionsCache.get(key);
      } else {
         CompoundTag chunkTag = this.rawTag(chunkX, chunkZ);
         SavedChunkAccess.ChunkSections sections = chunkTag == null
            ? null
            : SavedChunkAccess.ChunkSections.parse(chunkTag, this.biomeCodec, this.minBuildHeight, this.maxBuildHeight);
         if (this.sectionsCache.size() >= 256) {
            evictOldest(this.sectionsCache);
         }

         this.sectionsCache.put(key, sections);
         return sections;
      }
   }

   private CompoundTag rawTag(int chunkX, int chunkZ) {
      long key = ChunkPos.asLong(chunkX, chunkZ);
      if (this.rawTagCache.containsKey(key)) {
         return this.rawTagCache.get(key);
      } else {
         CompoundTag tag = this.readRawTag(chunkX, chunkZ);
         if (this.rawTagCache.size() >= 256) {
            evictOldest(this.rawTagCache);
         }

         this.rawTagCache.put(key, tag);
         return tag;
      }
   }

   private CompoundTag readRawTag(int chunkX, int chunkZ) {
      SavedChunkAccess.RegionReader regionFile = this.openRegionFile(chunkX, chunkZ);
      if (regionFile == null) {
         return null;
      } else {
         try {
            return regionFile.readChunk(chunkX, chunkZ);
         } catch (RuntimeException | IOException var5) {
            Constants.LOG.debug("SavedChunkAccess: could not read chunk ({}, {})", new Object[]{chunkX, chunkZ, var5});
            return null;
         }
      }
   }

   private SavedChunkAccess.RegionReader openRegionFile(int chunkX, int chunkZ) {
      int regionX = chunkX >> 5;
      int regionZ = chunkZ >> 5;
      long key = ChunkPos.asLong(regionX, regionZ);
      SavedChunkAccess.RegionReader cached = this.openRegionFiles.get(key);
      if (cached != null) {
         return cached;
      } else if (this.missingRegionFiles.contains(key)) {
         return null;
      } else {
         Path path = this.regionFolder.resolve("r." + regionX + "." + regionZ + ".mca");
         if (!Files.isRegularFile(path)) {
            this.missingRegionFiles.add(key);
            return null;
         } else {
            try {
               SavedChunkAccess.RegionReader regionFile = new SavedChunkAccess.RegionReader(path, this.regionFolder);
               if (this.openRegionFiles.size() >= 256) {
                  this.evictOldestRegionFile();
               }

               this.openRegionFiles.put(key, regionFile);
               return regionFile;
            } catch (IOException var10) {
               this.missingRegionFiles.add(key);
               Constants.LOG.debug("SavedChunkAccess: could not open region file {}", path, var10);
               return null;
            }
         }
      }
   }

   private void evictOldestRegionFile() {
      Iterator<Entry<Long, SavedChunkAccess.RegionReader>> iterator = this.openRegionFiles.entrySet().iterator();
      if (iterator.hasNext()) {
         SavedChunkAccess.RegionReader oldest = iterator.next().getValue();
         iterator.remove();

         try {
            oldest.close();
         } catch (IOException var4) {
            Constants.LOG.debug("SavedChunkAccess: error closing evicted region file", var4);
         }
      }
   }

   private static <K, V> void evictOldest(Map<K, V> lruMap) {
      Iterator<Entry<K, V>> iterator = lruMap.entrySet().iterator();
      if (iterator.hasNext()) {
         iterator.next();
         iterator.remove();
      }
   }

   @Override
   public void close() {
      for (SavedChunkAccess.RegionReader regionFile : this.openRegionFiles.values()) {
         try {
            regionFile.close();
         } catch (IOException var4) {
            Constants.LOG.debug("SavedChunkAccess: error closing region file", var4);
         }
      }

      this.openRegionFiles.clear();
      this.rawTagCache.clear();
      this.sectionsCache.clear();
      this.missingRegionFiles.clear();
   }

   private static final class ChunkSections {
      private final Map<Integer, PalettedContainer<BlockState>> blocksByY;
      private final Map<Integer, PalettedContainerRO<Holder<Biome>>> biomesByY;
      private final int[] worldSurfaceHeights;
      private final int[] oceanFloorHeights;
      private final boolean hasBlocks;

      private ChunkSections(
         Map<Integer, PalettedContainer<BlockState>> blocksByY,
         Map<Integer, PalettedContainerRO<Holder<Biome>>> biomesByY,
         int[] worldSurfaceHeights,
         int[] oceanFloorHeights
      ) {
         this.blocksByY = blocksByY;
         this.biomesByY = biomesByY;
         this.worldSurfaceHeights = worldSurfaceHeights;
         this.oceanFloorHeights = oceanFloorHeights;
         this.hasBlocks = !blocksByY.isEmpty();
      }

      PalettedContainer<BlockState> blocksAt(int sectionY) {
         return this.blocksByY.get(sectionY);
      }

      PalettedContainerRO<Holder<Biome>> biomesAt(int sectionY) {
         return this.biomesByY.get(sectionY);
      }

      BlockState blockAtLocal(int lx, int y, int lz) {
         PalettedContainer<BlockState> section = this.blocksByY.get(Math.floorDiv(y, 16));
         return section == null ? Blocks.AIR.defaultBlockState() : (BlockState)section.get(lx & 15, Math.floorMod(y, 16), lz & 15);
      }

      Holder<Biome> biomeAtLocal(int lx, int y, int lz) {
         PalettedContainerRO<Holder<Biome>> section = this.biomesByY.get(Math.floorDiv(y, 16));
         return section == null ? null : (Holder)section.get((lx & 15) / 4, Math.floorMod(y, 16) / 4, (lz & 15) / 4);
      }

      SavedChunkAccess.SavedColumn column(int lx, int lz, int minY, int maxY) {
         int top = this.scanTop(lx, lz, minY, maxY);
         boolean hasWater = false;
         boolean frozen = false;
         boolean snowy = false;
         boolean hasTree = false;
         BlockState logState = null;
         BlockState leavesState = null;
         int groundY = minY;
         BlockState groundState = Blocks.STONE.defaultBlockState();

         for (int y = top; y >= minY; y--) {
            BlockState state = this.blockAtLocal(lx, y, lz);
            if (!state.isAir()) {
               if (state.is(Blocks.WATER)) {
                  hasWater = true;
               } else if (state.is(BlockTags.ICE) && y <= 63) {
                  hasWater = true;
                  frozen = true;
               } else if (state.is(Blocks.SNOW)) {
                  snowy = true;
               } else if (isTreeTrunk(state)) {
                  hasTree = true;
                  if (logState == null) {
                     logState = state;
                  }
               } else if (isTreeFoliage(state)) {
                  if (leavesState == null) {
                     leavesState = state;
                  }
               } else if (!isPlant(state)) {
                  groundY = y;
                  groundState = state;
                  break;
               }
            }
         }

         Holder<Biome> biome = this.biomeAtLocal(lx, groundY, lz);
         if (biome == null) {
            biome = this.biomeAtLocal(lx, groundY + 1, lz);
         }

         SurfaceKind kind = SurfaceKind.fromBlockState(groundState);
         if (snowy && !hasWater) {
            kind = kind == SurfaceKind.STONE ? SurfaceKind.SNOW_ON_STONE : SurfaceKind.SNOW;
         }

         return new SavedChunkAccess.SavedColumn(groundY, groundState, biome, hasWater, frozen, snowy, hasTree, logState, leavesState, kind);
      }

      private int scanTop(int lx, int lz, int minY, int maxY) {
         int index = lx + lz * 16;
         int height = Integer.MIN_VALUE;
         if (this.worldSurfaceHeights != null && index < this.worldSurfaceHeights.length) {
            height = this.worldSurfaceHeights[index];
         } else if (this.oceanFloorHeights != null && index < this.oceanFloorHeights.length) {
            height = this.oceanFloorHeights[index];
         }

         return height == Integer.MIN_VALUE ? maxY - 1 : Mth.clamp(height - 1, minY - 1, maxY - 1);
      }

      void collectTrees(int chunkX, int chunkZ, int minY, List<SavedChunkAccess.SavedTree> out) {
         Map<Long, Integer> lowestLogY = new HashMap<>();
         Map<Long, BlockState> logStates = new HashMap<>();
         BlockState[] leavesState = new BlockState[1];

         for (Entry<Integer, PalettedContainer<BlockState>> entry : this.blocksByY.entrySet()) {
            PalettedContainer<BlockState> container = entry.getValue();
            if (container.maybeHas(SavedChunkAccess.ChunkSections::isTreeTrunk)) {
               if (leavesState[0] == null && container.maybeHas(SavedChunkAccess.ChunkSections::isTreeFoliage)) {
                  container.getAll(statex -> {
                     if (leavesState[0] == null && isTreeFoliage(statex)) {
                        leavesState[0] = statex;
                     }
                  });
               }

               int sectionY = entry.getKey();

               for (int y = 0; y < 16; y++) {
                  for (int z = 0; z < 16; z++) {
                     for (int x = 0; x < 16; x++) {
                        BlockState state = (BlockState)container.get(x, y, z);
                        if (isTreeTrunk(state)) {
                           int worldY = sectionY * 16 + y;
                           long key = (long)x << 4 | z;
                           Integer previous = lowestLogY.get(key);
                           if (previous == null || worldY < previous) {
                              lowestLogY.put(key, worldY);
                              logStates.put(key, state);
                           }
                        }
                     }
                  }
               }
            }
         }

         for (Entry<Long, Integer> entryx : lowestLogY.entrySet()) {
            long key = entryx.getKey();
            int lx = (int)(key >> 4) & 15;
            int lz = (int)key & 15;
            int logY = entryx.getValue();
            BlockState logState = logStates.get(key);
            if (!hasSameTrunkNeighbor(lowestLogY, logStates, lx, lz, logY, logState)) {
               int groundY = Integer.MIN_VALUE;
               BlockState groundState = null;

               for (int y = logY - 1; y >= minY; y--) {
                  BlockState state = this.blockAtLocal(lx, y, lz);
                  if (!state.isAir() && !isPlant(state) && !isTreeFoliage(state) && !isTreeTrunk(state) && !state.is(Blocks.WATER) && !state.is(BlockTags.ICE)) {
                     groundY = y;
                     groundState = state;
                     break;
                  }
               }

               if (groundY != Integer.MIN_VALUE && groundY >= 58 && logY - groundY <= 3 && canSupportTree(groundState)) {
                  out.add(new SavedChunkAccess.SavedTree(chunkX * 16 + lx, chunkZ * 16 + lz, groundY, logState, leavesState[0]));
               }
            }
         }
      }

      private static boolean hasSameTrunkNeighbor(Map<Long, Integer> lowestLogY, Map<Long, BlockState> logStates, int lx, int lz, int logY, BlockState logState) {
         if (lx > 0 && hasSameTrunk(lowestLogY, logStates, lx - 1, lz, logY, logState)) {
            return true;
         } else {
            return lz > 0 && hasSameTrunk(lowestLogY, logStates, lx, lz - 1, logY, logState)
               ? true
               : lx > 0 && lz > 0 && hasSameTrunk(lowestLogY, logStates, lx - 1, lz - 1, logY, logState);
         }
      }

      private static boolean hasSameTrunk(Map<Long, Integer> lowestLogY, Map<Long, BlockState> logStates, int lx, int lz, int logY, BlockState logState) {
         long key = (long)lx << 4 | lz;
         Integer neighborY = lowestLogY.get(key);
         return neighborY != null && neighborY == logY && logStates.get(key) == logState;
      }

      private static boolean isTreeTrunk(BlockState state) {
         return state.is(BlockTags.OVERWORLD_NATURAL_LOGS)
            || state.is(Blocks.OAK_LOG)
            || state.is(Blocks.SPRUCE_LOG)
            || state.is(Blocks.BIRCH_LOG)
            || state.is(Blocks.JUNGLE_LOG)
            || state.is(Blocks.ACACIA_LOG)
            || state.is(Blocks.DARK_OAK_LOG)
            || state.is(Blocks.MANGROVE_LOG)
            || state.is(Blocks.CHERRY_LOG)
            || state.is(Blocks.MUSHROOM_STEM);
      }

      private static boolean isTreeFoliage(BlockState state) {
         return state.is(BlockTags.LEAVES)
            || state.is(Blocks.OAK_LEAVES)
            || state.is(Blocks.SPRUCE_LEAVES)
            || state.is(Blocks.BIRCH_LEAVES)
            || state.is(Blocks.JUNGLE_LEAVES)
            || state.is(Blocks.ACACIA_LEAVES)
            || state.is(Blocks.DARK_OAK_LEAVES)
            || state.is(Blocks.MANGROVE_LEAVES)
            || state.is(Blocks.CHERRY_LEAVES)
            || state.is(Blocks.AZALEA_LEAVES)
            || state.is(Blocks.FLOWERING_AZALEA_LEAVES)
            || state.is(Blocks.BROWN_MUSHROOM_BLOCK)
            || state.is(Blocks.RED_MUSHROOM_BLOCK);
      }

      private static boolean canSupportTree(BlockState state) {
         return state.is(Blocks.GRASS_BLOCK)
            || state.is(Blocks.DIRT)
            || state.is(Blocks.COARSE_DIRT)
            || state.is(Blocks.ROOTED_DIRT)
            || state.is(Blocks.PODZOL)
            || state.is(Blocks.MYCELIUM)
            || state.is(Blocks.MUD)
            || state.is(Blocks.MUDDY_MANGROVE_ROOTS)
            || state.is(Blocks.MOSS_BLOCK)
            || state.is(Blocks.SNOW_BLOCK)
            || state.is(Blocks.POWDER_SNOW);
      }

      private static boolean isPlant(BlockState state) {
         return state.is(BlockTags.REPLACEABLE)
            || state.is(BlockTags.FLOWERS)
            || state.is(BlockTags.SAPLINGS)
            || state.is(BlockTags.CROPS)
            || state.is(BlockTags.TALL_FLOWERS)
            || state.is(BlockTags.SMALL_FLOWERS)
            || state.is(BlockTags.REPLACEABLE_BY_TREES)
            || state.is(Blocks.SHORT_GRASS)
            || state.is(Blocks.TALL_GRASS)
            || state.is(Blocks.FERN)
            || state.is(Blocks.LARGE_FERN)
            || state.is(Blocks.DEAD_BUSH)
            || state.is(Blocks.SEAGRASS)
            || state.is(Blocks.TALL_SEAGRASS)
            || state.is(Blocks.VINE)
            || state.is(Blocks.GLOW_LICHEN)
            || state.is(Blocks.DANDELION)
            || state.is(Blocks.POPPY)
            || state.is(Blocks.BLUE_ORCHID)
            || state.is(Blocks.ALLIUM)
            || state.is(Blocks.AZURE_BLUET)
            || state.is(Blocks.RED_TULIP)
            || state.is(Blocks.ORANGE_TULIP)
            || state.is(Blocks.WHITE_TULIP)
            || state.is(Blocks.PINK_TULIP)
            || state.is(Blocks.OXEYE_DAISY)
            || state.is(Blocks.CORNFLOWER)
            || state.is(Blocks.LILY_OF_THE_VALLEY)
            || state.is(Blocks.SUNFLOWER)
            || state.is(Blocks.LILAC)
            || state.is(Blocks.ROSE_BUSH)
            || state.is(Blocks.PEONY)
            || state.is(Blocks.PITCHER_PLANT)
            || state.is(Blocks.TORCHFLOWER)
            || state.is(Blocks.SWEET_BERRY_BUSH)
            || state.is(Blocks.SUGAR_CANE)
            || state.is(Blocks.BAMBOO)
            || state.is(Blocks.CACTUS)
            || state.is(Blocks.MOSS_CARPET)
            || state.is(Blocks.HANGING_ROOTS)
            || state.is(Blocks.BIG_DRIPLEAF)
            || state.is(Blocks.SMALL_DRIPLEAF)
            || state.is(Blocks.SPORE_BLOSSOM)
            || state.is(Blocks.CAVE_VINES)
            || state.is(Blocks.CAVE_VINES_PLANT)
            || state.is(Blocks.TWISTING_VINES)
            || state.is(Blocks.WEEPING_VINES)
            || state.is(Blocks.KELP)
            || state.is(Blocks.KELP_PLANT)
            || state.is(Blocks.LILY_PAD)
            || state.is(Blocks.WHEAT)
            || state.is(Blocks.CARROTS)
            || state.is(Blocks.POTATOES)
            || state.is(Blocks.BEETROOTS)
            || state.is(Blocks.NETHER_WART)
            || state.is(Blocks.COCOA)
            || state.is(Blocks.BROWN_MUSHROOM)
            || state.is(Blocks.RED_MUSHROOM)
            || state.is(Blocks.CRIMSON_FUNGUS)
            || state.is(Blocks.WARPED_FUNGUS)
            || state.is(Blocks.CRIMSON_ROOTS)
            || state.is(Blocks.WARPED_ROOTS)
            || state.is(Blocks.NETHER_SPROUTS)
            || state.is(Blocks.AZALEA)
            || state.is(Blocks.FLOWERING_AZALEA)
            || state.is(Blocks.MANGROVE_PROPAGULE)
            || state.is(Blocks.BAMBOO_SAPLING)
            || state.is(Blocks.PINK_PETALS);
      }

      static SavedChunkAccess.ChunkSections parse(
         CompoundTag chunkTag, Codec<PalettedContainerRO<Holder<Biome>>> biomeCodec, int minBuildHeight, int maxBuildHeight
      ) {
         Map<Integer, PalettedContainer<BlockState>> blocksByY = new HashMap<>();
         Map<Integer, PalettedContainerRO<Holder<Biome>>> biomesByY = new HashMap<>();
         ListTag sectionList = chunkTag.getListOrEmpty("sections");

         for (int i = 0; i < sectionList.size(); i++) {
            CompoundTag sectionTag = sectionList.getCompoundOrEmpty(i);
            int sectionY = sectionTag.getByteOr("Y", (byte)0);
            if (sectionTag.getCompound("block_states").isPresent()) {
               PalettedContainer<BlockState> blockContainer = (PalettedContainer<BlockState>)SavedChunkAccess.BLOCK_STATE_CODEC
                  .parse(NbtOps.INSTANCE, sectionTag.getCompoundOrEmpty("block_states"))
                  .result()
                  .orElse(null);
               if (blockContainer != null) {
                  blocksByY.put(sectionY, blockContainer);
               }
            }

            if (sectionTag.getCompound("biomes").isPresent()) {
               PalettedContainerRO<Holder<Biome>> biomeContainer = (PalettedContainerRO<Holder<Biome>>)biomeCodec.parse(
                     NbtOps.INSTANCE, sectionTag.getCompoundOrEmpty("biomes")
                  )
                  .result()
                  .orElse(null);
               if (biomeContainer != null) {
                  biomesByY.put(sectionY, biomeContainer);
               }
            }
         }

         int[] worldSurface = parseHeightmap(chunkTag, "WORLD_SURFACE", minBuildHeight, maxBuildHeight);
         int[] oceanFloor = parseHeightmap(chunkTag, "OCEAN_FLOOR", minBuildHeight, maxBuildHeight);
         return new SavedChunkAccess.ChunkSections(blocksByY, biomesByY, worldSurface, oceanFloor);
      }

      private static int[] parseHeightmap(CompoundTag chunkTag, String name, int minBuildHeight, int maxBuildHeight) {
         CompoundTag heightmaps = chunkTag.getCompoundOrEmpty("Heightmaps");
         if (heightmaps.getLongArray(name).isEmpty()) {
            return null;
         } else {
            long[] data = heightmaps.getLongArray(name).orElse(new long[0]);
            int height = maxBuildHeight - minBuildHeight;
            int bits = Mth.ceillog2(height + 1);
            int perLong = 64 / bits;
            int mask = (1 << bits) - 1;
            int[] result = new int[256];

            for (int i = 0; i < 256; i++) {
               int longIndex = i / perLong;
               if (longIndex >= data.length) {
                  result[i] = minBuildHeight;
               } else {
                  int bitIndex = i % perLong * bits;
                  int value = (int)(data[longIndex] >>> bitIndex) & mask;
                  result[i] = value + minBuildHeight;
               }
            }

            return result;
         }
      }
   }

   private static final class RegionReader implements AutoCloseable {
      private static final int SECTOR_BYTES = 4096;
      private static final int HEADER_BYTES = 8192;
      private final FileChannel channel;
      private final Path regionFolder;
      private final byte[] header = new byte[8192];
      private final int headerLength;

      RegionReader(Path path, Path regionFolder) throws IOException {
         this.channel = FileChannel.open(path, StandardOpenOption.READ);
         this.regionFolder = regionFolder;
         ByteBuffer buffer = ByteBuffer.wrap(this.header);
         int read = 0;

         while (read < 8192) {
            int n = this.channel.read(buffer, read);
            if (n < 0) {
               break;
            }

            read += n;
         }

         this.headerLength = read;
      }

      boolean hasChunk(int chunkX, int chunkZ) {
         if (this.headerLength < 8192) {
            return false;
         } else {
            int index = ((chunkX & 31) + (chunkZ & 31) * 32) * 4;
            return this.header[index] != 0 || this.header[index + 1] != 0 || this.header[index + 2] != 0;
         }
      }

      CompoundTag readChunk(int chunkX, int chunkZ) throws IOException {
         if (this.headerLength < 8192) {
            return null;
         } else {
            int index = ((chunkX & 31) + (chunkZ & 31) * 32) * 4;
            int b0 = this.header[index] & 255;
            int b1 = this.header[index + 1] & 255;
            int b2 = this.header[index + 2] & 255;
            int sectorCount = this.header[index + 3] & 255;
            int sectorOffset = b0 << 16 | b1 << 8 | b2;
            if (sectorOffset != 0 && sectorCount != 0) {
               long position = sectorOffset * 4096L;
               ByteBuffer chunkHeader = ByteBuffer.allocate(5);
               if (!this.readFully(chunkHeader, position)) {
                  return null;
               } else {
                  chunkHeader.flip();
                  int length = chunkHeader.getInt();
                  int compression = chunkHeader.get() & 255;
                  if (length > 0 && length <= sectorCount * 4096 - 4) {
                     int payloadLength = length - 1;
                     byte[] payload;
                     if ((compression & 128) != 0) {
                        Path external = this.regionFolder.resolve("c." + chunkX + "." + chunkZ + ".mcc");
                        if (!Files.isRegularFile(external)) {
                           return null;
                        }

                        payload = Files.readAllBytes(external);
                        compression &= 127;
                     } else {
                        if (payloadLength > sectorCount * 4096 - 5) {
                           return null;
                        }

                        payload = new byte[payloadLength];
                        if (!this.readFully(ByteBuffer.wrap(payload), position + 5L)) {
                           return null;
                        }
                     }
                     InputStream in = (InputStream)(switch (compression) {
                        case 1 -> new GZIPInputStream(new ByteArrayInputStream(payload));
                        case 2 -> new InflaterInputStream(new ByteArrayInputStream(payload));
                        case 3 -> new ByteArrayInputStream(payload);
                        default -> null;
                     });
                     if (in == null) {
                        return null;
                     } else {
                        CompoundTag var18;
                        try (DataInputStream data = new DataInputStream(in)) {
                           var18 = NbtIo.read(data);
                        }

                        return var18;
                     }
                  } else {
                     return null;
                  }
               }
            } else {
               return null;
            }
         }
      }

      private boolean readFully(ByteBuffer buffer, long position) throws IOException {
         long pos = position;

         while (buffer.hasRemaining()) {
            int n = this.channel.read(buffer, pos);
            if (n < 0) {
               return false;
            }

            pos += n;
         }

         return true;
      }

      @Override
      public void close() throws IOException {
         this.channel.close();
      }
   }

   public record SavedColumn(
      int groundY,
      BlockState groundState,
      Holder<Biome> biome,
      boolean hasWater,
      boolean frozen,
      boolean snowy,
      boolean hasTree,
      BlockState logState,
      BlockState leavesState,
      SurfaceKind surfaceKind
   ) {
   }

   public record SavedTree(int blockX, int blockZ, int groundY, BlockState logState, BlockState leavesState) {
   }

   public record StructureFootprint(Set<String> ids, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
   }
}
