package com.angryalchemist.ecstatic.render;

import com.angryalchemist.ecstatic.Constants;
import com.angryalchemist.ecstatic.debug.LodDebugState;
import com.angryalchemist.ecstatic.storage.SurfaceKind;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;

public final class LodSettingsConfig {
   private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
   private static volatile LodSettingsConfig instance;
   private LodSettingsConfig.Data data = new LodSettingsConfig.Data();

   private LodSettingsConfig() {
      this.load();
   }

   public static LodSettingsConfig get() {
      LodSettingsConfig local = instance;
      if (local == null) {
         synchronized (LodSettingsConfig.class) {
            local = instance;
            if (local == null) {
               local = new LodSettingsConfig();
               instance = local;
            }
         }
      }

      return local;
   }

   boolean useLitVertexFormat() {
      return this.data.useLitVertexFormat;
   }

   void setUseLitVertexFormat(boolean useLitVertexFormat) {
      this.data.useLitVertexFormat = useLitVertexFormat;
   }

   boolean shaderWaterEnabled() {
      return this.data.shaderWaterEnabled;
   }

   void setShaderWaterEnabled(boolean shaderWaterEnabled) {
      this.data.shaderWaterEnabled = shaderWaterEnabled;
   }

   boolean frustumCullingEnabled() {
      return this.data.frustumCullingEnabled;
   }

   void setFrustumCullingEnabled(boolean frustumCullingEnabled) {
      this.data.frustumCullingEnabled = frustumCullingEnabled;
   }

   boolean oceanPlaneEnabled() {
      return this.data.oceanPlaneEnabled;
   }

   void setOceanPlaneEnabled(boolean oceanPlaneEnabled) {
      this.data.oceanPlaneEnabled = oceanPlaneEnabled;
   }

   boolean opaqueWaterEnabled() {
      return this.data.opaqueWaterEnabled;
   }

   void setOpaqueWaterEnabled(boolean opaqueWaterEnabled) {
      this.data.opaqueWaterEnabled = opaqueWaterEnabled;
   }

   boolean backfaceCullingEnabled() {
      return this.data.backfaceCullingEnabled;
   }

   float nightBrightness() {
      return this.data.nightBrightness;
   }

   void setNightBrightness(float value) {
      this.data.nightBrightness = Mth.clamp(value, 0.0F, 1.0F);
   }

   float dayBrightness() {
      return this.data.dayBrightness;
   }

   void setDayBrightness(float value) {
      this.data.dayBrightness = Mth.clamp(value, 0.0F, 1.0F);
   }

   float slopeShadingFloor() {
      return this.data.slopeShadingFloor;
   }

   void setSlopeShadingFloor(float value) {
      this.data.slopeShadingFloor = Mth.clamp(value, 0.0F, 1.0F);
   }

   float nearSlopeShadingFloor() {
      return this.data.nearSlopeShadingFloor;
   }

   void setNearSlopeShadingFloor(float value) {
      this.data.nearSlopeShadingFloor = Mth.clamp(value, 0.0F, 1.0F);
   }

   float structureSlopeShadingFloor() {
      return this.data.structureSlopeShadingFloor;
   }

   void setStructureSlopeShadingFloor(float value) {
      this.data.structureSlopeShadingFloor = Mth.clamp(value, 0.0F, 1.0F);
   }

   float saturationReduction() {
      return this.data.saturationReduction;
   }

   void setSaturationReduction(float value) {
      this.data.saturationReduction = Mth.clamp(value, 0.0F, 1.0F);
   }

   float sunReliefStrength() {
      return this.data.sunReliefStrength;
   }

   void setSunReliefStrength(float value) {
      this.data.sunReliefStrength = Mth.clamp(value, 0.0F, 1.0F);
   }

   float lightTemperature() {
      return this.data.lightTemperature;
   }

   void setLightTemperature(float value) {
      this.data.lightTemperature = Mth.clamp(value, 0.0F, 1.0F);
   }

   int nearTerrainTint(SurfaceKind kind) {
      return switch (kind) {
         case GRASS -> this.data.tintGrass;
         case DIRT, PODZOL, MYCELIUM, MUD, MOSS -> this.data.tintDirt;
         case STONE, GRAVEL, CLAY -> this.data.tintStone;
         case SAND -> this.data.tintSand;
         case SNOW, SNOW_ON_STONE, ICE -> this.data.tintSnow;
         case RED_SAND -> this.data.tintRedSand;
         case TERRACOTTA -> this.data.tintTerracotta;
      };
   }

   void setNearTerrainTint(SurfaceKind kind, int rgb) {
      int value = rgb & 16777215;
      switch (kind) {
         case GRASS:
            this.data.tintGrass = value;
            break;
         case DIRT:
         case PODZOL:
         case MYCELIUM:
         case MUD:
         case MOSS:
            this.data.tintDirt = value;
            break;
         case STONE:
         case GRAVEL:
         case CLAY:
            this.data.tintStone = value;
            break;
         case SAND:
            this.data.tintSand = value;
            break;
         case SNOW:
         case SNOW_ON_STONE:
         case ICE:
            this.data.tintSnow = value;
            break;
         case RED_SAND:
            this.data.tintRedSand = value;
            break;
         case TERRACOTTA:
            this.data.tintTerracotta = value;
      }
   }

   boolean debugToolsEnabled() {
      return this.data.debugToolsEnabled;
   }

   void setDebugToolsEnabled(boolean debugToolsEnabled) {
      this.data.debugToolsEnabled = debugToolsEnabled;
      LodDebugState.setEnabled(debugToolsEnabled);
   }

   void setBackfaceCullingEnabled(boolean backfaceCullingEnabled) {
      this.data.backfaceCullingEnabled = backfaceCullingEnabled;
   }

   int lod1SubStepBlocks() {
      return this.data.lod1SubStepBlocks == 2 ? 2 : 1;
   }

   void setLod1SubStepBlocks(int lod1SubStepBlocks) {
      this.data.lod1SubStepBlocks = lod1SubStepBlocks == 2 ? 2 : 1;
   }

   public float lodRenderDistanceScale() {
      return Mth.clamp(this.data.lodRenderDistanceScale, 0.25F, 2.0F);
   }

   void setLodRenderDistanceScale(float lodRenderDistanceScale) {
      this.data.lodRenderDistanceScale = Mth.clamp(lodRenderDistanceScale, 0.25F, 2.0F);
   }

   public int workerThreadCount() {
      int maxThreads = Math.max(1, Runtime.getRuntime().availableProcessors());
      return Mth.clamp(this.data.workerThreadCount, 1, maxThreads);
   }

   void setWorkerThreadCount(int workerThreadCount) {
      int maxThreads = Math.max(1, Runtime.getRuntime().availableProcessors());
      this.data.workerThreadCount = Mth.clamp(workerThreadCount, 1, maxThreads);
   }

   float fogFalloffScale() {
      return Mth.clamp(this.data.fogFalloffScale, 0.25F, 3.0F);
   }

   void setFogFalloffScale(float fogFalloffScale) {
      this.data.fogFalloffScale = Mth.clamp(fogFalloffScale, 0.25F, 3.0F);
   }

   float fogIntensity() {
      return Mth.clamp(this.data.fogIntensity, 0.0F, 1.0F);
   }

   void setFogIntensity(float fogIntensity) {
      this.data.fogIntensity = Mth.clamp(fogIntensity, 0.0F, 1.0F);
   }

   public synchronized void save() {
      try {
         Path dir = this.configDir();
         Files.createDirectories(dir);
         Path target = this.configFile();
         Path tempTarget = dir.resolve("settings.json.tmp");

         try (Writer writer = Files.newBufferedWriter(tempTarget)) {
            GSON.toJson(this.data, writer);
         }

         Files.move(tempTarget, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
      } catch (IOException var9) {
         Constants.LOG.error("Failed to save LOD settings config", var9);
      }
   }

   private void load() {
      Path file = this.configFile();
      if (Files.exists(file)) {
         try (Reader reader = Files.newBufferedReader(file)) {
            LodSettingsConfig.Data loaded = (LodSettingsConfig.Data)GSON.fromJson(reader, LodSettingsConfig.Data.class);
            if (loaded != null) {
               this.data = loaded;
            }

            this.sanitize();
            LodDebugState.setEnabled(this.data.debugToolsEnabled);
         } catch (RuntimeException | IOException var7) {
            Constants.LOG.error("Failed to load LOD settings config, keeping defaults", var7);
            this.data = new LodSettingsConfig.Data();
         }
      }
   }

   private void sanitize() {
      LodSettingsConfig.Data d = this.data;
      d.nightBrightness = Mth.clamp(d.nightBrightness, 0.0F, 1.0F);
      d.dayBrightness = Mth.clamp(d.dayBrightness, 0.0F, 1.0F);
      d.slopeShadingFloor = Mth.clamp(d.slopeShadingFloor, 0.0F, 1.0F);
      d.nearSlopeShadingFloor = Mth.clamp(d.nearSlopeShadingFloor, 0.0F, 1.0F);
      d.structureSlopeShadingFloor = Mth.clamp(d.structureSlopeShadingFloor, 0.0F, 1.0F);
      d.saturationReduction = Mth.clamp(d.saturationReduction, 0.0F, 1.0F);
      d.sunReliefStrength = Mth.clamp(d.sunReliefStrength, 0.0F, 1.0F);
      d.lightTemperature = Mth.clamp(d.lightTemperature, 0.0F, 1.0F);
      d.fogFalloffScale = Mth.clamp(d.fogFalloffScale, 0.25F, 3.0F);
      d.fogIntensity = Mth.clamp(d.fogIntensity, 0.0F, 1.0F);
      d.lodRenderDistanceScale = Mth.clamp(d.lodRenderDistanceScale, 0.25F, 2.0F);
      d.lod1SubStepBlocks = d.lod1SubStepBlocks == 2 ? 2 : 1;
      int maxThreads = Math.max(1, Runtime.getRuntime().availableProcessors());
      d.workerThreadCount = Mth.clamp(d.workerThreadCount, 1, maxThreads);
   }

   private Path configDir() {
      return Minecraft.getInstance().gameDirectory.toPath().resolve("config").resolve("ecstatic");
   }

   private Path configFile() {
      return this.configDir().resolve("settings.json");
   }

   static final class Data {
      boolean useLitVertexFormat = true;
      boolean shaderWaterEnabled = true;
      boolean frustumCullingEnabled = true;
      boolean oceanPlaneEnabled = true;
      boolean opaqueWaterEnabled = true;
      boolean backfaceCullingEnabled = false;
      boolean debugToolsEnabled = false;
      float nightBrightness = 0.34F;
      float dayBrightness = 0.88F;
      float slopeShadingFloor = 0.64F;
      float nearSlopeShadingFloor = 1.0F;
      float structureSlopeShadingFloor = 0.15F;
      float saturationReduction = 0.3F;
      float sunReliefStrength = 0.07F;
      float lightTemperature = 0.52F;
      int tintGrass = 16777215;
      int tintDirt = 13092807;
      int tintStone = 16777215;
      int tintSand = 16777215;
      int tintSnow = 16777215;
      int tintRedSand = 16777215;
      int tintTerracotta = 16777215;
      int lod1SubStepBlocks = 2;
      float lodRenderDistanceScale = 0.9F;
      int workerThreadCount = Math.max(1, Math.round(Runtime.getRuntime().availableProcessors() * 0.7F));
      float fogFalloffScale = 0.95F;
      float fogIntensity = 1.0F;
   }
}
