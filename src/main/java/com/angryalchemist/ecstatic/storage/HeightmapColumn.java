package com.angryalchemist.ecstatic.storage;

public record HeightmapColumn(
   int height,
   int biomeRawId,
   int colorRgb,
   float treeDensityPerBlockArea,
   SurfaceKind surfaceKind,
   int treeStyleGroup,
   boolean hasWater,
   boolean frozen,
   boolean actualData,
   boolean actualTree
) {
}
