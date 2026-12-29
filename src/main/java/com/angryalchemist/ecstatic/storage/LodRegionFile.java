package com.angryalchemist.ecstatic.storage;

import com.angryalchemist.ecstatic.Constants;
import com.angryalchemist.ecstatic.lod.RegionCoord;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileChannel.MapMode;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.Map.Entry;
import net.minecraft.util.Mth;
import sun.misc.Unsafe;

public final class LodRegionFile implements AutoCloseable {
   private static final int MAGIC = 1179929668;
   private static final int FORMAT_VERSION = 6;
   private static final int BIOME_RAW_ID_MASK = 32767;
   private static final int ACTUAL_TREE_BIT = 32768;
   private static final int SURFACE_KIND_MASK = 63;
   private static final int HAS_WATER_BIT = 64;
   private static final int ACTUAL_DATA_BIT = 128;
   private static final int TREE_STYLE_MASK = 127;
   private static final int FROZEN_BIT = 128;
   private static final short UNWRITTEN_HEIGHT = -32768;
   private static final int OFF_MAGIC = 0;
   private static final int OFF_VERSION = 4;
   private static final int OFF_LOD_LEVEL = 8;
   private static final int OFF_SAMPLE_SPACING = 12;
   private static final int OFF_RECORD_SIZE = 16;
   private static final int OFF_REGION_COUNT = 20;
   private static final int OFF_DATA_AREA_END = 24;
   private static final int OFF_INDEX_SLOT = 32;
   private static final int OFF_INDEX_GENERATION = 36;
   private static final int HEADER_SIZE = 64;
   private static final int INDEX_ENTRY_SIZE = 16;
   private static final int INDEX_CAPACITY = 4096;
   private static final int INDEX_SLOT_BYTES = 65536;
   private static final int INDEX_SLOT_A_OFFSET = 64;
   private static final int INDEX_SLOT_B_OFFSET = 65600;
   private static final int DATA_START = 131136;
   private static final int COLUMN_BYTES = 12;
   public final int lodLevel;
   public final int sampleSpacingBlocks;
   public final int samplesPerAxis;
   public final int recordSize;
   private final RandomAccessFile file;
   private final FileChannel channel;
   private final Map<Long, Long> regionOffsets = new HashMap<>();
   private final Map<Long, Integer> remainingColumns = new HashMap<>();
   private MappedByteBuffer buffer;
   private long dataAreaEnd;
   private int activeIndexSlot;
   private int indexGeneration;
   private boolean dirty;
   private boolean closed;
   private static volatile Unsafe unmapUnsafe;
   private static volatile Method unmapMethod;
   private static volatile boolean unmapUnavailable;
   private static boolean warnedBiomeId;

   public static LodRegionFile open(Path path, int lodLevel, int sampleSpacingBlocks) throws IOException {
      return new LodRegionFile(path, lodLevel, sampleSpacingBlocks);
   }

   private LodRegionFile(Path path, int lodLevel, int sampleSpacingBlocks) throws IOException {
      this.lodLevel = lodLevel;
      this.sampleSpacingBlocks = sampleSpacingBlocks;
      this.samplesPerAxis = 512 / sampleSpacingBlocks;
      this.recordSize = this.samplesPerAxis * this.samplesPerAxis * 12;
      if (path.getParent() != null) {
         path.getParent().toFile().mkdirs();
      }

      this.file = new RandomAccessFile(path.toFile(), "rw");
      this.channel = this.file.getChannel();
      if (this.isExistingFileUsable()) {
         this.remap(this.file.length());
         if (!this.loadExisting()) {
            Constants.LOG.warn("Ecstatic ignoring unreadable region file {} and rebuilding it", path);
            this.initializeFresh();
         }
      } else {
         this.initializeFresh();
      }
   }

   private void initializeFresh() throws IOException {
      this.file.setLength(131136L);
      this.remap(131136L);

      for (int i = 0; i < 131136; i++) {
         this.buffer.put(i, (byte)0);
      }

      this.buffer.putInt(0, 1179929668);
      this.buffer.putInt(4, 6);
      this.buffer.putInt(8, this.lodLevel);
      this.buffer.putInt(12, this.sampleSpacingBlocks);
      this.buffer.putInt(16, this.recordSize);
      this.buffer.putInt(20, 0);
      this.buffer.putLong(24, 131136L);
      this.buffer.putInt(32, 0);
      this.buffer.putInt(36, 0);
      this.dataAreaEnd = 131136L;
      this.activeIndexSlot = 0;
      this.indexGeneration = 0;
      this.regionOffsets.clear();
      this.remainingColumns.clear();
      this.dirty = true;
      this.flushInternal();
   }

   private boolean isExistingFileUsable() throws IOException {
      if (this.file.length() < 131136L) {
         return false;
      } else {
         this.file.seek(0L);
         if (this.file.readInt() != 1179929668) {
            return false;
         } else {
            this.file.seek(4L);
            if (this.file.readInt() != 6) {
               return false;
            } else {
               this.file.seek(8L);
               if (this.file.readInt() != this.lodLevel) {
                  return false;
               } else {
                  this.file.seek(12L);
                  if (this.file.readInt() != this.sampleSpacingBlocks) {
                     return false;
                  } else {
                     this.file.seek(16L);
                     if (this.file.readInt() != this.recordSize) {
                        return false;
                     } else {
                        this.file.seek(20L);
                        int regionCount = this.file.readInt();
                        this.file.seek(24L);
                        long dataAreaEndCandidate = this.file.readLong();
                        this.file.seek(32L);
                        int slot = this.file.readInt();
                        this.file.seek(36L);
                        int generation = this.file.readInt();
                        if (regionCount < 0 || regionCount > 4096) {
                           return false;
                        } else if (slot != 0 && slot != 1) {
                           return false;
                        } else if (generation < 0) {
                           return false;
                        } else {
                           return dataAreaEndCandidate >= 131136L && dataAreaEndCandidate <= this.file.length()
                              ? (dataAreaEndCandidate - 131136L) % this.recordSize == 0L
                              : false;
                        }
                     }
                  }
               }
            }
         }
      }
   }

   private boolean loadExisting() {
      int regionCount = this.buffer.getInt(20);
      long candidateEnd = this.buffer.getLong(24);
      int slot = this.buffer.getInt(32);
      int generation = this.buffer.getInt(36);
      if (regionCount < 0 || regionCount > 4096) {
         return false;
      } else if (slot != 0 && slot != 1) {
         return false;
      } else if (generation < 0) {
         return false;
      } else if (candidateEnd >= 131136L && candidateEnd <= this.buffer.capacity()) {
         if ((candidateEnd - 131136L) % this.recordSize != 0L) {
            return false;
         } else {
            Map<Long, Long> loaded = new HashMap<>();
            long pos = indexSlotOffset(slot);

            for (int i = 0; i < regionCount; i++) {
               int rx = this.buffer.getInt((int)pos);
               int rz = this.buffer.getInt((int)pos + 4);
               long offset = this.buffer.getLong((int)pos + 8);
               if (offset < 131136L || offset + this.recordSize > candidateEnd || (offset & 7L) != 0L) {
                  return false;
               }

               loaded.put(key(rx, rz), offset);
               pos += 16L;
            }

            this.regionOffsets.clear();
            this.regionOffsets.putAll(loaded);
            this.remainingColumns.clear();

            for (Entry<Long, Long> entry : loaded.entrySet()) {
               this.remainingColumns.put(entry.getKey(), this.countRemaining(entry.getValue()));
            }

            this.dataAreaEnd = candidateEnd;
            this.activeIndexSlot = slot;
            this.indexGeneration = generation;
            return true;
         }
      } else {
         return false;
      }
   }

   private int countRemaining(long recordOffset) {
      int remaining = 0;
      long end = recordOffset + this.recordSize;

      for (long p = recordOffset; p < end; p += 12L) {
         if (this.buffer.getShort((int)p) == -32768) {
            remaining++;
         }
      }

      return remaining;
   }

   private static int indexSlotOffset(int slot) {
      return slot == 0 ? 64 : 65600;
   }

   private static int inactiveSlot(int slot) {
      return slot == 0 ? 1 : 0;
   }

   private void remap(long size) throws IOException {
      if (this.buffer != null) {
         unmap(this.buffer);
      }

      this.buffer = this.channel.map(MapMode.READ_WRITE, 0L, size);
   }

   private static void unmap(MappedByteBuffer buffer) {
      if (buffer != null && !unmapUnavailable) {
         try {
            Unsafe unsafe = unmapUnsafe;
            Method invokeCleaner = unmapMethod;
            if (unsafe == null || invokeCleaner == null) {
               synchronized (LodRegionFile.class) {
                  unsafe = unmapUnsafe;
                  invokeCleaner = unmapMethod;
                  if (unsafe == null) {
                     Field theUnsafeField = Unsafe.class.getDeclaredField("theUnsafe");
                     theUnsafeField.setAccessible(true);
                     unsafe = (Unsafe)theUnsafeField.get(null);
                     unmapUnsafe = unsafe;
                  }

                  if (invokeCleaner == null) {
                     invokeCleaner = Unsafe.class.getDeclaredMethod("invokeCleaner", ByteBuffer.class);
                     unmapMethod = invokeCleaner;
                  }
               }
            }

            invokeCleaner.invoke(unsafe, buffer);
         } catch (RuntimeException | ReflectiveOperationException var7) {
            unmapUnavailable = true;
            Constants.LOG.warn("Ecstatic could not unmap a region file buffer; leaving it to the garbage collector", var7);
         }
      }
   }

   private static long key(int regionX, int regionZ) {
      return (long)regionX << 32 | regionZ & 4294967295L;
   }

   private void ensureOpen() {
      if (this.closed) {
         throw new IllegalStateException("LodRegionFile is closed");
      }
   }

   private void checkColumnBounds(int localX, int localZ) {
      if (localX < 0 || localX >= this.samplesPerAxis) {
         throw new IllegalArgumentException("localX " + localX + " is outside [0, " + this.samplesPerAxis + ")");
      } else if (localZ < 0 || localZ >= this.samplesPerAxis) {
         throw new IllegalArgumentException("localZ " + localZ + " is outside [0, " + this.samplesPerAxis + ")");
      }
   }

   private long offsetFor(RegionCoord region) throws IOException {
      long k = key(region.x(), region.z());
      Long existing = this.regionOffsets.get(k);
      if (existing != null) {
         return existing;
      } else if (this.regionOffsets.size() >= 4096) {
         throw new IOException("ecstatic region index capacity exceeded (4096 regions per level file)");
      } else {
         long offset = this.dataAreaEnd;
         long newDataEnd = offset + this.recordSize;
         if (newDataEnd > this.buffer.capacity()) {
            this.file.setLength(newDataEnd);
            this.remap(newDataEnd);
         }

         for (long p = offset; p < newDataEnd; p += 12L) {
            this.buffer.putLong((int)p, Long.MIN_VALUE);
            this.buffer.putInt((int)p + 8, 0);
         }

         this.dataAreaEnd = newDataEnd;
         this.regionOffsets.put(k, offset);
         this.remainingColumns.put(k, this.samplesPerAxis * this.samplesPerAxis);
         this.dirty = true;
         return offset;
      }
   }

   private static int packBiomeId(int biomeRawId, boolean actualTree) {
      int clamped = biomeRawId;
      if (biomeRawId < 0 || biomeRawId > 32767) {
         if (!warnedBiomeId) {
            warnedBiomeId = true;
            Constants.LOG.warn("Ecstatic biome id {} does not fit in 15 bits; using {} for this and future columns", biomeRawId, 32767);
         }

         clamped = 32767;
      }

      return clamped | (actualTree ? 32768 : 0);
   }

   public synchronized void writeColumn(RegionCoord region, int localX, int localZ, HeightmapColumn column) throws IOException {
      this.ensureOpen();
      this.checkColumnBounds(localX, localZ);
      long recordOffset = this.offsetFor(region);
      long columnOffset = recordOffset + (localZ * this.samplesPerAxis + localX) * 12L;
      if (columnOffset < recordOffset || columnOffset + 12L > recordOffset + this.recordSize) {
         throw new IllegalArgumentException("column offset " + columnOffset + " is outside record at " + recordOffset);
      } else if (this.buffer.getShort((int)columnOffset) == -32768) {
         int packedBiomeRawId = packBiomeId(column.biomeRawId(), column.actualTree());
         int colorRgb = column.colorRgb() & 16777215;
         int densityQ16 = Math.round(Mth.clamp(column.treeDensityPerBlockArea(), 0.0F, 1.0F) * 65535.0F);
         int surfaceByte = column.surfaceKind().ordinal() & 63 | (column.hasWater() ? 64 : 0) | (column.actualData() ? 128 : 0);
         int treeByte = column.treeStyleGroup() & 127 | (column.frozen() ? 128 : 0);
         this.buffer.putShort((int)columnOffset, (short)column.height());
         this.buffer.putShort((int)columnOffset + 2, (short)packedBiomeRawId);
         this.buffer.putInt((int)columnOffset + 4, colorRgb);
         this.buffer.putShort((int)columnOffset + 8, (short)densityQ16);
         this.buffer.put((int)columnOffset + 10, (byte)surfaceByte);
         this.buffer.put((int)columnOffset + 11, (byte)treeByte);
         this.dirty = true;
         long k = key(region.x(), region.z());
         Integer remaining = this.remainingColumns.get(k);
         if (remaining != null && remaining > 0) {
            this.remainingColumns.put(k, remaining - 1);
         }
      }
   }

   public synchronized HeightmapColumn readColumn(RegionCoord region, int localX, int localZ) {
      this.ensureOpen();
      this.checkColumnBounds(localX, localZ);
      Long recordOffset = this.regionOffsets.get(key(region.x(), region.z()));
      if (recordOffset == null) {
         return null;
      } else {
         long columnOffset = recordOffset + (localZ * this.samplesPerAxis + localX) * 12L;
         if (columnOffset >= recordOffset && columnOffset + 12L <= recordOffset + this.recordSize) {
            short height = this.buffer.getShort((int)columnOffset);
            if (height == -32768) {
               return null;
            } else {
               int packedBiomeRawId = this.buffer.getShort((int)columnOffset + 2) & '\uffff';
               int biomeRawId = packedBiomeRawId & 32767;
               boolean actualTree = (packedBiomeRawId & 32768) != 0;
               int colorRgb = this.buffer.getInt((int)columnOffset + 4);
               int densityQ16 = this.buffer.getShort((int)columnOffset + 8) & '\uffff';
               float treeDensityPerBlockArea = densityQ16 / 65535.0F;
               int surfaceByte = this.buffer.get((int)columnOffset + 10) & 255;
               SurfaceKind surfaceKind = SurfaceKind.fromOrdinal(surfaceByte & 63);
               boolean hasWater = (surfaceByte & 64) != 0;
               boolean actualData = (surfaceByte & 128) != 0;
               int treeByte = this.buffer.get((int)columnOffset + 11) & 255;
               int treeStyleGroup = treeByte & 127;
               boolean frozen = (treeByte & 128) != 0;
               return new HeightmapColumn(
                  height, biomeRawId, colorRgb, treeDensityPerBlockArea, surfaceKind, treeStyleGroup, hasWater, frozen, actualData, actualTree
               );
            }
         } else {
            throw new IllegalArgumentException("column offset " + columnOffset + " is outside record at " + recordOffset);
         }
      }
   }

   public synchronized boolean hasRegion(RegionCoord region) {
      this.ensureOpen();
      return this.regionOffsets.containsKey(key(region.x(), region.z()));
   }

   public synchronized boolean isFullySampled(RegionCoord region) {
      this.ensureOpen();
      long k = key(region.x(), region.z());
      if (!this.regionOffsets.containsKey(k)) {
         return false;
      } else {
         Integer remaining = this.remainingColumns.get(k);
         return remaining != null && remaining == 0;
      }
   }

   public synchronized Set<RegionCoord> regions() {
      this.ensureOpen();
      Set<RegionCoord> result = new HashSet<>();

      for (long k : this.regionOffsets.keySet()) {
         result.add(new RegionCoord((int)(k >> 32), (int)k));
      }

      return result;
   }

   public synchronized void flush() throws IOException {
      this.ensureOpen();
      this.flushInternal();
   }

   private void flushInternal() throws IOException {
      if (this.dirty) {
         int regionCount = this.regionOffsets.size();
         if (regionCount > 4096) {
            throw new IOException("ecstatic region index capacity exceeded (4096 regions per level file)");
         } else {
            int slot = inactiveSlot(this.activeIndexSlot);
            long indexStart = indexSlotOffset(slot);
            long pos = indexStart;

            for (Entry<Long, Long> entry : this.regionOffsets.entrySet()) {
               long k = entry.getKey();
               int rx = (int)(k >> 32);
               int rz = (int)k;
               this.buffer.putInt((int)pos, rx);
               this.buffer.putInt((int)pos + 4, rz);
               this.buffer.putLong((int)pos + 8, entry.getValue());
               pos += 16L;
            }

            this.buffer.force();
            this.buffer.putInt(20, regionCount);
            this.buffer.putLong(24, this.dataAreaEnd);
            this.buffer.putInt(32, slot);
            this.buffer.putInt(36, ++this.indexGeneration);
            this.buffer.force();
            this.activeIndexSlot = slot;
            this.dirty = false;
         }
      }
   }

   @Override
   public synchronized void close() throws IOException {
      if (!this.closed) {
         this.closed = true;
         IOException failure = null;

         try {
            this.flushInternal();
         } catch (IOException var16) {
            failure = var16;
         } finally {
            try {
               unmap(this.buffer);
            } catch (RuntimeException var19) {
               if (failure == null) {
                  failure = new IOException("Failed to unmap region file buffer", var19);
               } else {
                  failure.addSuppressed(var19);
               }
            }

            this.buffer = null;

            try {
               this.channel.close();
            } catch (IOException var18) {
               if (failure == null) {
                  failure = var18;
               } else {
                  failure.addSuppressed(var18);
               }
            }

            try {
               this.file.close();
            } catch (IOException var17) {
               if (failure != null) {
                  failure.addSuppressed(var17);
               }
            }
         }

         if (failure != null) {
            throw failure;
         }
      }
   }
}
