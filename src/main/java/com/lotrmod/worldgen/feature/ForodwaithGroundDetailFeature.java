package com.lotrmod.worldgen.feature;

import com.lotrmod.block.DaleBlocks;
import com.lotrmod.block.ModBlocks;
import com.lotrmod.worldgen.forodwaith.ForodwaithBiome;
import com.lotrmod.worldgen.forodwaith.ForodwaithGeography;
import com.lotrmod.worldgen.forodwaith.ForodwaithTerrain;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.FeatureConfiguration;

/**
 * {@code lotrmod:forodwaith_ground_detail}: the walking-scale ground of each Forodwaith
 * biome (December 2026 detail pass). One configured feature per biome ({@code kind}), run
 * once per chunk with no placement modifiers, last in its biome's
 * {@code top_layer_modification} step (after {@code freeze_top_layer} and any thaw), except
 * {@code crystal_ground}, which runs in {@code local_modifications} before the crystals grow.
 *
 * <p>Every kind works only on the columns of the current chunk whose surface lies in its own
 * biome, and every object it builds (boulders, logs, scrub clumps, mounds) fits wholly inside
 * the current chunk, so nothing is ever cut at a chunk border and nothing depends on the order
 * chunks decorate in. Patterns that run across borders (drift ridges, blue streaks, paving,
 * rubble fields, barrens plates, sea ice) are seeded value noise over world x/z; object
 * placement uses the feature's own chunk-seeded random. Neighbouring columns are only read.
 * Objects stand only on natural ground, only into free room (air, a snow layer or a plant),
 * never into fluids or block entities, and the few that are snowy get the snow layer the
 * freeze would have given them. Work per chunk is bounded: one pass over 256 columns with
 * a few neighbour reads each, plus a handful of small objects.
 *
 * <pre>{"type": "lotrmod:forodwaith_ground_detail", "config": {"kind": "frozen_tundra"}}</pre>
 */
public final class ForodwaithGroundDetailFeature extends Feature<ForodwaithGroundDetailFeature.Config> {
    private static final int NONE = Integer.MIN_VALUE;

    public enum Kind implements StringRepresentable {
        FROZEN_TUNDRA("frozen_tundra", ForodwaithBiome.FROZEN_TUNDRA),
        WHITEOUT_PLAINS("whiteout_plains", ForodwaithBiome.WHITEOUT_PLAINS),
        NORTHERN_TAIGA("northern_taiga", ForodwaithBiome.NORTHERN_TAIGA),
        FROSTBITTEN_HIGHLANDS("frostbitten_highlands", ForodwaithBiome.FROSTBITTEN_HIGHLANDS),
        PERMAFROST_BARRENS("permafrost_barrens", ForodwaithBiome.PERMAFROST_BARRENS),
        GLACIAL_EXPANSE("glacial_expanse", ForodwaithBiome.GLACIAL_EXPANSE),
        ICEFANG_MOUNTAINS("icefang_mountains", ForodwaithBiome.ICEFANG_MOUNTAINS),
        SHATTERED_GLACIER("shattered_glacier", ForodwaithBiome.SHATTERED_GLACIER),
        FROZEN_FJORDS("frozen_fjords", ForodwaithBiome.FROZEN_FJORDS),
        CRYSTAL_GROUND("crystal_ground", ForodwaithBiome.CRYSTAL_ICE_FIELDS),
        WITHERED_NORTH("withered_north", ForodwaithBiome.WITHERED_NORTH),
        FORGOTTEN_ICEFIELDS("forgotten_icefields", ForodwaithBiome.FORGOTTEN_ICEFIELDS),
        PALE_WASTES("pale_wastes", ForodwaithBiome.PALE_WASTES),
        FROSTFIRE_BASIN("frostfire_basin", ForodwaithBiome.FROSTFIRE_BASIN),
        AURORA_FIELDS("aurora_fields", ForodwaithBiome.AURORA_FIELDS);

        public static final Codec<Kind> CODEC = StringRepresentable.fromEnum(Kind::values);
        private final String name;
        private final ForodwaithBiome biome;

        Kind(String name, ForodwaithBiome biome) {
            this.name = name;
            this.biome = biome;
        }

        @Override
        public String getSerializedName() {
            return name;
        }
    }

    public record Config(Kind kind) implements FeatureConfiguration {
        public static final Codec<Config> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Kind.CODEC.fieldOf("kind").forGetter(Config::kind)
        ).apply(instance, Config::new));
    }

    public ForodwaithGroundDetailFeature(Codec<Config> codec) {
        super(codec);
    }

    @Override
    public boolean place(FeaturePlaceContext<Config> context) {
        Kind kind = context.config().kind();
        Ctx c = new Ctx(context.level(), new ChunkPos(context.origin()), context.random(), kind);
        if (!c.survey()) return false;
        switch (kind) {
            case FROZEN_TUNDRA -> tundra(c);
            case WHITEOUT_PLAINS -> whiteout(c);
            case NORTHERN_TAIGA -> taiga(c);
            case FROSTBITTEN_HIGHLANDS -> highlands(c);
            case PERMAFROST_BARRENS -> barrens(c);
            case GLACIAL_EXPANSE -> glacial(c);
            case ICEFANG_MOUNTAINS -> icefang(c);
            case SHATTERED_GLACIER -> shattered(c);
            case FROZEN_FJORDS -> fjords(c);
            case CRYSTAL_GROUND -> crystalGround(c);
            case WITHERED_NORTH -> withered(c);
            case FORGOTTEN_ICEFIELDS -> forgotten(c);
            case PALE_WASTES -> pale(c);
            case FROSTFIRE_BASIN -> frostfire(c);
            case AURORA_FIELDS -> aurora(c);
        }
        return c.changed;
    }

    // ── palettes ───────────────────────────────────────────────────────────

    private static BlockState b(Block block) {
        return block.defaultBlockState();
    }

    private static final BlockState[] GRAY_ROCK = {b(Blocks.STONE), b(Blocks.STONE), b(Blocks.ANDESITE), b(Blocks.COBBLESTONE)};
    private static final BlockState[] ROCK_PATCH = {b(Blocks.STONE), b(Blocks.ANDESITE), b(Blocks.GRAVEL), b(Blocks.COARSE_DIRT)};
    private static final BlockState[] SCREE = {b(Blocks.GRAVEL), b(Blocks.GRAVEL), b(Blocks.COBBLESTONE), b(Blocks.ANDESITE), b(Blocks.STONE)};
    private static final BlockState[] ICE_BLOCKS = {b(Blocks.PACKED_ICE), b(Blocks.PACKED_ICE), b(Blocks.PACKED_ICE), b(Blocks.BLUE_ICE)};
    private static final BlockState[] MOSSY_ROCK = {b(Blocks.MOSSY_COBBLESTONE), b(Blocks.MOSSY_COBBLESTONE), b(Blocks.COBBLESTONE), b(Blocks.STONE), b(Blocks.ANDESITE)};
    private static final BlockState[] DARK_ROCK = {b(Blocks.STONE), b(Blocks.ANDESITE), b(Blocks.COBBLESTONE), b(Blocks.COBBLED_DEEPSLATE), b(Blocks.TUFF)};
    private static final BlockState[] PALE_ROCK = {b(Blocks.STONE), b(Blocks.ANDESITE), b(Blocks.CALCITE), b(Blocks.COBBLESTONE)};

    private static final class Plants {
        final BlockState[] states;
        final int[] weights;
        final int total;

        Plants(Object... pairs) {
            states = new BlockState[pairs.length / 2];
            weights = new int[pairs.length / 2];
            int t = 0;
            for (int i = 0; i < states.length; i++) {
                states[i] = (BlockState) pairs[2 * i];
                weights[i] = (Integer) pairs[2 * i + 1];
                t += weights[i];
            }
            total = t;
        }

        BlockState pick(double u) {
            int k = (int) (u * total);
            for (int i = 0; i < states.length; i++) {
                k -= weights[i];
                if (k < 0) return states[i];
            }
            return states[states.length - 1];
        }
    }

    private static Plants tundraPlants() {
        return new Plants(b(ModBlocks.DRY_GRASS.get()), 40, b(ModBlocks.TALL_DRY_GRASS.get()), 18,
                b(Blocks.DEAD_BUSH), 22, b(Blocks.SHORT_GRASS), 10, b(Blocks.FERN), 10);
    }

    // ── Frozen Tundra ──────────────────────────────────────────────────────

    /** Drifts soften the steps, tan scrub clumps stand in bared hollows, rock shows through with a few boulders. */
    private static void tundra(Ctx c) {
        c.drifts(4, 0.70, 3);
        Plants plants = tundraPlants();
        int clumps = 2 + c.random.nextInt(4);
        for (int k = 0; k < clumps; k++) {
            int x = c.minX + 2 + c.random.nextInt(12), z = c.minZ + 2 + c.random.nextInt(12);
            // Clumps gather in slow "scrub grounds"; long open stretches stay clean snow
            if (ForodwaithDetail.value(c.seed + 11, x, z, 40) < 0.35) continue;
            c.scrubClump(x, z, 1.5 + c.random.nextDouble() * 1.8, 0.55, plants);
        }
        if (c.random.nextInt(3) != 0) {
            int x = c.minX + 3 + c.random.nextInt(10), z = c.minZ + 3 + c.random.nextInt(10);
            c.patch(x, z, 1.4 + c.random.nextDouble() * 1.8, ROCK_PATCH);
            int stones = 1 + c.random.nextInt(2);
            for (int i = 0; i < stones; i++) {
                c.rock(x + c.random.nextInt(5) - 2, z + c.random.nextInt(5) - 2,
                        0.6 + c.random.nextDouble() * 0.8, 1 + c.random.nextInt(2), GRAY_ROCK, 1);
            }
        }
        if (c.random.nextInt(2) == 0) {
            c.rock(c.minX + 2 + c.random.nextInt(12), c.minZ + 2 + c.random.nextInt(12),
                    0.6 + c.random.nextDouble() * 0.6, 1, GRAY_ROCK, 1);
        }
    }

    // ── Whiteout Plains ────────────────────────────────────────────────────

    /** Whiter and emptier than the tundra: strong drifts and long wind ridges, very rare scrub and buried rock. */
    private static void whiteout(Ctx c) {
        c.drifts(5, 0.60, 4);
        if (c.random.nextInt(4) == 0) {
            Plants plants = new Plants(b(Blocks.DEAD_BUSH), 60, b(ModBlocks.DRY_GRASS.get()), 40);
            c.scrubClump(c.minX + 2 + c.random.nextInt(12), c.minZ + 2 + c.random.nextInt(12),
                    1.0 + c.random.nextDouble() * 0.6, 0.35, plants);
        }
        if (c.random.nextInt(5) == 0) {
            BlockState[] palette = {b(Blocks.CALCITE), b(Blocks.STONE), b(Blocks.SNOW_BLOCK)};
            c.rock(c.minX + 2 + c.random.nextInt(12), c.minZ + 2 + c.random.nextInt(12),
                    0.7 + c.random.nextDouble() * 0.7, 1, palette, 3);
        }
    }

    // ── Northern Taiga ─────────────────────────────────────────────────────

    /** A dark needle floor with ferns and moss under the crowns, fallen logs, stumps and mossy boulders. */
    private static void taiga(Ctx c) {
        for (int i = 0; i < 256; i++) {
            int g = c.ground[i];
            if (g == NONE) continue;
            int x = c.minX + (i >> 4), z = c.minZ + (i & 15);
            if (!c.canopy(x, g, z)) continue;
            BlockState s = c.state(x, g, z);
            if (!(s.is(Blocks.SNOW_BLOCK) || s.is(Blocks.PODZOL) || s.is(Blocks.DIRT) || s.is(Blocks.COARSE_DIRT))) continue;
            c.setGround(x, g, z, s.is(Blocks.COARSE_DIRT) ? s : b(Blocks.PODZOL));
            double h = ForodwaithDetail.unit(ForodwaithDetail.hash(c.seed + 1, x, z));
            if (h < 0.15) c.plant(x, g, z, b(Blocks.FERN));
            else if (h < 0.19) c.plant(x, g, z, b(Blocks.LARGE_FERN));
            else if (h < 0.25) c.cover(x, g, z, b(Blocks.MOSS_CARPET));
        }
        int logs = c.random.nextInt(3);
        for (int k = 0; k < logs; k++) c.fallenLog(b(Blocks.SPRUCE_LOG), 4 + c.random.nextInt(4), true);
        int stumps = c.random.nextInt(3);
        for (int k = 0; k < stumps; k++) c.stump(b(Blocks.SPRUCE_LOG), 1 + c.random.nextInt(2), true);
        if (c.random.nextInt(3) == 0) {
            c.rock(c.minX + 3 + c.random.nextInt(10), c.minZ + 3 + c.random.nextInt(10),
                    1.0 + c.random.nextDouble() * 0.9, 2, MOSSY_ROCK, 1);
        }
    }

    // ── Frostbitten Highlands ──────────────────────────────────────────────

    /** Broken snow over rock, scree fans under the ledges, tors of gray rock and a little scrub. */
    private static void highlands(Ctx c) {
        c.drifts(3, 0.74, 2);
        for (int i = 0; i < 256; i++) {
            int g = c.ground[i];
            if (g == NONE) continue;
            int x = c.minX + (i >> 4), z = c.minZ + (i & 15);
            BlockState s = c.state(x, g, z);
            if (!ForodwaithDetail.natural(s) || s.is(Blocks.PACKED_ICE) || s.is(Blocks.BLUE_ICE)) continue;
            double h = ForodwaithDetail.unit(ForodwaithDetail.hash(c.seed + 2, x, z));
            if (c.highestNeighbour(x, z) >= g + 3 && h < 0.7) {
                c.setGround(x, g, z, c.pick(SCREE, x, g, z));
            } else if (ForodwaithDetail.fbm(c.seed + 3, x, z, 11) > 0.62) {
                c.setGround(x, g, z, c.pick(ROCK_PATCH, x, g, z));
            }
        }
        if (c.random.nextInt(2) == 0) {
            c.rock(c.minX + 4 + c.random.nextInt(8), c.minZ + 4 + c.random.nextInt(8),
                    1.6 + c.random.nextDouble() * 1.1, 3 + c.random.nextInt(2), GRAY_ROCK, 1);
        }
        int clumps = c.random.nextInt(3);
        Plants plants = new Plants(b(Blocks.DEAD_BUSH), 45, b(ModBlocks.DRY_GRASS.get()), 55);
        for (int k = 0; k < clumps; k++) {
            c.scrubClump(c.minX + 2 + c.random.nextInt(12), c.minZ + 2 + c.random.nextInt(12),
                    1.0 + c.random.nextDouble(), 0.45, plants);
        }
    }

    // ── Permafrost Barrens ─────────────────────────────────────────────────

    /**
     * Readable composition instead of speckle: each ice-wedge polygon is either one whole
     * white snow sheet or one dark plate of a single tone, the troughs and a one-block
     * margin stay dark between them so the sheets read as fractured plates, and gray stones
     * lie in groups on the dark plates.
     */
    private static void barrens(Ctx c) {
        BlockState[] tones = {b(Blocks.DEEPSLATE), b(Blocks.DEEPSLATE), b(Blocks.COBBLED_DEEPSLATE), b(Blocks.TUFF)};
        for (int i = 0; i < 256; i++) {
            int g = c.ground[i];
            if (g == NONE) continue;
            int x = c.minX + (i >> 4), z = c.minZ + (i & 15);
            BlockState s = c.state(x, g, z);
            if (!(s.is(Blocks.SNOW_BLOCK) || s.is(Blocks.DEEPSLATE) || s.is(Blocks.COBBLED_DEEPSLATE)
                    || s.is(Blocks.GRAVEL) || s.is(Blocks.TUFF) || s.is(Blocks.STONE) || s.is(Blocks.ANDESITE))) continue;
            double edge = ForodwaithTerrain.polygonEdge(x, z);
            if (edge < 0.6) continue; // the troughs are the permafrost detail's
            if (barrensSheet(c, x, z, edge)) {
                // Leave heaved stones standing proud of the sheet
                if (g > c.highestNeighbour(x, z)) continue;
                if (!s.is(Blocks.SNOW_BLOCK)) c.set(x, g, z, b(Blocks.SNOW_BLOCK));
                c.snowOn(x, g, z, 1);
            } else {
                long cell = ForodwaithTerrain.polygonCell(x, z);
                BlockState tone = tones[(int) ((ForodwaithDetail.mix(cell ^ c.seed) >>> 33) % tones.length)];
                double h = ForodwaithDetail.unit(ForodwaithDetail.hash(c.seed + 4, x, z));
                BlockState top = h < 0.06 ? b(Blocks.GRAVEL) : h < 0.09 ? b(Blocks.ANDESITE) : tone;
                c.setGround(x, g, z, top);
            }
        }
        int groups = 1 + c.random.nextInt(3);
        for (int k = 0; k < groups; k++) {
            int x = c.minX + 3 + c.random.nextInt(10), z = c.minZ + 3 + c.random.nextInt(10);
            if (c.g(x, z) == NONE) continue;
            double edge = ForodwaithTerrain.polygonEdge(x, z);
            if (edge < 1.6 || barrensSheet(c, x, z, edge)) continue;
            int stones = 3 + c.random.nextInt(4);
            for (int i = 0; i < stones; i++) {
                c.rock(x + c.random.nextInt(5) - 2, z + c.random.nextInt(5) - 2,
                        0.6 + c.random.nextDouble() * 0.7, 1 + c.random.nextInt(2), DARK_ROCK,
                        c.random.nextBoolean() ? 1 : 0);
            }
        }
    }

    private static boolean barrensSheet(Ctx c, int x, int z, double edge) {
        if (edge < 1.6) return false;
        long cell = ForodwaithTerrain.polygonCell(x, z);
        double slow = ForodwaithDetail.value(c.seed + 5, x, z, 90);
        return ForodwaithDetail.unit(ForodwaithDetail.mix(cell * 31 + c.seed)) < 0.36 + 0.4 * slow;
    }

    // ── Glacial Expanse ────────────────────────────────────────────────────

    /** Long blue streaks and wind-scoured bare ice on the sheet, drifts, fallen ice blocks and small shards. */
    private static void glacial(Ctx c) {
        for (int i = 0; i < 256; i++) {
            int g = c.ground[i];
            if (g == NONE) continue;
            int x = c.minX + (i >> 4), z = c.minZ + (i & 15);
            BlockState s = c.state(x, g, z);
            if (!(s.is(Blocks.PACKED_ICE) || s.is(Blocks.SNOW_BLOCK) || s.is(Blocks.BLUE_ICE))) continue;
            if (!c.flat(x, g, z)) continue;
            double wx = x + 9.0 * (ForodwaithDetail.value(c.seed + 21, x, z, 31) - 0.5);
            double wz = z + 9.0 * (ForodwaithDetail.value(c.seed + 22, x, z, 31) - 0.5);
            double u = wx * 0.8 + wz * 0.6, v = -wx * 0.6 + wz * 0.8;
            double streak = ForodwaithDetail.value(c.seed + 23, u, v * 5.0, 48.0);
            if (Math.abs(streak - 0.5) < 0.045) {
                c.setGround(x, g, z, b(Blocks.BLUE_ICE));
            } else if (ForodwaithDetail.fbm(c.seed + 24, x, z, 18) > 0.71) {
                c.setGround(x, g, z, b(Blocks.PACKED_ICE));
            }
        }
        c.drifts(5, 0.68, 4);
        int blocks = 2 + c.random.nextInt(3);
        for (int k = 0; k < blocks; k++) {
            c.rock(c.minX + 2 + c.random.nextInt(12), c.minZ + 2 + c.random.nextInt(12),
                    0.6 + c.random.nextDouble() * 0.9, 1 + c.random.nextInt(2), ICE_BLOCKS, 0);
        }
        int shards = 2 + c.random.nextInt(3);
        for (int k = 0; k < shards; k++) {
            c.shard(c.minX + 2 + c.random.nextInt(12), c.minZ + 2 + c.random.nextInt(12), 2 + c.random.nextInt(3));
        }
    }

    // ── Icefang Mountains ──────────────────────────────────────────────────

    private static void icefang(Ctx c) {
        c.drifts(4, 0.75, 2);
        c.scree(0.55);
        int rocks = c.random.nextInt(3);
        for (int k = 0; k < rocks; k++) {
            c.rock(c.minX + 2 + c.random.nextInt(12), c.minZ + 2 + c.random.nextInt(12),
                    0.6 + c.random.nextDouble() * 0.9, 1 + c.random.nextInt(2), GRAY_ROCK, 1);
        }
        if (c.random.nextInt(2) == 0) {
            c.shard(c.minX + 2 + c.random.nextInt(12), c.minZ + 2 + c.random.nextInt(12), 2 + c.random.nextInt(2));
        }
    }

    // ── Shattered Glacier ──────────────────────────────────────────────────

    private static void shattered(Ctx c) {
        c.drifts(5, 0.72, 3);
        int blocks = 1 + c.random.nextInt(3);
        for (int k = 0; k < blocks; k++) {
            c.rock(c.minX + 2 + c.random.nextInt(12), c.minZ + 2 + c.random.nextInt(12),
                    0.6 + c.random.nextDouble() * 1.0, 1 + c.random.nextInt(2), ICE_BLOCKS, 0);
        }
    }

    // ── Frozen Fjords ──────────────────────────────────────────────────────

    /**
     * Sea ice: the freeze's unbroken sheet becomes shore-fast ice along every shore with a
     * ragged seaward edge and pressure blocks at the strand, broken floes beyond it and open
     * leads between; boulders fallen from the walls lie on the strand, with scree under the cliffs.
     */
    private static void fjords(Ctx c) {
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                int x = c.minX + dx, z = c.minZ + dz;
                int ws = c.level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
                if (ws <= c.level.getMinBuildHeight() + 1) continue;
                BlockState s = c.state(x, ws, z);
                boolean ice = s.is(Blocks.ICE);
                if (!ice && !(s.is(Blocks.WATER) && s.getFluidState().isSource())) continue;
                if (!c.state(x, ws - 1, z).getFluidState().is(FluidTags.WATER)) continue;
                if (ForodwaithDetail.biome(c.level, c.pos, x, ws, z) != ForodwaithBiome.FROZEN_FJORDS) continue;

                int shore = c.shoreDistance(x, ws, z);
                boolean keep;
                if (shore <= 1) keep = true;
                else if (shore <= 3) keep = ForodwaithDetail.fbm(c.seed + 31, x, z, 9) > 0.30;
                else keep = ForodwaithDetail.fbm(c.seed + 32, x, z, 6) > 0.54;
                double h = ForodwaithDetail.unit(ForodwaithDetail.hash(c.seed + 33, x, z));
                if (keep && shore <= 1 && h < 0.18) {
                    c.set(x, ws, z, b(Blocks.PACKED_ICE));
                } else if (keep && !ice) {
                    c.set(x, ws, z, b(Blocks.ICE));
                } else if (!keep && ice) {
                    c.set(x, ws, z, b(Blocks.WATER));
                }
            }
        }
        c.drifts(4, 0.75, 2);
        c.scree(0.5);
        int boulders = 1 + c.random.nextInt(3);
        for (int k = 0; k < boulders; k++) {
            int x = c.minX + 2 + c.random.nextInt(12), z = c.minZ + 2 + c.random.nextInt(12);
            int g = c.g(x, z);
            if (g == NONE || g > c.level.getSeaLevel() + 4 || c.shoreDistance(x, g, z) > 3) continue;
            c.rock(x, z, 0.8 + c.random.nextDouble() * 0.9, 1 + c.random.nextInt(2), GRAY_ROCK, 1);
        }
    }

    // ── Crystal Ice Fields (ground, before the crystals) ───────────────────

    /**
     * Replaces the surface rule's fine speckle with readable ground: open white snow, with
     * glassy pools of clear ice over blue ice rimmed in packed ice, and a little bare calcite.
     */
    private static void crystalGround(Ctx c) {
        for (int i = 0; i < 256; i++) {
            int g = c.ground[i];
            if (g == NONE) continue;
            int x = c.minX + (i >> 4), z = c.minZ + (i & 15);
            BlockState s = c.state(x, g, z);
            if (!(s.is(Blocks.BLUE_ICE) || s.is(Blocks.PACKED_ICE) || s.is(Blocks.CALCITE) || s.is(Blocks.SNOW_BLOCK))) continue;
            if (!c.flat(x, g, z)) continue;
            double p = ForodwaithDetail.fbm(c.seed + 41, x, z, 16);
            if (p > 0.74) {
                c.set(x, g, z, b(Blocks.ICE));
                if (ForodwaithDetail.natural(c.state(x, g - 1, z))) c.set(x, g - 1, z, b(Blocks.BLUE_ICE));
            } else if (p > 0.66) {
                c.set(x, g, z, b(Blocks.PACKED_ICE));
            } else if (p < 0.12) {
                c.set(x, g, z, b(Blocks.CALCITE));
            } else if (!s.is(Blocks.SNOW_BLOCK)) {
                c.set(x, g, z, b(Blocks.SNOW_BLOCK));
            }
        }
    }

    // ── The Withered North ─────────────────────────────────────────────────

    /** Deadwood on the dark ground: fallen trunks, burnt stumps, dead brush and a few dark stones. */
    private static void withered(Ctx c) {
        BlockState charred = DaleBlocks.CHARRED_LOG.get().defaultBlockState();
        int logs = c.random.nextInt(3);
        for (int k = 0; k < logs; k++) c.fallenLog(charred, 3 + c.random.nextInt(4), false);
        int stumps = 1 + c.random.nextInt(2);
        for (int k = 0; k < stumps; k++) c.stump(charred, 1 + c.random.nextInt(3), false);
        Plants brush = new Plants(b(Blocks.DEAD_BUSH), 70, b(ModBlocks.DRY_GRASS.get()), 30);
        int clumps = 1 + c.random.nextInt(3);
        for (int k = 0; k < clumps; k++) {
            c.scrubClump(c.minX + 2 + c.random.nextInt(12), c.minZ + 2 + c.random.nextInt(12),
                    1.0 + c.random.nextDouble(), 0.4, brush);
        }
        if (c.random.nextInt(3) == 0) {
            BlockState[] palette = {b(Blocks.TUFF), b(Blocks.COBBLED_DEEPSLATE), b(Blocks.TUFF), b(Blocks.ANDESITE)};
            c.rock(c.minX + 2 + c.random.nextInt(12), c.minZ + 2 + c.random.nextInt(12),
                    0.6 + c.random.nextDouble() * 0.8, 1 + c.random.nextInt(2), palette, 0);
        }
    }

    // ── Forgotten Icefields ────────────────────────────────────────────────

    /** The old realm's ground: lines of broken paving half under the snow, rubble heaps and column stubs. */
    private static void forgotten(Ctx c) {
        BlockState[] paving = {b(Blocks.STONE_BRICKS), b(Blocks.STONE_BRICKS), b(Blocks.CRACKED_STONE_BRICKS),
                b(Blocks.CRACKED_STONE_BRICKS), b(Blocks.COBBLESTONE), b(Blocks.ANDESITE)};
        for (int i = 0; i < 256; i++) {
            int g = c.ground[i];
            if (g == NONE) continue;
            int x = c.minX + (i >> 4), z = c.minZ + (i & 15);
            BlockState s = c.state(x, g, z);
            if (!(s.is(Blocks.SNOW_BLOCK) || s.is(Blocks.STONE) || s.is(Blocks.CRACKED_STONE_BRICKS))) continue;
            if (!c.flat(x, g, z)) continue;
            double wx = x + 6.0 * (ForodwaithDetail.value(c.seed + 51, x, z, 27) - 0.5);
            double wz = z + 6.0 * (ForodwaithDetail.value(c.seed + 52, x, z, 27) - 0.5);
            double road = ForodwaithDetail.value(c.seed + 53, wx, wz, 70);
            if (Math.abs(road - 0.5) > 0.022) continue;
            double h = ForodwaithDetail.unit(ForodwaithDetail.hash(c.seed + 54, x, z));
            if (h < 0.12) continue; // missing stones
            c.set(x, g, z, c.pick(paving, x, g, z));
            if (h > 0.55) c.bare(x, g, z);
        }
        BlockState[] rubble = {b(Blocks.STONE_BRICKS), b(Blocks.CRACKED_STONE_BRICKS), b(Blocks.COBBLESTONE), b(Blocks.STONE)};
        int heaps = c.random.nextInt(3);
        for (int k = 0; k < heaps; k++) {
            int x = c.minX + 3 + c.random.nextInt(10), z = c.minZ + 3 + c.random.nextInt(10);
            c.rock(x, z, 0.9 + c.random.nextDouble() * 0.8, 1 + c.random.nextInt(2), rubble, 1);
            int slabs = 1 + c.random.nextInt(3);
            for (int i = 0; i < slabs; i++) {
                c.loose(x + c.random.nextInt(7) - 3, z + c.random.nextInt(7) - 3,
                        c.random.nextBoolean() ? b(Blocks.STONE_BRICK_SLAB) : b(Blocks.COBBLESTONE_SLAB));
            }
        }
        if (c.random.nextInt(3) == 0) {
            int x = c.minX + 2 + c.random.nextInt(12), z = c.minZ + 2 + c.random.nextInt(12);
            int g = c.g(x, z);
            if (g != NONE && ForodwaithDetail.natural(c.state(x, g, z)) && c.flat(x, g, z)) {
                // A column stub: a dressed base course and one or two drums of wall-post
                c.set(x, g, z, b(Blocks.STONE_BRICKS));
                int drums = 1 + c.random.nextInt(2);
                for (int y = g + 1; y <= g + drums; y++) {
                    if (!ForodwaithDetail.free(c.state(x, y, z))) break;
                    c.set(x, y, z, b(Blocks.STONE_BRICK_WALL));
                }
            }
        }
    }

    // ── The Pale Wastes ────────────────────────────────────────────────────

    /** Rubble fields, ash mounds and clumps of pale dead grass on bared soil. */
    private static void pale(Ctx c) {
        BlockState[] pieces = {b(Blocks.COBBLED_DEEPSLATE), b(Blocks.TUFF_BRICKS), b(Blocks.TUFF), b(Blocks.COBBLESTONE)};
        BlockState[] slabs = {b(Blocks.TUFF_BRICK_SLAB), b(Blocks.COBBLED_DEEPSLATE_SLAB)};
        BlockState[] flush = {b(Blocks.GRAVEL), b(Blocks.COBBLED_DEEPSLATE), b(Blocks.GRAVEL)};
        for (int i = 0; i < 256; i++) {
            int g = c.ground[i];
            if (g == NONE) continue;
            int x = c.minX + (i >> 4), z = c.minZ + (i & 15);
            if (ForodwaithDetail.fbm(c.seed + 61, x, z, 22) < 0.6) continue;
            BlockState s = c.state(x, g, z);
            if (!ForodwaithDetail.natural(s)) continue;
            double h = ForodwaithDetail.unit(ForodwaithDetail.hash(c.seed + 62, x, z));
            if (h < 0.10) c.loose(x, z, c.pick(pieces, x, g, z));
            else if (h < 0.16) c.loose(x, z, slabs[(int) (h * 1000) % slabs.length]);
            else if (h < 0.36) c.setGround(x, g, z, c.pick(flush, x, g, z));
        }
        BlockState[] ash = {DaleBlocks.ASH.get().defaultBlockState()};
        int mounds = 1 + c.random.nextInt(2);
        for (int k = 0; k < mounds; k++) {
            c.rock(c.minX + 4 + c.random.nextInt(8), c.minZ + 4 + c.random.nextInt(8),
                    1.5 + c.random.nextDouble() * 1.4, 1 + c.random.nextInt(2), ash, 0);
        }
        Plants grass = new Plants(b(ModBlocks.SHORT_GRASS.get()), 45, b(Blocks.SHORT_GRASS), 15,
                b(Blocks.DEAD_BUSH), 30, b(ModBlocks.DRY_GRASS.get()), 10);
        int clumps = 2 + c.random.nextInt(3);
        for (int k = 0; k < clumps; k++) {
            c.scrubClump(c.minX + 2 + c.random.nextInt(12), c.minZ + 2 + c.random.nextInt(12),
                    1.1 + c.random.nextDouble(), 0.5, grass);
        }
    }

    // ── Frostfire Basin ────────────────────────────────────────────────────

    /**
     * The basin's shore and slopes as layered mineral terraces, whether or not a pool fits:
     * fresh white sinter (calcite, white terracotta) within two blocks of any water; the level
     * colour rings of {@link ForodwaithTerracePoolFeature#sinter} (calcite, white, yellow,
     * orange terracotta by height) out to four blocks, and on every step riser near the water
     * or in the inner bowl (and on noise-chosen risers further out), down the riser's exposed
     * face too; then moss and grass where the springs keep the ground warm, and a rim of snow
     * beyond.
     */
    private static void frostfire(Ctx c) {
        Plants warm = new Plants(b(Blocks.SHORT_GRASS), 50, b(Blocks.FERN), 25, b(Blocks.MOSS_CARPET), 25);
        long band = c.level.getSeed();
        ForodwaithGeography.Basin basin = nearestBasin(c);
        for (int i = 0; i < 256; i++) {
            int g = c.ground[i];
            if (g == NONE) continue;
            int x = c.minX + (i >> 4), z = c.minZ + (i & 15);
            BlockState s = c.state(x, g, z);
            if (!ForodwaithDetail.natural(s)) continue;
            int d = c.waterDistance(x, g, z, 8);
            double h = ForodwaithDetail.unit(ForodwaithDetail.hash(c.seed + 71, x, z));
            int low = c.lowestNeighbour(x, z);
            boolean riser = low < g;
            if (d <= 2) {
                c.setGround(x, g, z, h < 0.62 ? b(Blocks.CALCITE) : b(Blocks.WHITE_TERRACOTTA));
                if (riser) sinterFace(c, band, x, g, z, low);
            } else if (d <= 4 || (riser && (d <= 8 || innerBowl(c, basin, x, z)))) {
                c.setGround(x, g, z, ForodwaithTerracePoolFeature.sinter(band, x, g, z));
                if (riser) sinterFace(c, band, x, g, z, low);
            } else if (d <= 6 && !s.is(Blocks.CALCITE) && h < 0.6) {
                c.setGround(x, g, z, b(Blocks.MOSS_BLOCK));
                if (h < 0.35) {
                    BlockState p = warm.pick(h / 0.35);
                    if (p.is(Blocks.MOSS_CARPET)) c.cover(x, g, z, p);
                    else c.plant(x, g, z, p);
                }
            } else if (d >= 7 && d <= 8 && h < 0.75) {
                c.snowOn(x, g, z, 1 + (h < 0.3 ? 1 : 0));
            }
        }
    }

    /** Re-lays a riser's exposed natural face below its top in the basin's colour rings, at most six blocks down. */
    private static void sinterFace(Ctx c, long band, int x, int g, int z, int low) {
        for (int y = g - 1; y > low && y >= g - 6; y--) {
            if (!ForodwaithDetail.natural(c.state(x, y, z))) continue;
            c.set(x, y, z, ForodwaithTerracePoolFeature.sinter(band, x, y, z));
        }
    }

    /** Within the inner bowl of the basin (its lake and first benches), or on a noise-chosen patch further out. */
    private static boolean innerBowl(Ctx c, ForodwaithGeography.Basin basin, int x, int z) {
        if (basin != null) {
            double dx = x - basin.x(), dz = z - basin.z();
            if (dx * dx + dz * dz < 0.78 * 0.78 * basin.radius() * basin.radius()) return true;
        }
        return ForodwaithDetail.value(c.seed + 72, x, z, 22.0) > 0.45;
    }

    /** The frostfire basin nearest this chunk's middle, or null if there are none. */
    private static ForodwaithGeography.Basin nearestBasin(Ctx c) {
        double cx = c.minX + 8, cz = c.minZ + 8;
        ForodwaithGeography.Basin best = null;
        double bestD = Double.MAX_VALUE;
        for (ForodwaithGeography.Basin site : ForodwaithGeography.basins()) {
            double dx = site.x() - cx, dz = site.z() - cz;
            double d = dx * dx + dz * dz;
            if (d < bestD) {
                bestD = d;
                best = site;
            }
        }
        return best;
    }

    // ── Aurora Fields ──────────────────────────────────────────────────────

    /** Night-readable ground under the conifers: snow mounds, pale rocks with snow caps and scrub. */
    private static void aurora(Ctx c) {
        c.drifts(4, 0.70, 3);
        int mounds = 1 + c.random.nextInt(3);
        for (int k = 0; k < mounds; k++) {
            c.snowMound(c.minX + 4 + c.random.nextInt(8), c.minZ + 4 + c.random.nextInt(8), 2.0 + c.random.nextDouble() * 1.5);
        }
        Plants plants = new Plants(b(ModBlocks.DRY_GRASS.get()), 30, b(Blocks.DEAD_BUSH), 25, b(Blocks.FERN), 25,
                b(Blocks.SHORT_GRASS), 20);
        int clumps = 1 + c.random.nextInt(3);
        for (int k = 0; k < clumps; k++) {
            c.scrubClump(c.minX + 2 + c.random.nextInt(12), c.minZ + 2 + c.random.nextInt(12),
                    1.2 + c.random.nextDouble() * 1.2, 0.5, plants);
        }
        int rocks = c.random.nextInt(3);
        for (int k = 0; k < rocks; k++) {
            c.rock(c.minX + 2 + c.random.nextInt(12), c.minZ + 2 + c.random.nextInt(12),
                    0.8 + c.random.nextDouble() * 1.0, 1 + c.random.nextInt(2), PALE_ROCK, 1);
        }
    }

    // ── the chunk being decorated ──────────────────────────────────────────

    private static final class Ctx {
        final WorldGenLevel level;
        final RandomSource random;
        final ForodwaithBiome which;
        final long seed;
        final int minX, minZ;
        final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        /** Ground y of each column (x-major), or NONE if it isn't dry ground of this biome. */
        final int[] ground = new int[256];
        boolean changed;

        Ctx(WorldGenLevel level, ChunkPos chunk, RandomSource random, Kind kind) {
            this.level = level;
            this.random = random;
            this.which = kind.biome;
            this.seed = level.getSeed() ^ (0x6A09E667F3BCC909L * (kind.ordinal() + 1));
            this.minX = chunk.getMinBlockX();
            this.minZ = chunk.getMinBlockZ();
        }

        /** Finds each column's ground under any trees; false if no column is this biome's. */
        boolean survey() {
            boolean any = false;
            for (int dx = 0; dx < 16; dx++) {
                for (int dz = 0; dz < 16; dz++) {
                    int x = minX + dx, z = minZ + dz;
                    int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
                    for (int k = 0; k < 40 && y > level.getMinBuildHeight() + 2; k++) {
                        BlockState s = state(x, y, z);
                        if (!s.is(BlockTags.LOGS) && !s.is(BlockTags.LEAVES)) break;
                        y--;
                    }
                    int g = NONE;
                    if (y > level.getMinBuildHeight() + 2 && y + 3 < level.getMaxBuildHeight()
                            && state(x, y, z).getFluidState().isEmpty()
                            && state(x, y + 1, z).getFluidState().isEmpty()
                            && ForodwaithDetail.biome(level, pos, x, y + 1, z) == which) {
                        g = y;
                        any = true;
                    }
                    ground[dx * 16 + dz] = g;
                }
            }
            // Fjords also work their water, which has no dry ground
            return any || which == ForodwaithBiome.FROZEN_FJORDS;
        }

        boolean inChunk(int x, int z) {
            return x >= minX && x < minX + 16 && z >= minZ && z < minZ + 16;
        }

        int g(int x, int z) {
            return inChunk(x, z) ? ground[(x - minX) * 16 + (z - minZ)] : NONE;
        }

        BlockState state(int x, int y, int z) {
            return level.getBlockState(pos.set(x, y, z));
        }

        void set(int x, int y, int z, BlockState state) {
            level.setBlock(pos.set(x, y, z), state, Block.UPDATE_CLIENTS);
            changed = true;
        }

        /** The height of a column's surface, ignoring leaves, as every column is read for slopes. */
        int height(int x, int z) {
            return level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
        }

        int highestNeighbour(int x, int z) {
            int h = Integer.MIN_VALUE;
            for (Direction d : Direction.Plane.HORIZONTAL) h = Math.max(h, height(x + d.getStepX(), z + d.getStepZ()));
            return h;
        }

        int lowestNeighbour(int x, int z) {
            int h = Integer.MAX_VALUE;
            for (Direction d : Direction.Plane.HORIZONTAL) h = Math.min(h, height(x + d.getStepX(), z + d.getStepZ()));
            return h;
        }

        boolean flat(int x, int g, int z) {
            for (Direction d : Direction.Plane.HORIZONTAL) {
                if (Math.abs(height(x + d.getStepX(), z + d.getStepZ()) - g) > 1) return false;
            }
            return true;
        }

        BlockState pick(BlockState[] palette, int x, int y, int z) {
            return palette[(int) ((ForodwaithDetail.hash(seed + 99, x, y, z) >>> 33) % palette.length)];
        }

        /** Takes a column's snow layer off and un-snows its ground. */
        void bare(int x, int g, int z) {
            if (state(x, g + 1, z).is(Blocks.SNOW)) set(x, g + 1, z, Blocks.AIR.defaultBlockState());
            BlockState s = state(x, g, z);
            if (s.hasProperty(BlockStateProperties.SNOWY) && s.getValue(BlockStateProperties.SNOWY)) {
                set(x, g, z, s.setValue(BlockStateProperties.SNOWY, false));
            }
        }

        /** Replaces a column's ground block, bared of snow. */
        void setGround(int x, int g, int z, BlockState state) {
            if (state(x, g + 1, z).is(Blocks.SNOW)) set(x, g + 1, z, Blocks.AIR.defaultBlockState());
            set(x, g, z, state);
        }

        void snowOn(int x, int g, int z, int layers) {
            changed |= ForodwaithDetail.settle(level, pos, x, g + 1, z, layers);
        }

        int layers(int x, int y, int z) {
            BlockState s = state(x, y, z);
            return s.is(Blocks.SNOW) ? s.getValue(SnowLayerBlock.LAYERS) : 0;
        }

        /** Whether a tree's crown hangs over this column. */
        boolean canopy(int x, int g, int z) {
            int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
            for (int y = top; y > g + 2 && y > top - 4; y--) {
                if (state(x, y, z).is(BlockTags.LEAVES)) return true;
            }
            return false;
        }

        /** A plant on soil, in air or replacing a snow layer; a two-tall plant needs room for its top. */
        boolean plant(int x, int g, int z, BlockState plant) {
            BlockState above = state(x, g + 1, z);
            if (!(above.isAir() || above.is(Blocks.SNOW))) return false;
            if (!ForodwaithDetail.soil(state(x, g, z))) return false;
            boolean tall = plant.hasProperty(DoublePlantBlock.HALF);
            if (tall && !state(x, g + 2, z).isAir()) return false;
            BlockState lower = tall ? plant.setValue(DoublePlantBlock.HALF, DoubleBlockHalf.LOWER) : plant;
            bare(x, g, z);
            if (!lower.canSurvive(level, pos.set(x, g + 1, z))) return false;
            set(x, g + 1, z, lower);
            if (tall) set(x, g + 2, z, plant.setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER));
            return true;
        }

        /** A carpet on any solid ground, in air or replacing a snow layer. */
        void cover(int x, int g, int z, BlockState carpet) {
            BlockState above = state(x, g + 1, z);
            if (!(above.isAir() || above.is(Blocks.SNOW))) return;
            bare(x, g, z);
            if (carpet.canSurvive(level, pos.set(x, g + 1, z))) set(x, g + 1, z, carpet);
        }

        /** A single loose block or slab lying on the ground, in free room. */
        void loose(int x, int z, BlockState state) {
            int g = g(x, z);
            if (g == NONE || !ForodwaithDetail.natural(state(x, g, z))) return;
            if (!ForodwaithDetail.free(state(x, g + 1, z))) return;
            set(x, g + 1, z, state);
        }

        // ── snow ──────────────────────────────────────────────────────────

        /**
         * Wind drift: on snowy columns, snow piles {@code riser} layers deep against any step
         * one block up (more against higher ones, and most in the lee of the west and north,
         * whence the wind blows), half as deep a block further out, so the stair lines of the
         * snowfields soften into ramps; elsewhere long wind ridges, seeded noise stretched
         * across the wind, lift the snow up to {@code ridgeMax} layers where it passes
         * {@code ridge}. Snow only ever gets deeper, and never more than seven layers.
         */
        void drifts(int riser, double ridge, int ridgeMax) {
            double wind = 0.35;
            double cos = Math.cos(wind), sin = Math.sin(wind);
            for (int i = 0; i < 256; i++) {
                int g = ground[i];
                if (g == NONE) continue;
                int x = minX + (i >> 4), z = minZ + (i & 15);
                BlockState above = state(x, g + 1, z);
                BlockState s = state(x, g, z);
                boolean snowy = above.is(Blocks.SNOW) || (above.isAir() && s.is(Blocks.SNOW_BLOCK));
                if (!snowy || height(x, z) != g) continue;
                int want = 0;
                for (Direction d : Direction.Plane.HORIZONTAL) {
                    int bonus = d == Direction.WEST ? 1 : d == Direction.NORTH ? 0 : -1;
                    int n1 = height(x + d.getStepX(), z + d.getStepZ());
                    if (n1 == g + 1) {
                        want = Math.max(want, riser + bonus);
                    } else if (n1 >= g + 2) {
                        want = Math.max(want, riser + 1 + bonus);
                    } else if (n1 == g && height(x + 2 * d.getStepX(), z + 2 * d.getStepZ()) >= g + 1) {
                        want = Math.max(want, (riser + bonus) / 2);
                    }
                }
                double u = x * cos + z * sin, v = -x * sin + z * cos;
                double r = ForodwaithDetail.value(seed + 7, u, v * 3.0, 26.0);
                if (r > ridge) want = Math.max(want, 1 + (int) Math.round((r - ridge) / (1.0 - ridge) * ridgeMax));
                want = Math.min(want, 7);
                if (want >= 2 && want > layers(x, g + 1, z)) snowOn(x, g, z, want);
            }
        }

        /** A low hump of snow layers, deepest at its middle, on snowy columns. */
        void snowMound(int cx, int cz, double radius) {
            int r = (int) Math.ceil(radius);
            cx = fitX(cx, r);
            cz = fitZ(cz, r);
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    int x = cx + dx, z = cz + dz;
                    int g = g(x, z);
                    if (g == NONE) continue;
                    double t = Math.sqrt(dx * dx + dz * dz) / radius;
                    if (t >= 1.0) continue;
                    BlockState above = state(x, g + 1, z);
                    if (!(above.is(Blocks.SNOW) || (above.isAir() && state(x, g, z).is(Blocks.SNOW_BLOCK)))) continue;
                    int want = (int) Math.round(7.0 * (1.0 - t * t));
                    if (want >= 2 && want > layers(x, g + 1, z)) snowOn(x, g, z, want);
                }
            }
        }

        // ── objects, each wholly inside the chunk ─────────────────────────

        /**
         * A rounded rock (or any heap: ice blocks, rubble, ash) about {@code radius} across
         * and {@code maxH} high at its middle, its outline ragged by hash. It rests on the
         * lowest ground under it, so on a slope its uphill side is buried; every column must
         * be this biome's dry natural ground within the chunk, the ground under it may vary
         * by at most two blocks, and blocks go only into free room. Each column then gets
         * {@code snow} snow layers on top, if any.
         */
        void rock(int cx, int cz, double radius, int maxH, BlockState[] palette, int snow) {
            int r = (int) Math.ceil(radius);
            cx = fitX(cx, r);
            cz = fitZ(cz, r);
            int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (!inRock(cx, cz, dx, dz, radius)) continue;
                    int x = cx + dx, z = cz + dz;
                    int g = g(x, z);
                    if (g == NONE || !ForodwaithDetail.natural(state(x, g, z))) return;
                    low = Math.min(low, g);
                    high = Math.max(high, g);
                }
            }
            if (low == Integer.MAX_VALUE || high - low > 2) return;
            int base = low + 1;
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (!inRock(cx, cz, dx, dz, radius)) continue;
                    int x = cx + dx, z = cz + dz;
                    double t = Math.sqrt(dx * dx + dz * dz) / Math.max(0.6, radius);
                    int h = Math.max(1, (int) Math.round(maxH * Math.sqrt(Math.max(0.0, 1.0 - t * t))));
                    int top = base + h - 1;
                    int g = g(x, z);
                    int placed = NONE;
                    for (int y = g + 1; y <= top; y++) {
                        if (!ForodwaithDetail.free(state(x, y, z))) break;
                        set(x, y, z, pick(palette, x, y, z));
                        placed = y;
                    }
                    if (placed != NONE && snow > 0) snowOn(x, placed, z, snow);
                }
            }
        }

        /** Moves a centre so a shape reaching {@code r} blocks out lies wholly inside the chunk. */
        int fitX(int cx, int r) {
            return Math.max(minX + r, Math.min(minX + 15 - r, cx));
        }

        int fitZ(int cz, int r) {
            return Math.max(minZ + r, Math.min(minZ + 15 - r, cz));
        }

        private boolean inRock(int cx, int cz, int dx, int dz, double radius) {
            if (!inChunk(cx + dx, cz + dz)) return false;
            if (dx == 0 && dz == 0) return true;
            double edge = radius * (0.75 + 0.35 * ForodwaithDetail.unit(ForodwaithDetail.hash(seed + 98, cx + dx, cz + dz)));
            return dx * dx + dz * dz <= edge * edge;
        }

        /** A ragged patch of bare rock and gravel flush with the ground. */
        void patch(int cx, int cz, double radius, BlockState[] palette) {
            int r = (int) Math.ceil(radius);
            cx = fitX(cx, r);
            cz = fitZ(cz, r);
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (!inRock(cx, cz, dx, dz, radius)) continue;
                    int x = cx + dx, z = cz + dz;
                    int g = g(x, z);
                    if (g == NONE || !ForodwaithDetail.natural(state(x, g, z))) continue;
                    setGround(x, g, z, pick(palette, x, g, z));
                }
            }
        }

        /**
         * A clump of scrub: the snow comes off the clump's ground (a snow block becomes
         * coarse dirt, and stone or ice is left as it is), and plants stand on the bared soil,
         * thinning toward the clump's ragged edge.
         */
        void scrubClump(int cx, int cz, double radius, double fill, Plants plants) {
            int r = (int) Math.ceil(radius);
            cx = fitX(cx, r);
            cz = fitZ(cz, r);
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (!inRock(cx, cz, dx, dz, radius)) continue;
                    int x = cx + dx, z = cz + dz;
                    int g = g(x, z);
                    if (g == NONE) continue;
                    BlockState above = state(x, g + 1, z);
                    if (!(above.isAir() || above.is(Blocks.SNOW))) continue;
                    BlockState s = state(x, g, z);
                    if (s.is(Blocks.SNOW_BLOCK) || (ForodwaithDetail.natural(s) && !ForodwaithDetail.soil(s)
                            && !s.is(Blocks.PACKED_ICE) && !s.is(Blocks.BLUE_ICE) && which == ForodwaithBiome.PALE_WASTES)) {
                        setGround(x, g, z, b(Blocks.COARSE_DIRT));
                    } else if (ForodwaithDetail.soil(s)) {
                        bare(x, g, z);
                    } else {
                        continue;
                    }
                    double d = Math.sqrt(dx * dx + dz * dz) / radius;
                    double u = ForodwaithDetail.unit(ForodwaithDetail.hash(seed + 97, x, z));
                    if (u > fill * (1.0 - 0.45 * d)) continue;
                    plant(x, g, z, plants.pick(ForodwaithDetail.unit(ForodwaithDetail.hash(seed + 96, x, z))));
                }
            }
        }

        /** Scree at the foot of faces: loose rock on ground with a neighbour three or more blocks higher. */
        void scree(double chance) {
            for (int i = 0; i < 256; i++) {
                int g = ground[i];
                if (g == NONE) continue;
                int x = minX + (i >> 4), z = minZ + (i & 15);
                BlockState s = state(x, g, z);
                if (!ForodwaithDetail.natural(s) || s.is(Blocks.PACKED_ICE) || s.is(Blocks.BLUE_ICE)) continue;
                if (highestNeighbour(x, z) < g + 3) continue;
                if (ForodwaithDetail.unit(ForodwaithDetail.hash(seed + 95, x, z)) >= chance) continue;
                setGround(x, g, z, pick(SCREE, x, g, z));
            }
        }

        /** A small ice shard: a blue-cored packed-ice spike with a clear ice tip, and stubs at its foot. */
        void shard(int cx, int cz, int h) {
            int g = g(cx, cz);
            if (g == NONE || !ForodwaithDetail.natural(state(cx, g, cz)) || !flat(cx, g, cz)) return;
            for (int y = g + 1; y <= g + h; y++) {
                if (!ForodwaithDetail.free(state(cx, y, cz))) return;
            }
            for (int y = g + 1; y <= g + h; y++) {
                set(cx, y, cz, y == g + h ? b(Blocks.ICE) : y == g + 1 ? b(Blocks.BLUE_ICE) : b(Blocks.PACKED_ICE));
            }
            for (Direction d : Direction.Plane.HORIZONTAL) {
                int x = cx + d.getStepX(), z = cz + d.getStepZ();
                if (ForodwaithDetail.unit(ForodwaithDetail.hash(seed + 94, x, z)) < 0.5) continue;
                int gg = g(x, z);
                if (gg == NONE || gg != g || !ForodwaithDetail.free(state(x, g + 1, z))) continue;
                set(x, g + 1, z, b(Blocks.PACKED_ICE));
                if (h >= 4 && ForodwaithDetail.free(state(x, g + 2, z))) set(x, g + 2, z, b(Blocks.ICE));
            }
        }

        /** A log lying along x or z over level natural ground, with snow on it or moss under a crown. */
        void fallenLog(BlockState log, int length, boolean mossy) {
            boolean alongX = random.nextBoolean();
            int x0 = minX + 1 + random.nextInt(alongX ? Math.max(1, 15 - length) : 14);
            int z0 = minZ + 1 + random.nextInt(alongX ? 14 : Math.max(1, 15 - length));
            int g0 = g(x0, z0);
            if (g0 == NONE) return;
            for (int l = 0; l < length; l++) {
                int x = x0 + (alongX ? l : 0), z = z0 + (alongX ? 0 : l);
                int g = g(x, z);
                if (g != g0 || !ForodwaithDetail.natural(state(x, g, z)) || !ForodwaithDetail.free(state(x, g + 1, z))) return;
            }
            BlockState lying = log.setValue(RotatedPillarBlock.AXIS, alongX ? Direction.Axis.X : Direction.Axis.Z);
            for (int l = 0; l < length; l++) {
                int x = x0 + (alongX ? l : 0), z = z0 + (alongX ? 0 : l);
                set(x, g0 + 1, z, lying);
                if (mossy && canopy(x, g0, z)) {
                    if (ForodwaithDetail.unit(ForodwaithDetail.hash(seed + 93, x, z)) < 0.45) {
                        BlockState moss = b(Blocks.MOSS_CARPET);
                        if (state(x, g0 + 2, z).isAir()) set(x, g0 + 2, z, moss);
                    }
                } else if (mossy) {
                    snowOn(x, g0 + 1, z, 1);
                }
            }
        }

        /** A stump one to three blocks tall, often with a root on a side or two. */
        void stump(BlockState log, int height, boolean snowy) {
            int x = minX + 2 + random.nextInt(12), z = minZ + 2 + random.nextInt(12);
            int g = g(x, z);
            if (g == NONE || !ForodwaithDetail.natural(state(x, g, z))) return;
            for (int y = g + 1; y <= g + height; y++) {
                if (!ForodwaithDetail.free(state(x, y, z))) return;
            }
            BlockState upright = log.setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y);
            for (int y = g + 1; y <= g + height; y++) set(x, y, z, upright);
            for (Direction d : Direction.Plane.HORIZONTAL) {
                if (random.nextInt(3) != 0) continue;
                int rx = x + d.getStepX(), rz = z + d.getStepZ();
                if (g(rx, rz) != g || !ForodwaithDetail.free(state(rx, g + 1, rz))) continue;
                set(rx, g + 1, rz, log.setValue(RotatedPillarBlock.AXIS, d.getAxis()));
                if (snowy) snowOn(rx, g + 1, rz, 1);
            }
            if (snowy) snowOn(x, g + height, z, 1);
        }

        // ── water ─────────────────────────────────────────────────────────

        /** How many blocks (1 to 4, or 5 if none) to the nearest land at or above level {@code y}. */
        int shoreDistance(int x, int y, int z) {
            for (int r = 1; r <= 4; r++) {
                for (int ox = -1; ox <= 1; ox++) {
                    for (int oz = -1; oz <= 1; oz++) {
                        if (ox == 0 && oz == 0) continue;
                        BlockState s = state(x + ox * r, y, z + oz * r);
                        if (!s.isAir() && s.getFluidState().isEmpty() && !s.is(Blocks.ICE) && !s.is(Blocks.PACKED_ICE)
                                && !s.is(Blocks.SNOW)) return r;
                    }
                }
            }
            return 5;
        }

        /** How many blocks (1 to {@code max}, or max + 1 if none) to the nearest water at or just below level {@code g}. */
        int waterDistance(int x, int g, int z, int max) {
            for (int r = 1; r <= max; r++) {
                for (int ox = -1; ox <= 1; ox++) {
                    for (int oz = -1; oz <= 1; oz++) {
                        if (ox == 0 && oz == 0) continue;
                        for (int y = g - 1; y <= g + 1; y++) {
                            if (state(x + ox * r, y, z + oz * r).getFluidState().is(FluidTags.WATER)) return r;
                        }
                    }
                }
            }
            return max + 1;
        }
    }
}
