package com.lotrmod.worldgen.feature;

import com.lotrmod.worldgen.forodwaith.ForodwaithBiome;
import com.lotrmod.worldgen.forodwaith.ForodwaithTerrain;
import com.mojang.serialization.Codec;
import net.minecraft.core.BlockPos;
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

/**
 * {@code lotrmod:forodwaith_permafrost_detail}: runs after
 * {@code lotrmod:forodwaith_exposed_ground} in {@code lotrmod:forodwaith_permafrost_barrens}
 * and finishes the ground the terrain shaped ({@link ForodwaithTerrain}):
 *
 * <ul>
 *   <li><b>Patterned ground</b>: the one-block troughs of the ice-wedge polygon
 *       network ({@link ForodwaithTerrain#polygonEdge}) are bared of snow and
 *       floored with gravel and cobbled deepslate, so the barrens read as a net of
 *       frost polygons a dozen blocks across, as real permafrost does.</li>
 *   <li><b>Frozen thaw ponds</b>: the flat floors of the thaw ponds
 *       ({@link ForodwaithTerrain#permafrostPondFloor}) become ice over packed
 *       ice, bared of snow.</li>
 *   <li><b>Frost-heaved stones</b>: a few lumps of cobbled deepslate, tuff and
 *       stone, one to three blocks, pushed up through the snow, in about one
 *       chunk in two.</li>
 * </ul>
 *
 * <p>The troughs and ponds are pure functions of world x/z, so they run on across
 * chunk borders. Everything is decided per column of the current chunk only, by
 * the biome at that column's surface, and only natural ground (snow, deepslate,
 * cobbled deepslate, gravel, stone) or a snow layer is ever replaced. Writes use
 * {@link Block#UPDATE_CLIENTS}, like the other Forodwaith thaws.
 */
public final class ForodwaithPermafrostDetailFeature extends Feature<NoneFeatureConfiguration> {
    /** A column this close to a polygon edge, in blocks, is in a trough. */
    private static final double TROUGH = 0.6;

    public ForodwaithPermafrostDetailFeature(Codec<NoneFeatureConfiguration> codec) {
        super(codec);
    }

    @Override
    public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> context) {
        WorldGenLevel level = context.level();
        RandomSource random = context.random();
        ChunkPos chunk = new ChunkPos(context.origin());
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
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
                if (!natural(ground)) continue;
                if (ForodwaithBiome.of(level.getBiome(pos.set(x, groundY + 1, z))) != ForodwaithBiome.PERMAFROST_BARRENS) {
                    continue;
                }

                BlockState top = null, under = null;
                int floor = ForodwaithTerrain.permafrostPondFloor(x, z);
                if (floor != Integer.MIN_VALUE && groundY <= floor && groundY >= floor - 1) {
                    top = Blocks.ICE.defaultBlockState();
                    under = Blocks.PACKED_ICE.defaultBlockState();
                } else if (ForodwaithTerrain.polygonEdge(x, z) < TROUGH) {
                    long h = BlockPos.asLong(x, 0, z) * 0x9E3779B97F4A7C15L;
                    top = ((h >>> 40) & 7) < 5 ? Blocks.GRAVEL.defaultBlockState()
                            : Blocks.COBBLED_DEEPSLATE.defaultBlockState();
                }
                if (top == null) continue;

                if (layer) level.setBlock(pos.set(x, y, z), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                level.setBlock(pos.set(x, groundY, z), top, Block.UPDATE_CLIENTS);
                if (under != null && natural(level.getBlockState(pos.set(x, groundY - 1, z)))) {
                    level.setBlock(pos, under, Block.UPDATE_CLIENTS);
                }
                changed = true;
            }
        }

        if (random.nextBoolean()) changed |= stones(level, random, chunk, pos);
        return changed;
    }

    /** One to three lumps of frost-heaved rock, each a block or a few, inside the chunk. */
    private static boolean stones(WorldGenLevel level, RandomSource random, ChunkPos chunk,
                                  BlockPos.MutableBlockPos pos) {
        boolean placed = false;
        int lumps = 1 + random.nextInt(3);
        BlockState[] rock = {Blocks.COBBLED_DEEPSLATE.defaultBlockState(), Blocks.TUFF.defaultBlockState(),
                Blocks.STONE.defaultBlockState(), Blocks.COBBLED_DEEPSLATE.defaultBlockState()};
        for (int i = 0; i < lumps; i++) {
            int x = chunk.getMinBlockX() + 2 + random.nextInt(12);
            int z = chunk.getMinBlockZ() + 2 + random.nextInt(12);
            BlockState block = rock[random.nextInt(rock.length)];
            int size = random.nextInt(3);
            for (int k = 0; k <= size; k++) {
                int bx = x + (k == 1 ? 1 : 0), bz = z + (k == 2 ? 1 : 0);
                int y = level.getHeight(Heightmap.Types.WORLD_SURFACE, bx, bz) - 1;
                if (y - 2 <= level.getMinBuildHeight() || y + 2 >= level.getMaxBuildHeight()) continue;
                // The stone takes a snow layer's place, or sits on bare ground
                boolean layer = level.getBlockState(pos.set(bx, y, bz)).is(Blocks.SNOW);
                int groundY = layer ? y - 1 : y;
                if (!natural(level.getBlockState(pos.set(bx, groundY, bz)))) continue;
                if (ForodwaithBiome.of(level.getBiome(pos.set(bx, groundY + 1, bz))) != ForodwaithBiome.PERMAFROST_BARRENS) continue;
                if (!layer && !level.getBlockState(pos.set(bx, groundY + 1, bz)).isAir()) continue;
                placed |= level.setBlock(pos.set(bx, groundY + 1, bz), block, Block.UPDATE_CLIENTS);
                if (k == 0 && size == 2 && level.getBlockState(pos.set(bx, groundY + 2, bz)).isAir()) {
                    placed |= level.setBlock(pos, block, Block.UPDATE_CLIENTS);
                }
            }
        }
        return placed;
    }

    /** Natural ground of the barrens that may be finished: never ice, wood, plants or anything placed. */
    private static boolean natural(BlockState state) {
        return state.is(Blocks.SNOW_BLOCK) || state.is(Blocks.DEEPSLATE) || state.is(Blocks.COBBLED_DEEPSLATE)
                || state.is(Blocks.GRAVEL) || state.is(Blocks.STONE) || state.is(Blocks.TUFF)
                || state.is(Blocks.DIRT) || state.is(Blocks.COARSE_DIRT);
    }
}
