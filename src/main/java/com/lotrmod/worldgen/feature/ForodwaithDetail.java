package com.lotrmod.worldgen.feature;

import com.lotrmod.worldgen.forodwaith.ForodwaithBiome;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Small shared helpers for the Forodwaith detail features (the December 2026
 * detail pass): seeded hashing and value noise that depend only on the world
 * seed and world coordinates, so every pattern runs on across chunk borders
 * and is the same whichever chunk decorates first, plus the ground tests the
 * features share.
 */
final class ForodwaithDetail {
    private ForodwaithDetail() {}

    // ── hashing and noise ──────────────────────────────────────────────────

    static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    static long hash(long seed, int x, int z) {
        return mix(seed ^ mix(((long) x << 32) ^ (z & 0xFFFFFFFFL)));
    }

    static long hash(long seed, int x, int y, int z) {
        return mix(hash(seed, x, z) ^ (y * 0x9E3779B97F4A7C15L));
    }

    /** A hash as a double in [0, 1). */
    static double unit(long h) {
        return (h >>> 11) * 0x1.0p-53;
    }

    /** Smooth value noise in [0, 1], cells {@code size} blocks across. */
    static double value(long seed, double x, double z, double size) {
        double gx = x / size, gz = z / size;
        int cx = Mth.floor(gx), cz = Mth.floor(gz);
        double fx = gx - cx, fz = gz - cz;
        fx = fx * fx * (3.0 - 2.0 * fx);
        fz = fz * fz * (3.0 - 2.0 * fz);
        double a = unit(hash(seed, cx, cz));
        double b = unit(hash(seed, cx + 1, cz));
        double c = unit(hash(seed, cx, cz + 1));
        double d = unit(hash(seed, cx + 1, cz + 1));
        return Mth.lerp(fz, Mth.lerp(fx, a, b), Mth.lerp(fx, c, d));
    }

    /** Two octaves of {@link #value}, still in [0, 1]. */
    static double fbm(long seed, double x, double z, double size) {
        return 0.68 * value(seed, x, z, size) + 0.32 * value(seed ^ 0x5DEECE66DL, x + 31.7, z - 17.3, size / 2.6);
    }

    // ── ground ─────────────────────────────────────────────────────────────

    /** The y of the topmost motion-blocking block of a column (snow layers and plants don't count). */
    static int top(WorldGenLevel level, int x, int z) {
        return level.getHeight(Heightmap.Types.OCEAN_FLOOR, x, z) - 1;
    }

    /** Untouched natural ground: soil, snow, gravel, natural stone, mineral rock and glacier ice. */
    static boolean natural(BlockState s) {
        return s.is(Blocks.SNOW_BLOCK) || s.is(BlockTags.DIRT) || s.is(Blocks.GRAVEL)
                || s.is(BlockTags.BASE_STONE_OVERWORLD) || s.is(Blocks.CALCITE) || s.is(Blocks.SMOOTH_BASALT)
                || s.is(Blocks.COBBLED_DEEPSLATE) || s.is(Blocks.PACKED_ICE) || s.is(Blocks.BLUE_ICE)
                || s.is(Blocks.LIGHT_GRAY_TERRACOTTA);
    }

    /** Soil a plant such as a dead bush or dry grass can root in. */
    static boolean soil(BlockState s) {
        return s.is(BlockTags.DIRT);
    }

    /** Open room: air, a snow layer or another replaceable plant, never a fluid or block entity. */
    static boolean free(BlockState s) {
        return (s.isAir() || s.canBeReplaced()) && s.getFluidState().isEmpty() && !s.hasBlockEntity();
    }

    static boolean hasStructure(WorldGenLevel level, int chunkX, int chunkZ) {
        ChunkAccess chunk = level.getChunk(chunkX, chunkZ);
        return !chunk.getAllStarts().isEmpty() || !chunk.getAllReferences().isEmpty();
    }

    static ForodwaithBiome biome(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int y, int z) {
        return ForodwaithBiome.of(level.getBiome(pos.set(x, y, z)));
    }

    static BlockState snow(int layers) {
        return Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, Mth.clamp(layers, 1, 8));
    }

    /**
     * Puts a snow layer of {@code layers} on top of the block at {@code y - 1} if the
     * spot is air (or a thinner snow layer) and the layer can stand there, marking
     * snowy soil under it as {@code freeze_top_layer} does. Only writes where the
     * level allows writing. Returns whether it wrote.
     */
    static boolean settle(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int y, int z, int layers) {
        pos.set(x, y, z);
        if (y >= level.getMaxBuildHeight() || !level.ensureCanWrite(pos)) return false;
        BlockState there = level.getBlockState(pos);
        if (there.is(Blocks.SNOW)) {
            if (there.getValue(SnowLayerBlock.LAYERS) >= layers) return false;
        } else if (!there.isAir()) {
            return false;
        }
        BlockState layer = snow(layers);
        if (!layer.canSurvive(level, pos)) return false;
        level.setBlock(pos, layer, Block.UPDATE_CLIENTS);
        BlockState below = level.getBlockState(pos.set(x, y - 1, z));
        if (below.hasProperty(BlockStateProperties.SNOWY) && !below.getValue(BlockStateProperties.SNOWY)) {
            level.setBlock(pos, below.setValue(BlockStateProperties.SNOWY, true), Block.UPDATE_CLIENTS);
        }
        return true;
    }
}
