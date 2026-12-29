package com.angryalchemist.ecstatic.lod;

public final class RingConfig {
   private final int[] outerBoundaryChunks = new int[7];
   public final int hysteresisChunks;
   public static final int RING_START_MARGIN_CHUNKS = 20;
   public static final int FADE_START_INSIDE_CHUNKS = 5;
   public static final int FADE_END_BEYOND_CHUNKS = 1;
   private static final int DEFAULT_LOD1_WIDTH = 16;
   private static final int DEFAULT_LOD2_WIDTH = 32;
   private static final int DEFAULT_LOD3_WIDTH = 64;
   private static final int DEFAULT_LOD4_WIDTH = 128;
   private static final int DEFAULT_LOD5_WIDTH = 1024;
   private static final int DEFAULT_LOD6_WIDTH = 1024;
   private static final int DEFAULT_HYSTERESIS_CHUNKS = 4;

   public RingConfig(int renderDistanceChunks, int lod1Width, int lod2Width, int lod3Width, int lod4Width, int lod5Width, int lod6Width, int hysteresisChunks) {
      this.outerBoundaryChunks[0] = Math.max(0, renderDistanceChunks);
      this.outerBoundaryChunks[1] = this.outerBoundaryChunks[0] + Math.max(0, lod1Width);
      this.outerBoundaryChunks[2] = this.outerBoundaryChunks[1] + Math.max(0, lod2Width);
      this.outerBoundaryChunks[3] = this.outerBoundaryChunks[2] + Math.max(0, lod3Width);
      this.outerBoundaryChunks[4] = this.outerBoundaryChunks[3] + Math.max(0, lod4Width);
      this.outerBoundaryChunks[5] = this.outerBoundaryChunks[4] + Math.max(0, lod5Width);
      this.outerBoundaryChunks[6] = this.outerBoundaryChunks[5] + Math.max(0, lod6Width);
      this.hysteresisChunks = hysteresisChunks;
   }

   public static RingConfig defaults(int renderDistanceChunks) {
      return new RingConfig(renderDistanceChunks, 16, 32, 64, 128, 1024, 1024, 4);
   }

   public static RingConfig scaled(
      int renderDistanceChunks,
      int lod1Width,
      int lod2Width,
      int lod3Width,
      int lod4Width,
      int lod5Width,
      int lod6Width,
      int hysteresisChunks,
      float widthScale
   ) {
      return new RingConfig(
         renderDistanceChunks,
         scaleWidth(lod1Width, widthScale),
         scaleWidth(lod2Width, widthScale),
         scaleWidth(lod3Width, widthScale),
         scaleWidth(lod4Width, widthScale),
         scaleWidth(lod5Width, widthScale),
         scaleWidth(lod6Width, widthScale),
         hysteresisChunks
      );
   }

   private static int scaleWidth(int baseWidth, float widthScale) {
      return Math.max(1, Math.round(baseWidth * widthScale));
   }

   public static int ring1StartChunks(int clientRenderDistanceChunks) {
      return Math.max(2, clientRenderDistanceChunks - 20);
   }

   public static double fadeStartChunks(int clientRenderDistanceChunks) {
      return Math.max(0, clientRenderDistanceChunks - 5);
   }

   public static float fadeStartBlocks(int clientRenderDistanceChunks) {
      return (float)(fadeStartChunks(clientRenderDistanceChunks) * 16.0);
   }

   public static float fadeEndBlocks(int clientRenderDistanceChunks) {
      return (clientRenderDistanceChunks + 1) * 16.0F;
   }

   public int outerBoundary(int level) {
      if (level >= 0 && level < this.outerBoundaryChunks.length) {
         return this.outerBoundaryChunks[level];
      } else {
         throw new IllegalArgumentException("Invalid LOD level: " + level);
      }
   }

   public int resolveLevel(double distanceChunks, int previousLevel) {
      int level = previousLevel;

      while (level < 6 && distanceChunks > this.outerBoundary(level) + this.hysteresisChunks) {
         level++;
      }

      while (level > 0 && distanceChunks < this.outerBoundary(level - 1) - this.hysteresisChunks) {
         level--;
      }

      return level;
   }

   public int classify(double distanceChunks) {
      for (int level = 0; level <= 6; level++) {
         if (distanceChunks <= this.outerBoundary(level)) {
            return level;
         }
      }

      return 6;
   }
}
