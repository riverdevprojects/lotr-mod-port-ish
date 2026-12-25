package com.lotrmod.worldgen.feature;

import com.lotrmod.worldgen.forodwaith.ForodwaithBiome;
import com.mojang.serialization.Codec;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;
import net.minecraft.world.level.levelgen.synth.PerlinSimplexNoise;

import java.util.List;

/**
 * {@code lotrmod:forodwaith_exposed_ground}: runs after {@code minecraft:freeze_top_layer}
 * in {@code lotrmod:forodwaith_frozen_tundra} and {@code lotrmod:forodwaith_permafrost_barrens}
 * and bares patches of ground the freeze snowed over, each in its own pattern and palette,
 * so neither reads as a copy of the Whiteout Plains.
 *
 * <p>Per column of the current chunk only, deciding by the biome actually at that column's
 * surface (anything that is neither of the two is left alone):
 * <ul>
 *   <li><b>Frozen Tundra</b>: ragged islands of bare ground, very roughly a quarter of the
 *       land, amid unbroken snow. Inside an island the snow layer comes off coarse dirt,
 *       dirt or gravel, and a one-block snow plate from the surface rule becomes coarse
 *       dirt, or gravel where a finer noise says so. Within slow, seeded "scrub grounds",
 *       a dead bush may stand on the bared ground where it can survive (coarse dirt and
 *       dirt; never gravel), a handful per few chunks.</li>
 *   <li><b>Permafrost Barrens</b>: broad dark shelves, plus a network of narrow cracks
 *       (the zero lines of a warped noise) that reaches out of them into the snow, together
 *       very roughly 40-50% of the land, leaving large unbroken snow sheets between. The
 *       snow layer comes off deepslate, cobbled deepslate or gravel, and a one-block snow
 *       plate becomes deepslate with cobbled-deepslate and gravel spalls on the shelves, and
 *       gravel or cobbled deepslate in the cracks.</li>
 * </ul>
 *
 * <p>All masks are seeded {@link PerlinSimplexNoise} over world x/z, so the pattern runs on
 * across chunk borders and is the same whichever order chunks decorate in. Nothing is dug
 * or raised: only a snow layer is removed, or a snow plate swapped for ground at the same
 * height, and a plate only when it is the topmost block, lies on natural stone, dirt or
 * gravel and sits in the same target biome as the column. Water, ice, leaves, logs, plants,
 * thicker snow and anything else are never touched. Every write is inside the current chunk
 * and uses {@link Block#UPDATE_CLIENTS}, like the other Forodwaith thaws.
 *
 * <p>Snow that falls later in play will still settle on the bared ground in a snowstorm,
 * as it does everywhere cold; this only sets how the land is generated.
 */
public final class ForodwaithExposedGroundFeature extends Feature<NoneFeatureConfiguration> {
    private static final long SALT = 0x3C6EF372FE94F82BL;

    // Frozen Tundra: islands of about 20-40 blocks with ragged edges
    private static final double TUNDRA_SCALE = 30.0;
    private static final double TUNDRA_EDGE_SCALE = 6.0;
    private static final double TUNDRA_EDGE = 0.3;
    /** Mask above this is bare; with the mask's spread this is roughly a quarter of the land. */
    private static final double TUNDRA_BARE = 0.19;
    private static final double TUNDRA_PALETTE_SCALE = 7.0;
    /** Palette noise above this makes a converted plate gravel rather than coarse dirt. */
    private static final double TUNDRA_GRAVEL = 0.28;
    private static final double SCRUB_GROUND_SCALE = 48.0;
    private static final double SCRUB_GROUND = 0.18;
    private static final double SCRUB_SCALE = 2.3;
    private static final double SCRUB = 0.5;

    // Permafrost Barrens: wide shelves, and cracks reaching from them across the snow
    private static final double PERMAFROST_SCALE = 44.0;
    private static final double PERMAFROST_EDGE_SCALE = 9.0;
    private static final double PERMAFROST_EDGE = 0.25;
    /** Mask above this is an open shelf. */
    private static final double PERMAFROST_BARE = 0.08;
    private static final double CRACK_SCALE = 11.0;
    private static final double CRACK_WARP_SCALE = 17.0;
    /** How far, in blocks, the crack lines are pushed about so they wander. */
    private static final double CRACK_WARP = 4.0;
    /** Crack noise within this of zero is a crack. */
    private static final double CRACK_WIDTH = 0.06;
    /** Cracks only run where the shelf mask is above this, so the snow sheets' hearts stay whole. */
    private static final double CRACK_REACH = -0.22;
    private static final double PERMAFROST_PALETTE_SCALE = 5.0;
    private static final double SPALL_GRAVEL = 0.3;
    private static final double SPALL_COBBLED = -0.25;

    private static volatile Masks masks;

    public ForodwaithExposedGroundFeature(Codec<NoneFeatureConfiguration> codec) {
        super(codec);
    }

    @Override
    public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> context) {
        WorldGenLevel level = context.level();
        ChunkPos chunk = new ChunkPos(context.origin());
        Masks m = masks(level.getSeed());
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        BlockState bush = Blocks.DEAD_BUSH.defaultBlockState();
        boolean changed = false;

        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                int x = chunk.getMinBlockX() + dx;
                int z = chunk.getMinBlockZ() + dz;
                int y = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
                if (y - 2 <= level.getMinBuildHeight() || y + 1 >= level.getMaxBuildHeight()) continue;

                boolean layer = level.getBlockState(pos.set(x, y, z)).is(Blocks.SNOW);
                int groundY = layer ? y - 1 : y;
                BlockState ground = level.getBlockState(pos.set(x, groundY, z));
                boolean plate = ground.is(Blocks.SNOW_BLOCK);
                if (!plate && !liftsFor(ground, true) && !liftsFor(ground, false)) continue;

                ForodwaithBiome biome = ForodwaithBiome.of(level.getBiome(pos.set(x, groundY + 1, z)));
                if (biome != ForodwaithBiome.FROZEN_TUNDRA && biome != ForodwaithBiome.PERMAFROST_BARRENS) continue;
                boolean tundra = biome == ForodwaithBiome.FROZEN_TUNDRA;

                BlockState bared;
                if (tundra) {
                    if (!m.tundraBare(x, z)) continue;
                    bared = m.tundraPlate(x, z);
                } else {
                    boolean shelf = m.permafrostShelf(x, z);
                    boolean crack = !shelf && m.permafrostCrack(x, z);
                    if (!shelf && !crack) continue;
                    bared = crack ? m.crackPlate(x, z) : m.shelfPlate(x, z);
                }

                if (plate) {
                    if (!shallowPlate(level, pos, x, groundY, z)) continue;
                    // The plate's own block must lie in the same biome, so peers never mix palettes
                    if (ForodwaithBiome.of(level.getBiome(pos.set(x, groundY, z))) != biome) continue;
                } else if (!liftsFor(ground, tundra)) {
                    continue;
                }

                if (layer) {
                    level.setBlock(pos.set(x, y, z), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                    changed = true;
                }
                // None of the permitted grounds has a snowy property, so there is nothing to unset
                if (plate) {
                    level.setBlock(pos.set(x, groundY, z), bared, Block.UPDATE_CLIENTS);
                    changed = true;
                }

                if (tundra && m.scrub(x, z)) {
                    pos.set(x, groundY + 1, z);
                    if (level.getBlockState(pos).isAir() && bush.canSurvive(level, pos)) {
                        changed |= level.setBlock(pos, bush, Block.UPDATE_CLIENTS);
                    }
                }
            }
        }
        return changed;
    }

    /** Whether a snow layer may come off this ground in the tundra (or the barrens). */
    private static boolean liftsFor(BlockState ground, boolean tundra) {
        if (tundra) {
            return ground.is(Blocks.COARSE_DIRT) || ground.is(Blocks.DIRT) || ground.is(Blocks.GRAVEL);
        }
        return ground.is(Blocks.DEEPSLATE) || ground.is(Blocks.COBBLED_DEEPSLATE) || ground.is(Blocks.GRAVEL);
    }

    /** A surface-rule snow plate: one block thick, on natural stone, dirt or gravel. */
    private static boolean shallowPlate(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int y, int z) {
        BlockState under = level.getBlockState(pos.set(x, y - 1, z));
        return under.is(BlockTags.BASE_STONE_OVERWORLD) || under.is(BlockTags.DIRT) || under.is(Blocks.GRAVEL);
    }

    private static Masks masks(long seed) {
        Masks m = masks;
        if (m == null || m.seed != seed) {
            m = new Masks(seed);
            masks = m;
        }
        return m;
    }

    /** The seeded noise fields for one world; immutable once built. */
    private static final class Masks {
        final long seed;
        final PerlinSimplexNoise tundra;
        final PerlinSimplexNoise tundraEdge;
        final PerlinSimplexNoise tundraPalette;
        final PerlinSimplexNoise scrubGround;
        final PerlinSimplexNoise scrub;
        final PerlinSimplexNoise permafrost;
        final PerlinSimplexNoise permafrostEdge;
        final PerlinSimplexNoise crack;
        final PerlinSimplexNoise crackWarpX;
        final PerlinSimplexNoise crackWarpZ;
        final PerlinSimplexNoise permafrostPalette;

        Masks(long seed) {
            this.seed = seed;
            long s = seed ^ SALT;
            tundra = noise(s + 1, 0, 1);
            tundraEdge = noise(s + 2, 0);
            tundraPalette = noise(s + 3, 0);
            scrubGround = noise(s + 4, 0);
            scrub = noise(s + 5, 0);
            permafrost = noise(s + 11, 0, 1);
            permafrostEdge = noise(s + 12, 0);
            crack = noise(s + 13, 0);
            crackWarpX = noise(s + 14, 0);
            crackWarpZ = noise(s + 15, 0);
            permafrostPalette = noise(s + 16, 0);
        }

        boolean tundraBare(int x, int z) {
            double n = sample(tundra, x, z, TUNDRA_SCALE) + TUNDRA_EDGE * sample(tundraEdge, x, z, TUNDRA_EDGE_SCALE);
            return n > TUNDRA_BARE;
        }

        BlockState tundraPlate(int x, int z) {
            return sample(tundraPalette, x, z, TUNDRA_PALETTE_SCALE) > TUNDRA_GRAVEL
                    ? Blocks.GRAVEL.defaultBlockState() : Blocks.COARSE_DIRT.defaultBlockState();
        }

        boolean scrub(int x, int z) {
            return sample(scrubGround, x, z, SCRUB_GROUND_SCALE) > SCRUB_GROUND
                    && sample(scrub, x, z, SCRUB_SCALE) > SCRUB;
        }

        private double shelfMask(int x, int z) {
            return sample(permafrost, x, z, PERMAFROST_SCALE)
                    + PERMAFROST_EDGE * sample(permafrostEdge, x, z, PERMAFROST_EDGE_SCALE);
        }

        boolean permafrostShelf(int x, int z) {
            return shelfMask(x, z) > PERMAFROST_BARE;
        }

        boolean permafrostCrack(int x, int z) {
            if (shelfMask(x, z) <= CRACK_REACH) return false;
            double wx = x + CRACK_WARP * sample(crackWarpX, x, z, CRACK_WARP_SCALE);
            double wz = z + CRACK_WARP * sample(crackWarpZ, x, z, CRACK_WARP_SCALE);
            return Math.abs(crack.getValue(wx / CRACK_SCALE, wz / CRACK_SCALE, false)) < CRACK_WIDTH;
        }

        BlockState shelfPlate(int x, int z) {
            double n = sample(permafrostPalette, x, z, PERMAFROST_PALETTE_SCALE);
            if (n > SPALL_GRAVEL) return Blocks.GRAVEL.defaultBlockState();
            if (n < SPALL_COBBLED) return Blocks.COBBLED_DEEPSLATE.defaultBlockState();
            return Blocks.DEEPSLATE.defaultBlockState();
        }

        BlockState crackPlate(int x, int z) {
            return sample(permafrostPalette, x, z, PERMAFROST_PALETTE_SCALE) > 0.0
                    ? Blocks.GRAVEL.defaultBlockState() : Blocks.COBBLED_DEEPSLATE.defaultBlockState();
        }

        private static double sample(PerlinSimplexNoise noise, int x, int z, double scale) {
            return noise.getValue(x / scale, z / scale, false);
        }

        private static PerlinSimplexNoise noise(long seed, Integer... octaves) {
            return new PerlinSimplexNoise(RandomSource.create(seed), List.of(octaves));
        }
    }
}
