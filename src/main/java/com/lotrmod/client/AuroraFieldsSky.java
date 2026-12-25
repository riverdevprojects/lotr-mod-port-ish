package com.lotrmod.client;

import com.lotrmod.LOTRMod;
import com.lotrmod.command.MiddleEarthCommand;
import com.lotrmod.worldgen.forodwaith.ForodwaithBiome;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.DimensionSpecialEffects;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.material.FogType;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;

/**
 * The Aurora Fields' night sky: a few thin, soft green-to-violet curtains high
 * in the sky, drawn right after the vanilla sky and before any terrain.
 *
 * <p>Only drawn in {@code lotrmod:middleearth}, with the camera in
 * {@code lotrmod:forodwaith_aurora_fields} (faded over two seconds as the
 * camera crosses the border), in full night, and under a clear sky: rain,
 * snowfall and thunder fade it out entirely, and clouds and weather are drawn
 * over it afterwards. Otherwise this changes no render state at all.
 *
 * <p>The bands write no depth and are blended additively, so terrain (the
 * snowy conifers included) still draws over them with correct depth, and the
 * transparent parts add nothing: there is no dark plane. They hang in the sky
 * like the stars, fixed to the world's directions and not to the camera's
 * position, and drift on a ten-minute cycle tied to game time, so they look
 * the same for every player in a world.
 */
@EventBusSubscriber(modid = LOTRMod.MODID, value = Dist.CLIENT)
public final class AuroraFieldsSky {
    private AuroraFieldsSky() {}

    private static final ResourceKey<Biome> AURORA_FIELDS = ForodwaithBiome.AURORA_FIELDS.key();
    private static final float FADE_PER_TICK = 1.0F / 40.0F;

    private static final float TAU = (float) (Math.PI * 2.0);
    private static final float DEG = (float) (Math.PI / 180.0);
    /**
     * Animation cycle in game ticks. Every time term below turns a whole number
     * of times per cycle, so the wrap-around is seamless.
     */
    private static final long PERIOD = 12000L;

    /** Upper bound of a band's opacity under additive blending, i.e. its brightness. */
    private static final float PEAK_ALPHA = 0.32F;
    private static final int SEGMENTS = 40;
    private static final float AZIMUTH_WOBBLE = 4.0F * DEG;
    private static final float FOLD_DEPTH = 9.0F;

    // The curtain's vertical profile, from its lower edge (v = 0) to its upper
    // edge (v = 1): both edges fully transparent, brightest low down, green
    // turning teal and then violet towards the top.
    private static final float[] ROW_V = {0.0F, 0.16F, 0.48F, 0.78F, 1.0F};
    private static final float[] ROW_ALPHA = {0.0F, 1.0F, 0.6F, 0.32F, 0.0F};
    private static final float[] ROW_VIOLET = {0.0F, 0.0F, 0.4F, 0.85F, 1.0F};
    private static final int ROWS = ROW_V.length;
    private static final float[] ROW_R = new float[ROWS];
    private static final float[] ROW_G = new float[ROWS];
    private static final float[] ROW_B = new float[ROWS];

    static {
        float[] green = {0.30F, 1.00F, 0.62F};
        float[] violet = {0.66F, 0.34F, 1.00F};
        for (int row = 0; row < ROWS; row++) {
            float t = ROW_VIOLET[row];
            ROW_R[row] = Mth.lerp(t, green[0], violet[0]);
            ROW_G[row] = Mth.lerp(t, green[1], violet[1]);
            ROW_B[row] = Mth.lerp(t, green[2], violet[2]);
        }
    }

    /**
     * One curtain. Azimuths are measured from north (-Z) towards east (+X).
     * Radii and heights are in sky units around the camera, kept within about
     * 110 so the bands stay inside the far plane at the smallest render
     * distance, as the stars (at 100) do.
     *
     * @param foldSpeed whole turns of the folds per {@link #PERIOD}
     */
    private record Band(float centre, float halfSpan, float radius, float bottom, float height,
            float intensity, float folds, int foldSpeed, float seed) {}

    private static final Band[] BANDS = {
            new Band(0.0F, 62.0F * DEG, 78.0F, 42.0F, 22.0F, 1.00F, 1.6F, 2, 0.13F),
            new Band(-78.0F * DEG, 44.0F * DEG, 74.0F, 36.0F, 18.0F, 0.65F, 1.2F, -1, 0.57F),
            new Band(70.0F * DEG, 48.0F * DEG, 80.0F, 46.0F, 16.0F, 0.50F, 2.1F, 3, 0.81F),
    };

    // Per-band scratch, reused every frame (render thread only)
    private static final float[] X = new float[SEGMENTS + 1];
    private static final float[] Z = new float[SEGMENTS + 1];
    private static final float[] BOTTOM = new float[SEGMENTS + 1];
    private static final float[] HEIGHT = new float[SEGMENTS + 1];
    private static final float[] GLOW = new float[SEGMENTS + 1];

    private static float fade;
    private static float prevFade;

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        prevFade = fade;
        if (level == null || !level.dimension().equals(MiddleEarthCommand.MIDDLE_EARTH)) {
            fade = prevFade = 0.0F;
            return;
        }
        if (minecraft.isPaused()) return;
        boolean inside = level.getBiome(minecraft.gameRenderer.getMainCamera().getBlockPosition()).is(AURORA_FIELDS);
        fade = Mth.clamp(fade + (inside ? FADE_PER_TICK : -FADE_PER_TICK), 0.0F, 1.0F);
    }

    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_SKY) return;
        if (fade <= 0.0F && prevFade <= 0.0F) return;
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        if (level == null || !level.dimension().equals(MiddleEarthCommand.MIDDLE_EARTH)
                || level.effects().skyType() != DimensionSpecialEffects.SkyType.NORMAL) return;

        // Wherever vanilla leaves the sky out, or fogs it over, so does this
        Camera camera = event.getCamera();
        if (camera.getFluidInCamera() != FogType.NONE) return;
        if (camera.getEntity() instanceof LivingEntity living
                && (living.hasEffect(MobEffects.BLINDNESS) || living.hasEffect(MobEffects.DARKNESS))) return;
        BlockPos eye = camera.getBlockPosition();
        if (level.effects().isFoggyAt(eye.getX(), eye.getZ())
                || minecraft.gui.getBossOverlay().shouldCreateWorldFog()) return;

        float partialTick = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        float strength = Mth.lerp(partialTick, prevFade, fade) * darkness(level, partialTick) * clearSky(level, partialTick);
        if (strength < 0.004F) return;
        draw(event.getModelViewMatrix(), level.getGameTime(), partialTick, strength);
    }

    /**
     * 0 through the day and dusk, rising to 1 once the night is fully dark
     * (about tick 15000) and back to 0 before dawn (about tick 23000).
     */
    private static float darkness(ClientLevel level, float partialTick) {
        float c = Mth.cos(level.getTimeOfDay(partialTick) * TAU); // 1 at noon, -1 at midnight
        float d = Mth.clamp((-c - 0.25F) / 0.5F, 0.0F, 1.0F);
        return d * d * (3.0F - 2.0F * d);
    }

    /** 1 under a clear sky, 0 in full rain or snowfall, and less again in a thunderstorm. */
    private static float clearSky(ClientLevel level, float partialTick) {
        float clear = 1.0F - level.getRainLevel(partialTick);
        return clear * clear * (1.0F - level.getThunderLevel(partialTick));
    }

    private static void draw(Matrix4f modelView, long gameTime, float partialTick, float strength) {
        float tau = (Math.floorMod(gameTime, PERIOD) + partialTick) / (float) PERIOD;

        // The camera's rotation only, as for the vanilla sky: the bands sit at
        // a fixed distance whichever way the camera has moved
        Matrix4fStack modelViewStack = RenderSystem.getModelViewStack();
        modelViewStack.pushMatrix();
        modelViewStack.set(modelView);
        RenderSystem.applyModelViewMatrix();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.enableBlend();
        RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        try {
            BufferBuilder builder = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            for (Band band : BANDS) emitBand(builder, band, tau, strength);
            MeshData mesh = builder.build();
            if (mesh != null) BufferUploader.drawWithShader(mesh);
        } finally {
            RenderSystem.enableCull();
            RenderSystem.depthMask(true);
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
            modelViewStack.popMatrix();
            RenderSystem.applyModelViewMatrix();
        }
    }

    private static void emitBand(BufferBuilder builder, Band band, float tau, float strength) {
        float peak = PEAK_ALPHA * band.intensity() * strength;
        float seed = band.seed();
        for (int i = 0; i <= SEGMENTS; i++) {
            float u = i / (float) SEGMENTS;
            float azimuth = band.centre() + band.halfSpan() * (2.0F * u - 1.0F)
                    + AZIMUTH_WOBBLE * Mth.sin(TAU * (0.7F * u + tau + seed));
            float radius = band.radius()
                    + FOLD_DEPTH * Mth.sin(TAU * (band.folds() * u + band.foldSpeed() * tau + seed));
            X[i] = radius * Mth.sin(azimuth);
            Z[i] = -radius * Mth.cos(azimuth);
            BOTTOM[i] = band.bottom() + 3.0F * Mth.sin(TAU * (1.1F * u - 2.0F * tau + 1.7F * seed));
            HEIGHT[i] = band.height() * (0.78F + 0.22F * Mth.sin(TAU * (2.3F * u + 3.0F * tau + 2.3F * seed)));
            // Slowly drifting brighter rays, between about a quarter and full brightness
            float brightness = 0.62F
                    + 0.24F * Mth.sin(TAU * (5.0F * u + 17.0F * tau + seed))
                    + 0.14F * Mth.sin(TAU * (12.0F * u - 41.0F * tau + 3.1F * seed));
            // Soft ends
            float s = Math.max(0.0F, Mth.sin((float) Math.PI * u));
            GLOW[i] = peak * brightness * s * Mth.sqrt(s);
        }
        for (int row = 0; row < ROWS - 1; row++) {
            for (int i = 0; i < SEGMENTS; i++) {
                vertex(builder, i, row);
                vertex(builder, i + 1, row);
                vertex(builder, i + 1, row + 1);
                vertex(builder, i, row + 1);
            }
        }
    }

    private static void vertex(BufferBuilder builder, int i, int row) {
        builder.addVertex(X[i], BOTTOM[i] + HEIGHT[i] * ROW_V[row], Z[i])
                .setColor(ROW_R[row], ROW_G[row], ROW_B[row], GLOW[i] * ROW_ALPHA[row]);
    }
}
