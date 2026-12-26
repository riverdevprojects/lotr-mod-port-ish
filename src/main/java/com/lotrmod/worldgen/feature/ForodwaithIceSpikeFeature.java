package com.lotrmod.worldgen.feature;

import com.lotrmod.worldgen.forodwaith.ForodwaithBiome;
import com.mojang.serialization.Codec;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;

/**
 * {@code lotrmod:forodwaith_ice_spike}: big ground ice spikes for
 * {@code lotrmod:forodwaith_glacial_expanse}, in the manner of vanilla's ice
 * spikes but larger: one tall, slightly leaning spire of packed ice 14 to 27
 * blocks high (one in four a giant of 28 to 36), three to five wide at the foot,
 * with a core of blue ice in its lower half, and two to four smaller spikes
 * clustered round it. Each spike's foot is sunk into the ground and skirted down
 * to it, so it stands firmly on uneven ice.
 *
 * <p>The whole cluster is planned before anything is written, and is placed only
 * if every column stands in an ice landscape of Forodwaith, the ground under the
 * main spike is gentle (so none perch on the massifs' crags), and every block it
 * would write is open air or a snow layer the level allows writing to. It may
 * reach a few blocks into the neighbouring chunks, as vanilla's spikes do.
 */
public final class ForodwaithIceSpikeFeature extends Feature<NoneFeatureConfiguration> {
    /** Furthest any block may lie from the cluster's middle, across. */
    private static final int REACH = 8;
    /** Most the ground under the main spike's foot may vary, in blocks. */
    private static final int MAX_RELIEF = 4;
    /** How deep each spike's foot is sunk into the ground. */
    private static final int SINK = 2;
    /** Deepest a skirt is run down to find the ground. */
    private static final int MAX_SKIRT = 6;

    public ForodwaithIceSpikeFeature(Codec<NoneFeatureConfiguration> codec) {
        super(codec);
    }

    @Override
    public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> context) {
        WorldGenLevel level = context.level();
        RandomSource random = context.random();
        BlockPos origin = context.origin();
        int ox = origin.getX(), oz = origin.getZ();

        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int ground = surface(level, pos, ox, oz);
        if (ground == Integer.MIN_VALUE) return false;
        if (ForodwaithBiome.of(level.getBiome(pos.set(ox, ground + 1, oz))) != ForodwaithBiome.GLACIAL_EXPANSE) {
            return false;
        }

        // Gentle ground under the main spike
        int low = ground, high = ground;
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4.0;
            int g = surface(level, pos, ox + (int) Math.round(Math.cos(a) * 4.0), oz + (int) Math.round(Math.sin(a) * 4.0));
            if (g == Integer.MIN_VALUE) return false;
            low = Math.min(low, g);
            high = Math.max(high, g);
        }
        if (high - low > MAX_RELIEF) return false;

        Long2ObjectLinkedOpenHashMap<BlockState> plan = new Long2ObjectLinkedOpenHashMap<>();
        boolean giant = random.nextInt(4) == 0;
        int height = giant ? 28 + random.nextInt(9) : 14 + random.nextInt(14);
        double radius = 1.6 + height * 0.075 + random.nextDouble() * 0.6;
        double lean = random.nextDouble() * Math.PI * 2.0;
        double leanPerBlock = 0.03 + random.nextDouble() * 0.04;
        if (!spike(level, pos, plan, ox, oz, low, height, radius, lean, leanPerBlock, true)) return false;

        int satellites = 2 + random.nextInt(3);
        double angle = random.nextDouble() * Math.PI * 2.0;
        for (int s = 0; s < satellites; s++) {
            angle += 1.6 + random.nextDouble() * 1.4;
            double distance = radius + 1.8 + random.nextDouble() * 2.2;
            int sx = ox + (int) Math.round(Math.cos(angle) * distance);
            int sz = oz + (int) Math.round(Math.sin(angle) * distance);
            int sg = surface(level, pos, sx, sz);
            if (sg == Integer.MIN_VALUE || Math.abs(sg - ground) > MAX_RELIEF) continue;
            int h = 5 + random.nextInt(Math.max(1, height / 2 - 3));
            double r = 1.1 + random.nextDouble() * 0.8;
            // A satellite that doesn't fit is left out; the main spike still stands
            Long2ObjectLinkedOpenHashMap<BlockState> trial = new Long2ObjectLinkedOpenHashMap<>(plan);
            if (spike(level, pos, trial, sx, sz, sg, h, r, angle, 0.05, false)) plan = trial;
        }

        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        for (Long2ObjectMap.Entry<BlockState> e : plan.long2ObjectEntrySet()) {
            long key = e.getLongKey();
            at.set(BlockPos.getX(key), BlockPos.getY(key), BlockPos.getZ(key));
            level.setBlock(at, e.getValue(), Block.UPDATE_CLIENTS);
        }
        return !plan.isEmpty();
    }

    /**
     * Plans one spike standing on {@code foot} at (cx, cz): rings shrinking from
     * {@code radius} to a point at {@code height}, drifting {@code leanPerBlock} a
     * block towards {@code lean}, with skirts down to the ground under its foot.
     * Returns false, leaving the plan as it was meant to be discarded, if any block
     * can't be placed.
     */
    private static boolean spike(WorldGenLevel level, BlockPos.MutableBlockPos pos,
                                 Long2ObjectLinkedOpenHashMap<BlockState> plan, int cx, int cz, int foot,
                                 int height, double radius, double lean, double leanPerBlock, boolean core) {
        BlockState packed = Blocks.PACKED_ICE.defaultBlockState();
        BlockState blue = Blocks.BLUE_ICE.defaultBlockState();
        double lx = Math.cos(lean) * leanPerBlock, lz = Math.sin(lean) * leanPerBlock;
        int r0 = (int) Math.ceil(radius);
        for (int dy = -SINK; dy <= height; dy++) {
            double t = Math.max(0.0, dy) / (double) height;
            double ring = radius * Math.pow(1.0 - t, 0.85);
            if (ring < 0.35) break;
            double sx = cx + 0.5 + lx * Math.max(0, dy), sz = cz + 0.5 + lz * Math.max(0, dy);
            int y = foot + 1 + dy;
            for (int x = (int) Math.floor(sx - r0 - 1); x <= (int) Math.floor(sx + r0 + 1); x++) {
                for (int z = (int) Math.floor(sz - r0 - 1); z <= (int) Math.floor(sz + r0 + 1); z++) {
                    double ddx = x + 0.5 - sx, ddz = z + 0.5 - sz;
                    double d = Math.sqrt(ddx * ddx + ddz * ddz);
                    if (d > ring) continue;
                    BlockState state = core && dy < height / 2 && d < ring * 0.4 ? blue : packed;
                    if (!put(level, pos, plan, x, y, z, state, cx, cz)) return false;
                    // Skirt the foot down to the ground, so no spike floats over a dip
                    if (dy == -SINK) {
                        for (int k = 1; k <= MAX_SKIRT; k++) {
                            BlockState under = level.getBlockState(pos.set(x, y - k, z));
                            if (!under.isAir() && !under.is(Blocks.SNOW)) break;
                            if (!put(level, pos, plan, x, y - k, z, packed, cx, cz)) return false;
                        }
                    }
                }
            }
        }
        return true;
    }

    /** Plans a block if it may be written: in reach, in an ice landscape, and open air, snow or ground. */
    private static boolean put(WorldGenLevel level, BlockPos.MutableBlockPos pos,
                               Long2ObjectLinkedOpenHashMap<BlockState> plan,
                               int x, int y, int z, BlockState state, int cx, int cz) {
        long key = BlockPos.asLong(x, y, z);
        if (plan.containsKey(key)) {
            // A blue core wins over packed ice where two spikes overlap
            if (state.is(Blocks.BLUE_ICE)) plan.put(key, state);
            return true;
        }
        if (Math.abs(x - cx) > REACH || Math.abs(z - cz) > REACH) return false;
        if (y <= level.getMinBuildHeight() || y >= level.getMaxBuildHeight()) return false;
        pos.set(x, y, z);
        BlockState there = level.getBlockState(pos);
        boolean open = there.isAir() || there.is(Blocks.SNOW);
        // The sunk foot may replace the ice sheet's own ground; nothing else is ever replaced
        boolean groundBlock = there.is(Blocks.PACKED_ICE) || there.is(Blocks.BLUE_ICE) || there.is(Blocks.ICE)
                || there.is(Blocks.SNOW_BLOCK) || there.is(BlockTags.BASE_STONE_OVERWORLD);
        if (!open && !groundBlock) return false;
        if (!there.getFluidState().isEmpty()) return false;
        ForodwaithBiome biome = ForodwaithBiome.of(level.getBiome(pos));
        if (biome == null || !biome.isIce()) return false;
        if (!level.ensureCanWrite(pos)) return false;
        if (open || y <= surfaceAt(level, x, z)) plan.put(key, state);
        return true;
    }

    private static int surfaceAt(WorldGenLevel level, int x, int z) {
        return level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
    }

    /** The top solid ground block of a column (under any snow layer), or MIN_VALUE if it is water or no ground. */
    private static int surface(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int z) {
        int y = surfaceAt(level, x, z);
        if (y <= level.getMinBuildHeight() + 2) return Integer.MIN_VALUE;
        BlockState state = level.getBlockState(pos.set(x, y, z));
        if (state.is(Blocks.SNOW)) {
            y--;
            state = level.getBlockState(pos.set(x, y, z));
        }
        if (!state.getFluidState().isEmpty() || !state.isCollisionShapeFullBlock(level, pos)) return Integer.MIN_VALUE;
        return y;
    }
}
