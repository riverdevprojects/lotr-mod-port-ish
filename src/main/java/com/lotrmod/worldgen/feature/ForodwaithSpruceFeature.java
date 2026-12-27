package com.lotrmod.worldgen.feature;

import com.mojang.serialization.Codec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * {@code lotrmod:forodwaith_spruce}: the snow-laden spruce of the Northern Taiga (December
 * 2026 detail pass), in place of vanilla's {@code trees_taiga} there. Every tree is one of
 * five builds, so a stand reads as a forest of differing trees rather than one tree repeated:
 *
 * <ul>
 *   <li><b>spire</b> (40%): tall and slim, 12 to 19 high, narrow whorls alternating
 *       wider and tighter all the way up, a bare trunk foot of two to four;</li>
 *   <li><b>tiered</b> (27%): 10 to 15 high with broad stepped tiers, each wide at its
 *       foot and drawn in at its head, the ledges that catch the snow;</li>
 *   <li><b>giant</b> (13%): a 2x2 trunk 19 to 26 high with root flares, a long bare
 *       bole with broken branch stubs, then four-wide tiers to a slim top;</li>
 *   <li><b>young</b> (12%): 4 to 7 high, a small cone from near the ground;</li>
 *   <li><b>snag</b> (8%): a dead spruce, 5 to 11 of bare trunk broken off at the top,
 *       with a few branch stubs and no needles.</li>
 * </ul>
 *
 * <p>Each crown leans its fuller side away from a wind direction of its own, and its whorl
 * phase, foot height and edge trimming come from its own random, so no two are alike.
 * After the tree is written a snow layer is laid on the top of every column it covers, so
 * every tier carries its snow whichever chunk freezes first.
 *
 * <p><b>Safety.</b> The tree stands on soil or snow with its trunk's foot surveyed; every
 * log position must be writable and free (air, leaves or a plant) or the whole tree is
 * dropped; a leaf that can't go in is left out before leaf distances are worked out, so no
 * leaf is placed that would decay. The widest crown reaches five blocks from the trunk.
 */
public final class ForodwaithSpruceFeature extends Feature<NoneFeatureConfiguration> {

    private enum Build { SPIRE, TIERED, GIANT, YOUNG, SNAG }

    public ForodwaithSpruceFeature(Codec<NoneFeatureConfiguration> codec) {
        super(codec);
    }

    @Override
    public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> context) {
        WorldGenLevel level = context.level();
        RandomSource r = context.random();
        BlockPos origin = context.origin();

        double roll = r.nextDouble();
        Build build = roll < 0.40 ? Build.SPIRE : roll < 0.67 ? Build.TIERED : roll < 0.80 ? Build.GIANT
                : roll < 0.92 ? Build.YOUNG : Build.SNAG;

        Plan plan = new Plan(level);
        int size = build == Build.GIANT ? 2 : 1;
        // The trunk's foot: the highest ground under its columns, filled down where lower
        int base = Integer.MIN_VALUE;
        int[] floors = new int[size * size];
        for (int i = 0; i < size * size; i++) {
            int x = origin.getX() + i % size, z = origin.getZ() + i / size;
            int g = ForodwaithDetail.top(level, x, z);
            BlockState ground = level.getBlockState(new BlockPos(x, g, z));
            if (!ground.is(BlockTags.DIRT) && !ground.is(Blocks.SNOW_BLOCK)) return false;
            floors[i] = g + 1;
            base = Math.max(base, g + 1);
        }
        for (int i = 0; i < size * size; i++) {
            if (base - floors[i] > 2) return false;
        }
        if (base + 34 >= level.getMaxBuildHeight()) return false;

        BlockState log = Blocks.SPRUCE_LOG.defaultBlockState();
        double windAngle = r.nextDouble() * Math.PI * 2.0;
        double wx = Math.cos(windAngle), wz = Math.sin(windAngle);
        double cx = origin.getX() + (size - 1) * 0.5, cz = origin.getZ() + (size - 1) * 0.5;

        int height;
        int crownFoot;
        switch (build) {
            case SPIRE -> { height = 12 + r.nextInt(8); crownFoot = 2 + r.nextInt(3); }
            case TIERED -> { height = 10 + r.nextInt(6); crownFoot = 2 + r.nextInt(2); }
            case GIANT -> { height = 19 + r.nextInt(8); crownFoot = 6 + r.nextInt(4); }
            case YOUNG -> { height = 4 + r.nextInt(4); crownFoot = 1; }
            default -> { height = 5 + r.nextInt(7); crownFoot = height; }
        }
        int top = base + height - 1;

        // Trunk, filled down to each column's own ground
        for (int i = 0; i < size * size; i++) {
            int x = origin.getX() + i % size, z = origin.getZ() + i / size;
            int columnTop = build == Build.SNAG && i > 0 ? top - 1 - r.nextInt(3) : top;
            for (int y = floors[i]; y <= columnTop; y++) plan.log(x, y, z, log);
        }

        if (build == Build.GIANT) {
            // Root flares, one or two high, on the ground beside the trunk
            int[][] flares = {{-1, 0}, {2, 1}, {1, -1}, {0, 2}, {-1, 1}, {2, 0}, {0, -1}, {1, 2}};
            for (int[] f : flares) {
                if (r.nextInt(3) == 0) continue;
                int x = origin.getX() + f[0], z = origin.getZ() + f[1];
                int g = ForodwaithDetail.top(level, x, z);
                if (g + 1 > base || base - (g + 1) > 2) continue;
                if (!ForodwaithDetail.natural(level.getBlockState(new BlockPos(x, g, z)))) continue;
                int h = r.nextInt(3) == 0 ? 2 : 1;
                for (int y = g + 1; y <= g + h; y++) plan.optionalLog(x, y, z, log);
            }
        }

        if (build == Build.GIANT || build == Build.SNAG || build == Build.SPIRE && r.nextBoolean()) {
            // Broken branch stubs on the bare bole
            int stubs = build == Build.SPIRE ? 1 : 2 + r.nextInt(3);
            int from = base + 2, to = build == Build.SNAG ? top - 1 : base + crownFoot - 1;
            for (int k = 0; k < stubs && to > from; k++) {
                Direction d = Direction.Plane.HORIZONTAL.getRandomDirection(r);
                int y = from + r.nextInt(to - from);
                int sx = origin.getX() + (d.getStepX() > 0 ? size : d.getStepX() < 0 ? -1 : r.nextInt(size));
                int sz = origin.getZ() + (d.getStepZ() > 0 ? size : d.getStepZ() < 0 ? -1 : r.nextInt(size));
                plan.optionalLog(sx, y, sz, log.setValue(RotatedPillarBlock.AXIS, d.getAxis()));
            }
        }

        if (build != Build.SNAG) {
            int phase = r.nextInt(4);
            int maxR = switch (build) {
                case SPIRE -> 2;
                case TIERED -> 3;
                case GIANT -> 4;
                default -> 2;
            };
            // Leader above the trunk top
            plan.leaf((int) Math.floor(cx), top + 1, (int) Math.floor(cz));
            if (build == Build.SPIRE || build == Build.GIANT || r.nextBoolean()) {
                plan.leaf((int) Math.floor(cx), top + 2, (int) Math.floor(cz));
            }
            for (int y = base + crownFoot; y <= top; y++) {
                int d = top - y;
                double rad = switch (build) {
                    case SPIRE -> {
                        double base0 = Math.min(maxR, 0.75 + d * 0.30);
                        yield (d + phase) % 2 == 1 ? Math.max(0.9, base0 - 1.0) : base0;
                    }
                    case TIERED -> {
                        double reach = Math.min(maxR, 1.0 + d * 0.30);
                        int p = (d + phase) % 3;
                        yield Math.max(0.9, reach - (2 - p) * 0.85);
                    }
                    case GIANT -> {
                        double reach = Math.min(maxR, 1.0 + d * 0.26);
                        int p = (d + phase) % 4;
                        yield Math.max(1.0, reach - (3 - p) * 0.8);
                    }
                    default -> Math.min(maxR, 0.9 + d * 0.45);
                };
                if (d == 0) rad = 0.9;
                // Fuller on the lee side
                double ox = rad >= 2 ? -wx * 0.45 : 0, oz = rad >= 2 ? -wz * 0.45 : 0;
                int span = (int) Math.ceil(rad + 1.0);
                for (int dx = -span; dx <= span + size - 1; dx++) {
                    for (int dz = -span; dz <= span + size - 1; dz++) {
                        int x = origin.getX() + dx, z = origin.getZ() + dz;
                        double ex = x - cx - ox, ez = z - cz - oz;
                        // Distance from the trunk's edge, so a 2x2 trunk is ringed evenly
                        double ax = Math.max(0, Math.abs(ex) - (size - 1) * 0.5);
                        double az = Math.max(0, Math.abs(ez) - (size - 1) * 0.5);
                        double dist = Math.sqrt(ax * ax + az * az);
                        if (dist > rad + 0.35) continue;
                        if (dist > rad - 0.65 && r.nextFloat() < 0.22) continue;
                        plan.leaf(x, y, z);
                    }
                }
            }
        }

        return plan.commit(Blocks.SPRUCE_LEAVES.defaultBlockState());
    }

    private static final class Plan {
        final WorldGenLevel level;
        final Map<BlockPos, BlockState> logs = new LinkedHashMap<>();
        final Set<BlockPos> optionalLogs = new LinkedHashSet<>();
        final Set<BlockPos> leaves = new LinkedHashSet<>();
        final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        Plan(WorldGenLevel level) {
            this.level = level;
        }

        void log(int x, int y, int z, BlockState state) {
            BlockPos at = new BlockPos(x, y, z);
            logs.put(at, state);
            optionalLogs.remove(at);
            leaves.remove(at);
        }

        /** A log that is left out, rather than dropping the tree, if it has no room. */
        void optionalLog(int x, int y, int z, BlockState state) {
            BlockPos at = new BlockPos(x, y, z);
            if (logs.containsKey(at)) return;
            logs.put(at, state);
            optionalLogs.add(at);
            leaves.remove(at);
        }

        void leaf(int x, int y, int z) {
            BlockPos at = new BlockPos(x, y, z);
            if (!logs.containsKey(at)) leaves.add(at);
        }

        boolean commit(BlockState leafState) {
            TreeBlocks tree = new TreeBlocks();
            Map<Long, Integer> tops = new HashMap<>();
            for (Map.Entry<BlockPos, BlockState> e : logs.entrySet()) {
                BlockPos at = e.getKey();
                boolean ok = level.ensureCanWrite(at) && at.getY() < level.getMaxBuildHeight()
                        && TreeBlocks.roomForLog(level.getBlockState(at));
                if (!ok) {
                    if (optionalLogs.contains(at)) continue;
                    return false;
                }
                tree.log(at, e.getValue());
                tops.merge(columnKey(at), at.getY(), Math::max);
            }
            for (BlockPos at : leaves) {
                if (at.getY() >= level.getMaxBuildHeight() || !level.ensureCanWrite(at)) continue;
                if (!TreeBlocks.roomForLeaf(level.getBlockState(at))) continue;
                tree.leaf(at);
                tops.merge(columnKey(at), at.getY(), Math::max);
            }
            // Every position was checked above; leaves cut off from the wood are left out
            tree.place(level, leafState, true);
            for (Map.Entry<Long, Integer> e : tops.entrySet()) {
                int x = (int) (e.getKey() >> 32), z = (int) (long) e.getKey();
                ForodwaithDetail.settle(level, pos, x, e.getValue() + 1, z, 1);
            }
            return true;
        }

        private static long columnKey(BlockPos at) {
            return ((long) at.getX() << 32) | (at.getZ() & 0xFFFFFFFFL);
        }
    }
}
