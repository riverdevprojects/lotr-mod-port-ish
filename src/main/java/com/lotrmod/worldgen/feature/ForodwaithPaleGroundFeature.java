package com.lotrmod.worldgen.feature;

import com.lotrmod.worldgen.forodwaith.ForodwaithBiome;
import com.mojang.serialization.Codec;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;

/**
 * {@code lotrmod:forodwaith_pale_ground}: runs after {@code minecraft:freeze_top_layer}
 * in {@code lotrmod:forodwaith_pale_wastes}. It lifts the fresh snow layer off the ash-gray
 * ground and adds a sparse scatter of dead scrub.
 *
 * <p>Per column of the chunk, in the Pale Wastes only:
 * <ul>
 *   <li>A top snow layer goes unless seeded, chunk-independent value noise marks a
 *       lingering patch there (about a tenth of the ground in the interior, somewhat
 *       more within a few blocks of another biome so the edge is not a hard line). Ice
 *       the freeze made is never touched.</li>
 *   <li>Where the ground is left bare, a dead bush may grow, only inside slow seeded
 *       "groves", only by hash chance, and only where the vanilla dead bush can survive
 *       (in the Pale Wastes' surface that is its light-gray terracotta speckle). That
 *       works out to a couple of bushes per chunk, in loose clusters.</li>
 * </ul>
 */
public final class ForodwaithPaleGroundFeature extends Feature<NoneFeatureConfiguration> {
    private static final long SALT = 0x510E527FADE682D1L;
    /** Noise above this keeps its snow anywhere. */
    private static final double PATCH = 0.70;
    /** Noise above this keeps its snow near another biome. */
    private static final double EDGE_PATCH = 0.50;
    private static final int EDGE_PROBE = 6;
    private static final double GROVE = 0.56;
    private static final double SCRUB = 0.22;

    public ForodwaithPaleGroundFeature(Codec<NoneFeatureConfiguration> codec) {
        super(codec);
    }

    @Override
    public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> context) {
        WorldGenLevel level = context.level();
        ChunkPos chunk = new ChunkPos(context.origin());
        ResourceKey<Biome> biome = ForodwaithBiome.PALE_WASTES.key();
        long seed = level.getSeed() ^ SALT;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        BlockState bush = Blocks.DEAD_BUSH.defaultBlockState();
        boolean changed = false;

        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                int x = chunk.getMinBlockX() + dx;
                int z = chunk.getMinBlockZ() + dz;
                int y = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
                if (y - 1 <= level.getMinBuildHeight() || y + 1 >= level.getMaxBuildHeight()) continue;

                int groundY = y;
                boolean checked = false;
                if (level.getBlockState(pos.set(x, y, z)).is(Blocks.SNOW)) {
                    double n = patch(seed, x, z);
                    if (n > PATCH) continue;
                    if (!level.getBiome(pos).is(biome)) continue;
                    checked = true;
                    if (n > EDGE_PATCH && nearOtherBiome(level, pos, x, y, z, biome)) continue;

                    level.setBlock(pos.set(x, y, z), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                    BlockState below = level.getBlockState(pos.set(x, y - 1, z));
                    if (below.hasProperty(BlockStateProperties.SNOWY) && below.getValue(BlockStateProperties.SNOWY)) {
                        level.setBlock(pos, below.setValue(BlockStateProperties.SNOWY, false), Block.UPDATE_CLIENTS);
                    }
                    groundY = y - 1;
                    changed = true;
                }

                if (!scrub(seed, x, z)) continue;
                pos.set(x, groundY + 1, z);
                if (!level.getBlockState(pos).isAir() || !bush.canSurvive(level, pos)) continue;
                if (!checked && !level.getBiome(pos).is(biome)) continue;
                changed |= level.setBlock(pos, bush, Block.UPDATE_CLIENTS);
            }
        }
        return changed;
    }

    private static boolean nearOtherBiome(WorldGenLevel level, BlockPos.MutableBlockPos pos,
                                          int x, int y, int z, ResourceKey<Biome> biome) {
        int[][] probes = {{EDGE_PROBE, 0}, {-EDGE_PROBE, 0}, {0, EDGE_PROBE}, {0, -EDGE_PROBE}};
        for (int[] p : probes) {
            if (!level.getBiome(pos.set(x + p[0], y, z + p[1])).is(biome)) return true;
        }
        return false;
    }

    /** Two octaves of seeded value noise, broad enough to read as drifted patches, not speckle. */
    private static double patch(long seed, int x, int z) {
        return 0.6 * value(seed, x, z, 11) + 0.4 * value(seed ^ 0x5DEECE66DL, x, z, 4);
    }

    private static boolean scrub(long seed, int x, int z) {
        if (value(seed ^ 0x2545F4914F6CDD1DL, x, z, 14) <= GROVE) return false;
        return hash(seed ^ 0x9E3779B97F4A7C15L, x, z) < SCRUB;
    }

    private static double value(long seed, int x, int z, int size) {
        int cx = Math.floorDiv(x, size);
        int cz = Math.floorDiv(z, size);
        double fx = (x - cx * size + 0.5) / size;
        double fz = (z - cz * size + 0.5) / size;
        fx = fx * fx * (3.0 - 2.0 * fx);
        fz = fz * fz * (3.0 - 2.0 * fz);
        double a = hash(seed, cx, cz);
        double b = hash(seed, cx + 1, cz);
        double c = hash(seed, cx, cz + 1);
        double d = hash(seed, cx + 1, cz + 1);
        return Mth.lerp(fz, Mth.lerp(fx, a, b), Mth.lerp(fx, c, d));
    }

    private static double hash(long seed, int cx, int cz) {
        long h = seed + cx * 0x9E3779B97F4A7C15L + cz * 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        h *= 0xC4CEB9FE1A85EC53L;
        h ^= h >>> 33;
        return (h >>> 11) * 0x1.0p-53;
    }
}
