package com.angryalchemist.ecstatic.render;

import com.angryalchemist.ecstatic.storage.HeightmapColumn;
import com.angryalchemist.ecstatic.storage.SurfaceKind;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.block.model.BlockModelPart;
import net.minecraft.client.renderer.block.model.BlockStateModel;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowyDirtBlock;
import net.minecraft.world.level.block.state.BlockState;

final class SurfaceMaterial {
   static final SurfaceMaterial GRASS = new SurfaceMaterial(SurfaceKind.GRASS, Blocks.GRASS_BLOCK.defaultBlockState(), Blocks.DIRT.defaultBlockState());
   static final SurfaceMaterial DIRT = new SurfaceMaterial(SurfaceKind.DIRT, Blocks.DIRT.defaultBlockState(), Blocks.DIRT.defaultBlockState());
   static final SurfaceMaterial STONE = new SurfaceMaterial(SurfaceKind.STONE, Blocks.STONE.defaultBlockState(), Blocks.STONE.defaultBlockState());
   static final SurfaceMaterial SAND = new SurfaceMaterial(SurfaceKind.SAND, Blocks.SAND.defaultBlockState(), Blocks.SAND.defaultBlockState());
   static final SurfaceMaterial SNOW = new SurfaceMaterial(
      SurfaceKind.SNOW, Blocks.SNOW_BLOCK.defaultBlockState(), (BlockState)Blocks.GRASS_BLOCK.defaultBlockState().setValue(SnowyDirtBlock.SNOWY, true)
   );
   static final SurfaceMaterial SNOW_ON_STONE = new SurfaceMaterial(
      SurfaceKind.SNOW_ON_STONE, Blocks.SNOW_BLOCK.defaultBlockState(), Blocks.STONE.defaultBlockState()
   );
   static final SurfaceMaterial RED_SAND = new SurfaceMaterial(SurfaceKind.RED_SAND, Blocks.RED_SAND.defaultBlockState(), Blocks.RED_SAND.defaultBlockState());
   static final SurfaceMaterial TERRACOTTA = new SurfaceMaterial(
      SurfaceKind.TERRACOTTA, Blocks.TERRACOTTA.defaultBlockState(), Blocks.TERRACOTTA.defaultBlockState()
   );
   static final SurfaceMaterial GRAVEL = new SurfaceMaterial(SurfaceKind.GRAVEL, Blocks.GRAVEL.defaultBlockState(), Blocks.GRAVEL.defaultBlockState());
   static final SurfaceMaterial PODZOL = new SurfaceMaterial(SurfaceKind.PODZOL, Blocks.PODZOL.defaultBlockState(), Blocks.DIRT.defaultBlockState());
   static final SurfaceMaterial MYCELIUM = new SurfaceMaterial(SurfaceKind.MYCELIUM, Blocks.MYCELIUM.defaultBlockState(), Blocks.DIRT.defaultBlockState());
   static final SurfaceMaterial ICE = new SurfaceMaterial(SurfaceKind.ICE, Blocks.PACKED_ICE.defaultBlockState(), Blocks.PACKED_ICE.defaultBlockState());
   static final SurfaceMaterial MUD = new SurfaceMaterial(SurfaceKind.MUD, Blocks.MUD.defaultBlockState(), Blocks.MUD.defaultBlockState());
   static final SurfaceMaterial MOSS = new SurfaceMaterial(SurfaceKind.MOSS, Blocks.MOSS_BLOCK.defaultBlockState(), Blocks.MOSS_BLOCK.defaultBlockState());
   static final SurfaceMaterial CLAY = new SurfaceMaterial(SurfaceKind.CLAY, Blocks.CLAY.defaultBlockState(), Blocks.CLAY.defaultBlockState());
   private final SurfaceKind kind;
   private final BlockState topState;
   private final BlockState sideState;
   private SurfaceMaterial.Sprite topSprite;
   private SurfaceMaterial.Sprite sideSprite;

   private SurfaceMaterial(SurfaceKind kind, BlockState topState, BlockState sideState) {
      this.kind = kind;
      this.topState = topState;
      this.sideState = sideState;
   }

   SurfaceKind kind() {
      return this.kind;
   }

   SurfaceMaterial.Sprite topSprite() {
      if (this.topSprite == null) {
         this.topSprite = resolveSprite(this.topState, Direction.UP);
         if ((this.kind == SurfaceKind.SNOW || this.kind == SurfaceKind.SNOW_ON_STONE) && !this.topSprite.tinted()) {
            this.topSprite = new SurfaceMaterial.Sprite(this.topSprite.u0(), this.topSprite.u1(), this.topSprite.v0(), this.topSprite.v1(), true);
         }
      }

      return this.topSprite;
   }

   SurfaceMaterial.Sprite sideSprite() {
      if (this.sideSprite == null) {
         this.sideSprite = resolveSprite(this.sideState, Direction.NORTH);
      }

      return this.sideSprite;
   }

   static SurfaceMaterial.Sprite resolveSprite(BlockState state, Direction face) {
      BlockStateModel model = Minecraft.getInstance().getBlockRenderer().getBlockModel(state);
      List<BlockModelPart> parts = model.collectParts(RandomSource.create());
      BakedQuad quad = null;

      for (BlockModelPart part : parts) {
         List<BakedQuad> quads = part.getQuads(face);
         if (quads.isEmpty()) {
            quads = part.getQuads(null);
         }

         if (!quads.isEmpty()) {
            quad = quads.get(0);
            break;
         }
      }

      TextureAtlasSprite sprite = quad == null ? model.particleIcon() : quad.sprite();
      boolean tinted = quad != null && quad.tintIndex() >= 0;
      return new SurfaceMaterial.Sprite(sprite.getU0(), sprite.getU1(), sprite.getV0(), sprite.getV1(), tinted);
   }

   static SurfaceMaterial forKind(SurfaceKind kind) {
      return switch (kind) {
         case GRASS -> GRASS;
         case DIRT -> DIRT;
         case STONE -> STONE;
         case SAND -> SAND;
         case SNOW -> SNOW;
         case SNOW_ON_STONE -> SNOW_ON_STONE;
         case RED_SAND -> RED_SAND;
         case TERRACOTTA -> TERRACOTTA;
         case GRAVEL -> GRAVEL;
         case PODZOL -> PODZOL;
         case MYCELIUM -> MYCELIUM;
         case ICE -> ICE;
         case MUD -> MUD;
         case MOSS -> MOSS;
         case CLAY -> CLAY;
      };
   }

   static SurfaceMaterial classify(HeightmapColumn column, float slope) {
      if (column.actualData()) {
         return forKind(column.surfaceKind());
      } else {
         SurfaceKind base = column.surfaceKind();

         return switch (base) {
            case STONE -> slope >= 0.6F ? STONE : GRAVEL;
            case SAND -> slope < 0.6F ? SAND : (slope >= 1.25F ? STONE : DIRT);
            case SNOW, SNOW_ON_STONE -> slope < 0.9F ? SNOW : (slope < 1.25F ? SNOW_ON_STONE : STONE);
            case RED_SAND, TERRACOTTA -> slope >= 0.6F ? TERRACOTTA : RED_SAND;
            case GRAVEL, PODZOL, MYCELIUM, MUD, MOSS, CLAY -> slope >= 1.25F ? STONE : (slope >= 0.9F ? DIRT : forKind(base));
            case ICE -> ICE;
            default -> slope >= 1.25F ? STONE : (slope >= 0.6F ? DIRT : GRASS);
         };
      }
   }

   record Sprite(float u0, float u1, float v0, float v1, boolean tinted) {
   }
}
