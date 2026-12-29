package com.angryalchemist.ecstatic.sample;

import com.angryalchemist.ecstatic.storage.SurfaceKind;

public record SurfaceSample(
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
