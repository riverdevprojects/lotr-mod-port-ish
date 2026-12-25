package com.lotrmod.worldgen.feature;

import com.lotrmod.worldgen.forodwaith.ForodwaithBiome;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.FeatureConfiguration;

import java.util.ArrayList;
import java.util.List;

/**
 * Shallow mineral pools with a continuous stone lining and a shared water level.
 * The complete excavation and containment footprint is checked before placement.
 */
public final class ForodwaithFrostfirePoolFeature extends Feature<ForodwaithFrostfirePoolFeature.Config> {
    private static final int RADIUS = 6;
    private static final int WIDTH = RADIUS * 2 + 1;

    public record Config(int oneIn) implements FeatureConfiguration {
        public static final Codec<Config> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.intRange(1, 4096).optionalFieldOf("one_in", 16).forGetter(Config::oneIn)
        ).apply(instance, Config::new));
    }

    public ForodwaithFrostfirePoolFeature(Codec<Config> codec) {
        super(codec);
    }

    // Depth zero denotes a dry containment column. Surface includes thin snow.
    private record Column(int x, int z, int depth, int ground, int surface) {
        int bottom(int waterY) {
            return waterY - Math.max(1, depth);
        }

        int top(int waterY) {
            return depth == 0 ? Math.min(ground, waterY + 1) : waterY;
        }
    }

    @Override
    public boolean place(FeaturePlaceContext<Config> context) {
        WorldGenLevel level = context.level();
        RandomSource random = context.random();
        if (random.nextInt(context.config().oneIn()) != 0) return false;

        ResourceKey<Biome> biome = ForodwaithBiome.FROSTFIRE_BASIN.key();
        BlockPos origin = context.origin();
        if (!level.getBiome(level.getHeightmapPos(Heightmap.Types.WORLD_SURFACE, origin)).is(biome)) {
            return false;
        }

        ChunkPos chunk = new ChunkPos(origin);
        var terrain = level.getChunk(chunk.x, chunk.z);
        if (!terrain.getAllStarts().isEmpty() || !terrain.getAllReferences().isEmpty()) return false;

        // Aim for dry natural benches; the exact native terrain is rougher than
        // the macro-height field. All attempts still use one chunk and bounded work.
        int[] offsets = {4, 8, 11};
        int start = random.nextInt(9);
        for (int i = 0; i < 9; i++) {
            int cell = (start + i) % 9;
            int cx = chunk.getMinBlockX() + offsets[cell / 3];
            int cz = chunk.getMinBlockZ() + offsets[cell % 3];
            int[] depths = footprint(random);
            if (tryPool(level, random, biome, chunk, cx, cz, depths)) return true;
        }
        return false;
    }

    private static boolean tryPool(WorldGenLevel level, RandomSource random, ResourceKey<Biome> biome,
                                   ChunkPos chunk, int cx, int cz, int[] depths) {
        List<Column> columns = new ArrayList<>();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int low = Integer.MAX_VALUE;
        int high = Integer.MIN_VALUE;
        int rimCount = 0;
        int deepCount = 0;
        Column mineral = null;

        // Survey only the water footprint and its cardinal containment ring.
        for (int i = 0; i < depths.length; i++) {
            if (depths[i] == 0) continue;
            int x = cx + i % WIDTH - RADIUS;
            int z = cz + i / WIDTH - RADIUS;
            if ((x >> 4) != chunk.x || (z >> 4) != chunk.z) return false;

            int surface = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
            if (surface <= level.getMinBuildHeight() || surface + 1 >= level.getMaxBuildHeight()) {
                return false;
            }

            int ground = surface;
            BlockState cover = level.getBlockState(pos.set(x, surface, z));
            if (cover.is(Blocks.SNOW)) {
                if (cover.getValue(SnowLayerBlock.LAYERS) > 2) return false;
                ground--;
            }

            low = Math.min(low, ground);
            high = Math.max(high, ground);
            if (high - low > 4) return false;

            Column c = new Column(x, z, Math.max(0, depths[i]), ground, surface);
            columns.add(c);
            if (c.depth == 2) deepCount++;
            if (c.depth == 0 && random.nextInt(++rimCount) == 0) mineral = c;
        }

        if (mineral == null || deepCount == 0 || low < 65 || low > 130) return false;
        int waterY = low;

        // Validate every changed block, the foundation below it and open headroom.
        for (Column c : columns) {
            int bottom = c.bottom(waterY);
            if (bottom <= level.getMinBuildHeight()) return false;

            for (int y = bottom - 1; y <= c.surface + 1; y++) {
                pos.set(c.x, y, c.z);
                if (!level.getBiome(pos).is(biome)) return false;

                BlockState state = level.getBlockState(pos);
                if (!state.getFluidState().isEmpty() || state.hasBlockEntity()) return false;

                if (y <= c.ground) {
                    if (!natural(state) || !state.isCollisionShapeFullBlock(level, pos)) return false;
                    if (y < bottom && state.is(Blocks.GRAVEL)) return false;
                } else if (y == c.surface) {
                    if (!state.is(Blocks.SNOW) || state.getValue(SnowLayerBlock.LAYERS) > 2) {
                        return false;
                    }
                } else if (!state.isAir()) {
                    return false;
                }

                if (y >= bottom && y <= c.surface && !level.ensureCanWrite(pos)) return false;
            }
        }

        // Build all floors and banks before introducing any fluid.
        for (Column c : columns) {
            int bottom = c.bottom(waterY);
            int top = c.top(waterY);
            int stoneTop = c.depth == 0 ? top : bottom;
            boolean accent = c.depth == 0
                    && Math.abs(c.x - mineral.x) + Math.abs(c.z - mineral.z) <= 1;
            Block rock = random.nextInt(5) < (c.depth == 0 ? 3 : 2)
                    ? Blocks.TUFF : Blocks.SMOOTH_BASALT;

            for (int y = bottom; y <= stoneTop; y++) {
                Block block = accent && y == stoneTop ? Blocks.CALCITE : rock;
                pos.set(c.x, y, c.z);
                if (!level.setBlock(pos, block.defaultBlockState(), Block.UPDATE_CLIENTS)
                        && !level.getBlockState(pos).is(block)) return false;
            }

            // Remove only surveyed overburden; future water cells stay solid for now.
            for (int y = c.surface; y > top; y--) {
                pos.set(c.x, y, c.z);
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        }

        // Fill bottom-up with source blocks. Every shelf is already stone-lined.
        boolean placed = false;
        for (int y = waterY - 1; y <= waterY; y++) {
            for (Column c : columns) {
                if (c.depth == 0 || y <= c.bottom(waterY)) continue;
                pos.set(c.x, y, c.z);
                placed |= level.setBlock(pos, Blocks.WATER.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        }
        return placed;
    }

    // Zero is untouched terrain, -1 is bank, and positive values are water depths.
    private static int[] footprint(RandomSource random) {
        int[] depths = new int[WIDTH * WIDTH];
        double angle = random.nextDouble() * Math.PI * 2.0;
        double cos = Math.cos(angle);
        double sin = Math.sin(angle);
        double major = 2.25 + random.nextDouble() * 0.95;
        double minor = 1.8 + random.nextDouble() * 0.5;
        double notch = 1.35 + random.nextDouble() * 0.50;
        int bend = random.nextBoolean() ? 1 : -1;

        // A rotated, bent ellipse with unequal lobes and an offset inward bite.
        for (int dz = 1 - RADIUS; dz < RADIUS; dz++) {
            for (int dx = 1 - RADIUS; dx < RADIUS; dx++) {
                double u = dx * cos + dz * sin;
                double v = (dz * cos - dx * sin) * bend;
                double t = u / major;
                double q = (v + 0.55 - 1.15 * t * t) / (minor * (1.0 - 0.18 * t));
                if (t * t + q * q > 1.0) continue;
                double nx = u - 0.45;
                double nz = v - 2.3;
                if (nx * nx + nz * nz < notch * notch) continue;
                depths[(dz + RADIUS) * WIDTH + dx + RADIUS] = 1;
            }
        }

        // Only fully surrounded tiles deepen. Adjacent shallow floors therefore
        // contain the lower water layer, while banks contain the upper layer.
        int[] cardinal = {-1, 1, -WIDTH, WIDTH};
        for (int i = 0; i < depths.length; i++) {
            if (depths[i] != 1) continue;
            boolean inner = true;
            for (int step : cardinal) {
                if (depths[i + step] <= 0) {
                    depths[i + step] = -1;
                    inner = false;
                }
            }
            if (inner) depths[i] = 2;
        }
        return depths;
    }

    private static boolean natural(BlockState state) {
        return state.is(Blocks.STONE) || state.is(Blocks.ANDESITE) || state.is(Blocks.DIORITE)
                || state.is(Blocks.GRANITE) || state.is(Blocks.DEEPSLATE) || state.is(Blocks.TUFF)
                || state.is(Blocks.SMOOTH_BASALT) || state.is(Blocks.BASALT) || state.is(Blocks.CALCITE)
                || state.is(Blocks.DIRT) || state.is(Blocks.COARSE_DIRT) || state.is(Blocks.GRASS_BLOCK)
                || state.is(Blocks.GRAVEL) || state.is(Blocks.SNOW_BLOCK)
                || state.is(Blocks.PACKED_ICE) || state.is(Blocks.BLUE_ICE);
    }
}
