package com.angryalchemist.ecstatic.render;

import com.angryalchemist.ecstatic.Constants;
import com.angryalchemist.ecstatic.Ecstatic;
import com.angryalchemist.ecstatic.lod.RegionCoord;
import com.angryalchemist.ecstatic.lod.RegionLodCoordinator;
import com.angryalchemist.ecstatic.storage.HeightmapColumn;
import com.angryalchemist.ecstatic.storage.LodRegionFile;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.textures.TextureFormat;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * First-stage terrain renderer: flat-colored heightmap, plain vertex colors, vanilla shaders only
 * (kept simple for Zink). Textures, trees, fog, lighting and clouds are not ported yet.
 */
public final class SimpleLodRenderer {
    private static final RenderPipeline PIPELINE = RenderPipelines.register(
        RenderPipeline.builder(RenderPipelines.MATRICES_PROJECTION_SNIPPET)
            .withLocation(Identifier.fromNamespaceAndPath("ecstatic", "pipeline/lod_terrain"))
            .withVertexShader("core/position_color")
            .withFragmentShader("core/position_color")
            .withVertexFormat(DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS)
            .withCull(false)
            .build()
    );

    private record Mesh(RegionCoord region, GpuBuffer vertices, int indexCount) {
    }

    private static final Map<RegionCoord, Mesh> MESHES = new HashMap<>();
    private static final Map<RegionCoord, Integer> PENDING = new LinkedHashMap<>();
    private static final ByteBufferBuilder BYTES = new ByteBufferBuilder(1 << 18);
    private static RegionLodCoordinator current;
    private static GpuTexture depth;
    private static GpuTextureView depthView;
    private static boolean failed;

    private SimpleLodRenderer() {
    }

    public static void render() {
        if (failed) {
            return;
        }

        try {
            draw();
        } catch (RuntimeException e) {
            failed = true;
            Constants.LOG.error("Ecstatic LOD rendering failed and was turned off", e);
        }
    }

    private static void draw() {
        Minecraft client = Minecraft.getInstance();
        RegionLodCoordinator coordinator = Ecstatic.activeCoordinator();
        if (coordinator != current) {
            MESHES.values().forEach(mesh -> mesh.vertices().close());
            MESHES.clear();
            PENDING.clear();
            current = coordinator;
        }

        if (coordinator == null || client.level == null || client.level.dimension() != Level.OVERWORLD) {
            return;
        }

        Vec3 camera = client.gameRenderer.getMainCamera().position();
        coordinator.tick(camera.x / 16.0, camera.z / 16.0, camera.y);
        coordinator.drainBootstrapReady();

        for (RegionLodCoordinator.RegionReadyResult result : coordinator.drainReady()) {
            if (result.level() < 0) {
                PENDING.remove(result.region());
                Mesh old = MESHES.remove(result.region());
                if (old != null) {
                    old.vertices().close();
                }
            } else {
                PENDING.put(result.region(), result.level());
            }
        }

        // One region per frame keeps stutter and memory spikes low.
        if (!PENDING.isEmpty()) {
            var iterator = PENDING.entrySet().iterator();
            var next = iterator.next();
            iterator.remove();
            build(coordinator.fileForLevel(next.getValue()), next.getKey(), next.getValue());
        }

        if (MESHES.isEmpty()) {
            return;
        }

        float farthest = 512.0F;
        for (RegionCoord region : MESHES.keySet()) {
            double dx = region.originBlockX() + 256 - camera.x;
            double dz = region.originBlockZ() + 256 - camera.z;
            farthest = Math.max(farthest, (float) Math.sqrt(dx * dx + dz * dz) + 512.0F);
        }

        // Shrinking the world around the camera looks identical but stays inside the far plane.
        float scale = Math.min(1.0F, client.gameRenderer.getDepthFar() * 0.9F / farthest);

        double time = (client.level.getDayTime() % 24000L) / 24000.0;
        float light = (float) Math.max(0.25, Math.min(1.0, 0.6 + Math.sin(time * Math.PI * 2.0)));
        Vector4f tint = new Vector4f(light, light, light, 1.0F);

        List<Mesh> meshes = new ArrayList<>(MESHES.values());
        List<GpuBufferSlice> transforms = new ArrayList<>(meshes.size());
        for (Mesh mesh : meshes) {
            Matrix4f modelView = new Matrix4f(RenderSystem.getModelViewMatrix())
                .scale(scale)
                .translate(
                    (float) (mesh.region().originBlockX() - camera.x),
                    (float) -camera.y,
                    (float) (mesh.region().originBlockZ() - camera.z)
                );
            transforms.add(RenderSystem.getDynamicUniforms().writeTransform(modelView, tint, new Vector3f(), new Matrix4f()));
        }

        RenderTarget target = client.getMainRenderTarget();
        ensureDepth(target.width, target.height);
        RenderSystem.AutoStorageIndexBuffer indices = RenderSystem.getSequentialBuffer(VertexFormat.Mode.QUADS);
        int most = 0;
        for (Mesh mesh : meshes) {
            most = Math.max(most, mesh.indexCount());
        }

        GpuBuffer indexBuffer = indices.getBuffer(most);

        // A private depth buffer, so real chunks drawn afterwards always cover the LOD terrain.
        try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
            () -> "Ecstatic LOD terrain", target.getColorTextureView(), OptionalInt.empty(), depthView, OptionalDouble.of(1.0))) {
            pass.setPipeline(PIPELINE);
            RenderSystem.bindDefaultUniforms(pass);
            pass.setIndexBuffer(indexBuffer, indices.type());

            for (int i = 0; i < meshes.size(); i++) {
                pass.setUniform("DynamicTransforms", transforms.get(i));
                pass.setVertexBuffer(0, meshes.get(i).vertices());
                pass.drawIndexed(0, 0, meshes.get(i).indexCount(), 1);
            }
        }
    }

    private static void ensureDepth(int width, int height) {
        if (depth != null && depth.getWidth(0) == width && depth.getHeight(0) == height) {
            return;
        }

        if (depth != null) {
            depthView.close();
            depth.close();
        }

        depth = RenderSystem.getDevice().createTexture(
            "Ecstatic LOD depth", GpuTexture.USAGE_RENDER_ATTACHMENT, TextureFormat.DEPTH32, width, height, 1, 1);
        depthView = RenderSystem.getDevice().createTextureView(depth);
    }

    private static void build(LodRegionFile file, RegionCoord region, int level) {
        // At most 64x64 cells per region (32x32 far away) to fit on low-memory devices.
        int cellsPerAxis = Math.min(file.samplesPerAxis, level >= 4 ? 32 : 64);
        int step = file.samplesPerAxis / cellsPerAxis;
        float size = 512.0F / cellsPerAxis;
        HeightmapColumn[] cells = new HeightmapColumn[cellsPerAxis * cellsPerAxis];
        for (int z = 0; z < cellsPerAxis; z++) {
            for (int x = 0; x < cellsPerAxis; x++) {
                cells[z * cellsPerAxis + x] = file.readColumn(region, x * step, z * step);
            }
        }

        BufferBuilder buffer = new BufferBuilder(BYTES, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        for (int z = 0; z < cellsPerAxis; z++) {
            for (int x = 0; x < cellsPerAxis; x++) {
                HeightmapColumn column = cells[z * cellsPerAxis + x];
                if (column == null) {
                    continue;
                }

                float x0 = x * size;
                float z0 = z * size;
                float x1 = x0 + size;
                float z1 = z0 + size;
                float y = top(column);
                int color = color(column);
                quad(buffer, color, x0, y, z0, x0, y, z1, x1, y, z1, x1, y, z0);

                int side = shade(color, 0.7F);
                float west = neighbor(cells, cellsPerAxis, x - 1, z, y);
                float east = neighbor(cells, cellsPerAxis, x + 1, z, y);
                float north = neighbor(cells, cellsPerAxis, x, z - 1, y);
                float south = neighbor(cells, cellsPerAxis, x, z + 1, y);
                if (west < y) {
                    quad(buffer, side, x0, y, z0, x0, west, z0, x0, west, z1, x0, y, z1);
                }

                if (east < y) {
                    quad(buffer, side, x1, y, z1, x1, east, z1, x1, east, z0, x1, y, z0);
                }

                if (north < y) {
                    quad(buffer, side, x1, y, z0, x1, north, z0, x0, north, z0, x0, y, z0);
                }

                if (south < y) {
                    quad(buffer, side, x0, y, z1, x0, south, z1, x1, south, z1, x1, y, z1);
                }
            }
        }

        Mesh old = MESHES.remove(region);
        if (old != null) {
            old.vertices().close();
        }

        try (MeshData data = buffer.build()) {
            if (data != null) {
                GpuBuffer vertices = RenderSystem.getDevice()
                    .createBuffer(() -> "Ecstatic LOD region", GpuBuffer.USAGE_VERTEX, data.vertexBuffer());
                MESHES.put(region, new Mesh(region, vertices, data.drawState().indexCount()));
            }
        }
    }

    private static float top(HeightmapColumn column) {
        return column.hasWater() ? Math.max(column.height(), 63) : column.height();
    }

    private static float neighbor(HeightmapColumn[] cells, int axis, int x, int z, float y) {
        if (x < 0 || z < 0 || x >= axis || z >= axis || cells[z * axis + x] == null) {
            return y - 16.0F;
        }

        return top(cells[z * axis + x]);
    }

    private static int color(HeightmapColumn column) {
        if (column.hasWater()) {
            return column.frozen() ? 0xFF9FC4E8 : 0xFF3A62B0;
        }

        return switch (column.surfaceKind().name()) {
            case "STONE" -> 0xFF7A7A7A;
            case "SAND" -> 0xFFD6CB96;
            case "SNOW", "SNOW_ON_STONE" -> 0xFFF0F4F8;
            case "RED_SAND" -> 0xFFB45F24;
            case "GRAVEL" -> 0xFF857F7C;
            case "DIRT" -> 0xFF806044;
            case "ICE" -> 0xFF9FC4E8;
            case "MUD" -> 0xFF3C3A3E;
            case "CLAY" -> 0xFF9EA4B0;
            default -> 0xFF000000 | column.colorRgb();
        };
    }

    private static int shade(int argb, float factor) {
        int r = (int) ((argb >> 16 & 255) * factor);
        int g = (int) ((argb >> 8 & 255) * factor);
        int b = (int) ((argb & 255) * factor);
        return 0xFF000000 | r << 16 | g << 8 | b;
    }

    private static void quad(BufferBuilder buffer, int color, float... p) {
        for (int i = 0; i < 12; i += 3) {
            buffer.addVertex(p[i], p[i + 1], p[i + 2]).setColor(color);
        }
    }
}
