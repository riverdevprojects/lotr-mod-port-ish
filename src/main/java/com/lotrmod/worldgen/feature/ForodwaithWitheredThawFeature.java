package com.lotrmod.worldgen.feature;

import com.lotrmod.block.DaleBlocks;
import com.lotrmod.worldgen.forodwaith.ForodwaithBiome;
import com.mojang.serialization.Codec;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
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
 * {@code lotrmod:forodwaith_withered_thaw} — runs after {@code minecraft:freeze_top_layer}
 * in {@code lotrmod:forodwaith_withered_north} and lifts the fresh snow layer back off
 * the burnt ground, so the dark soil shows with only broken pockets of snow.
 *
 * <p>Per column of the chunk, inside the Withered North only: a top snow layer on
 * charred log or wood always goes (the trees stay black); one on soil, tuff or gravel
 * goes unless a seeded, chunk-independent value noise marks a snow pocket there
 * (roughly a quarter to a third of the ground). Snow on snow blocks, stone or
 * anything else is left alone, as is any ice the freeze made.
 */
public final class ForodwaithWitheredThawFeature extends Feature<NoneFeatureConfiguration> {
    private static final double POCKET = 0.58;

    public ForodwaithWitheredThawFeature(Codec<NoneFeatureConfiguration> codec) {
        super(codec);
    }

    @Override
    public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> context) {
        WorldGenLevel level = context.level();
        ChunkPos chunk = new ChunkPos(context.origin());
        ResourceKey<Biome> biome = ForodwaithBiome.WITHERED_NORTH.key();
        long seed = level.getSeed();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        boolean changed = false;

        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                int x = chunk.getMinBlockX() + dx;
                int z = chunk.getMinBlockZ() + dz;
                int y = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
                if (y - 1 <= level.getMinBuildHeight()) continue;
                if (!level.getBlockState(pos.set(x, y, z)).is(Blocks.SNOW)) continue;

                BlockState below = level.getBlockState(pos.set(x, y - 1, z));
                boolean charred = below.is(DaleBlocks.CHARRED_LOG.get()) || below.is(DaleBlocks.CHARRED_WOOD.get());
                if (!charred) {
                    boolean soil = below.is(BlockTags.DIRT) || below.is(Blocks.TUFF) || below.is(Blocks.GRAVEL);
                    if (!soil || pocket(seed, x, z)) continue;
                }
                if (!level.getBiome(pos.set(x, y, z)).is(biome)) continue;

                level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                if (below.hasProperty(BlockStateProperties.SNOWY) && below.getValue(BlockStateProperties.SNOWY)) {
                    level.setBlock(pos.set(x, y - 1, z), below.setValue(BlockStateProperties.SNOWY, false),
                            Block.UPDATE_CLIENTS);
                }
                changed = true;
            }
        }
        return changed;
    }

    /** Whether this column lies in a snow pocket: two octaves of seeded value noise. */
    private static boolean pocket(long seed, int x, int z) {
        double n = 0.65 * value(seed, x, z, 7) + 0.35 * value(seed ^ 0x5DEECE66DL, x, z, 3);
        return n > POCKET;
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
