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
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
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
 * Forodwaith's auroras: a few thin, soft green-to-violet curtains high in the
 * sky, drawn right after the vanilla sky and before any terrain.
 *
 * <p>Only drawn in {@code lotrmod:middleearth}, and only with the camera in
 * Forodwaith (faded over two seconds as the camera crosses a border):
 * <ul>
 *   <li>In {@code lotrmod:forodwaith_aurora_fields} the aurora is constant:
 *       every night, from dusk to dawn, and through snowfall and rain at no
 *       less than {@link #FIELDS_WEATHER_FLOOR} of its strength.</li>
 *   <li>Everywhere else in Forodwaith it comes on some nights only
 *       ({@link #randomAurora}): about one night in three, for an hour or so of
 *       game time between full dark and dawn, at its own brightness, in full night
 *       under a clear sky (rain, snowfall and thunder fade it out). Which nights,
 *       when and how bright follow from a fixed hash of the world's day number,
 *       so every player in a world sees the same sky; the server sends nothing.</li>
 * </ul>
 * Each night the curtains hang at their own yaw. Clouds and weather are drawn
 * over them afterwards. Otherwise this changes no render state at all, and as a
 * client-only subscriber it is never loaded on a dedicated server.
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

    /** How much the camera is in the Aurora Fields (constant auroras), faded over two seconds. */
    private static float fade;
    private static float prevFade;
    /** How much the camera is anywhere in Forodwaith (random auroras), faded the same way. */
    private static float northFade;
    private static float prevNorthFade;

    private static final ResourceKey<Biome> FORODWAITH = ResourceKey.create(Registries.BIOME,
            ResourceLocation.fromNamespaceAndPath(LOTRMod.MODID, "forodwaith"));

    // ── the random nights elsewhere in Forodwaith ──────────────────────────
    /** Share of nights with an aurora over the rest of the north (the darkness curve ends it before dawn). */
    private static final double NIGHT_CHANCE = 0.35;
    /** Earliest and latest (day-time ticks into the day) an aurora may begin, and how long it may last. */
    private static final int EARLIEST = 13500, LATEST = 18500, SHORTEST = 2500, LONGEST = 7500;
    /** Ticks an aurora takes to brighten and to fade. */
    private static final float SWELL_TICKS = 900.0F;
    /** The Aurora Fields' auroras show through snowfall and rain at no less than this. */
    private static final float FIELDS_WEATHER_FLOOR = 0.45F;
    private static final long NIGHT_SALT = 0x5A1D3C7E9B2F4861L;

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        prevFade = fade;
        prevNorthFade = northFade;
        if (level == null || !level.dimension().equals(MiddleEarthCommand.MIDDLE_EARTH)) {
            fade = prevFade = northFade = prevNorthFade = 0.0F;
            return;
        }
        if (minecraft.isPaused()) return;
        Holder<Biome> biome = level.getBiome(minecraft.gameRenderer.getMainCamera().getBlockPosition());
        boolean inside = biome.is(AURORA_FIELDS);
        boolean north = inside || ForodwaithBiome.of(biome) != null || biome.is(FORODWAITH);
        fade = Mth.clamp(fade + (inside ? FADE_PER_TICK : -FADE_PER_TICK), 0.0F, 1.0F);
        northFade = Mth.clamp(northFade + (north ? FADE_PER_TICK : -FADE_PER_TICK), 0.0F, 1.0F);
    }

    /**
     * How strong tonight's aurora is over the rest of Forodwaith at this day
     * time, 0 to 1. A pure function of the world's day time: each night (the
     * day number) rolls from a fixed hash whether it has an aurora, when it
     * begins, how long it lasts and how bright it gets, so every player in a
     * world sees the same sky, on a dedicated server too, without any packet.
     * It brightens and fades over {@link #SWELL_TICKS}.
     */
    static float randomAurora(long dayTime, float partialTick) {
        long night = Math.floorDiv(dayTime, 24000L);
        long h = mix(night ^ NIGHT_SALT);
        if (unit(h, 0) >= NIGHT_CHANCE) return 0.0F;
        int start = EARLIEST + (int) (unit(h, 20) * (LATEST - EARLIEST));
        int length = SHORTEST + (int) (unit(h, 40) * (LONGEST - SHORTEST));
        float brightness = 0.55F + 0.45F * (float) unit(mix(h), 0);
        float t = Math.floorMod(dayTime, 24000L) + partialTick;
        float in = Mth.clamp((t - start) / SWELL_TICKS, 0.0F, 1.0F);
        float out = Mth.clamp((start + length - t) / SWELL_TICKS, 0.0F, 1.0F);
        float s = Math.min(in, out);
        return brightness * s * s * (3.0F - 2.0F * s);
    }

    /** A yaw for tonight's curtains, so each night's sky hangs differently; fixed per night like the rest. */
    private static float nightYaw(long dayTime) {
        long h = mix(Math.floorDiv(dayTime, 24000L) ^ (NIGHT_SALT * 31L));
        return (float) ((unit(h, 8) - 0.5) * 70.0) * DEG;
    }

    private static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private static double unit(long hash, int shift) {
        return ((hash >>> shift) & 0xFFFFF) / (double) 0x100000;
    }

    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_SKY) return;
        if (northFade <= 0.0F && prevNorthFade <= 0.0F && fade <= 0.0F && prevFade <= 0.0F) return;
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
        float clear = clearSky(level, partialTick);
        // The Aurora Fields: every night, from dusk, and through weather (dimmed)
        float fields = Mth.lerp(partialTick, prevFade, fade) * darkness(level, partialTick, 0.0F, 0.45F)
                * Math.max(FIELDS_WEATHER_FLOOR, clear);
        // The rest of Forodwaith: only on tonight's random aurora, in full night, under a clear sky
        long dayTime = level.getDayTime();
        float elsewhere = Mth.lerp(partialTick, prevNorthFade, northFade) * darkness(level, partialTick, 0.25F, 0.5F)
                * clear * randomAurora(dayTime, partialTick);
        float strength = Math.max(fields, elsewhere);
        if (strength < 0.004F) return;
        draw(event.getModelViewMatrix(), level.getGameTime(), partialTick, strength, nightYaw(dayTime));
    }

    /**
     * 0 through the day, rising to 1 as night falls and back to 0 towards dawn.
     * {@code lead} and {@code span} are in the sun's height (the cosine of its
     * angle, 1 at noon, -1 at midnight): it starts once the sun is {@code lead}
     * below the horizon and is full {@code span} further down. (0.25, 0.5) is
     * full night only, about tick 15000 to 23000; (0, 0.45) starts at sunset.
     */
    private static float darkness(ClientLevel level, float partialTick, float lead, float span) {
        float c = Mth.cos(level.getTimeOfDay(partialTick) * TAU);
        float d = Mth.clamp((-c - lead) / span, 0.0F, 1.0F);
        return d * d * (3.0F - 2.0F * d);
    }

    /** 1 under a clear sky, 0 in full rain or snowfall, and less again in a thunderstorm. */
    private static float clearSky(ClientLevel level, float partialTick) {
        float clear = 1.0F - level.getRainLevel(partialTick);
        return clear * clear * (1.0F - level.getThunderLevel(partialTick));
    }

    private static void draw(Matrix4f modelView, long gameTime, float partialTick, float strength, float yaw) {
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
            for (Band band : BANDS) emitBand(builder, band, tau, strength, yaw);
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

    private static void emitBand(BufferBuilder builder, Band band, float tau, float strength, float yaw) {
        float peak = PEAK_ALPHA * band.intensity() * strength;
        float seed = band.seed();
        for (int i = 0; i <= SEGMENTS; i++) {
            float u = i / (float) SEGMENTS;
            float azimuth = yaw + band.centre() + band.halfSpan() * (2.0F * u - 1.0F)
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
