package com.lotrmod.worldgen.feature;

import com.lotrmod.block.DaleBlocks;
import com.lotrmod.worldgen.forodwaith.ForodwaithBiome;
import com.mojang.serialization.Codec;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code lotrmod:forodwaith_gnarled_tree}: the great dead trees of the Withered North, as on
 * the concept sheet. Big, black, leafless and twisted, each one planned in full before
 * anything is written:
 *
 * <ul>
 *   <li><b>Trunk</b>: four in five stand on a 2x2 bole 11 to 17 blocks tall that thins to a
 *       single block somewhere past its middle; the rest are 1x1, 8 to 12 tall. The trunk's
 *       line leans one way and twists round a slow helix, kinking as it goes, and every
 *       kink is bridged face to face so the trunk stays one solid piece. Burls bulge from
 *       its sides.</li>
 *   <li><b>Limbs</b>: three to six heavy limbs leave the upper trunk all round, thickened
 *       where they join it, wandering and curling upward toward their tips, forking into
 *       crooked twigs; two or three leaders split the crown at the top. A limb stops at
 *       the first block it can't take.</li>
 *   <li><b>Roots</b>: buttresses two or three blocks high flare from the foot, running out
 *       as roots that follow the ground down and sink into it at their ends.</li>
 *   <li><b>Deadwood</b>: often a fallen trunk lies beside it, and dead bushes stand on the
 *       bare soil round it.</li>
 * </ul>
 *
 * <p>The tree is placed only if its whole trunk fits (free blocks, the Withered North in
 * every block, natural ground under the bole within a block of level). Every block lies
 * within {@value #REACH} blocks of the origin across, so the tree stays inside the chunks a
 * feature may write to, and nothing is written into a fluid, a block entity or a chunk
 * holding a structure. Only free blocks are taken, except that roots and the bole's foot may
 * sink into natural soil, snow or stone. Wood is the mod's charred log and wood; the Withered
 * North's thaw ({@code lotrmod:forodwaith_withered_thaw}) keeps snow off it, so the trees
 * stay black.
 *
 * <pre>{"type": "lotrmod:forodwaith_gnarled_tree", "config": {}}</pre>
 */
public final class ForodwaithGnarledTreeFeature extends Feature<NoneFeatureConfiguration> {
    /** Furthest any block may lie from the origin, across. Well inside a feature's 16-block margin. */
    private static final int REACH = 9;
    /** Highest any block may lie above the origin. */
    private static final int MAX_RISE = 28;
    private static final double TAU = Math.PI * 2.0;

    public ForodwaithGnarledTreeFeature(Codec<NoneFeatureConfiguration> codec) {
        super(codec);
    }

    @Override
    public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> context) {
        WorldGenLevel level = context.level();
        RandomSource r = context.random();
        BlockPos origin = context.origin();
        ResourceKey<Biome> biome = ForodwaithBiome.WITHERED_NORTH.key();

        if (origin.getY() <= level.getMinBuildHeight() + 4
                || origin.getY() + MAX_RISE + 2 >= level.getMaxBuildHeight()) return false;
        if (!level.getBiome(origin).is(biome)) return false;
        if (ForodwaithDetail.hasStructure(level, origin.getX() >> 4, origin.getZ() >> 4)) return false;

        Plan p = new Plan(level, origin, biome);
        boolean big = r.nextInt(5) != 0;
        int size = big ? 2 : 1;

        // Natural ground under every column of the bole, within a block of level
        for (int i = 0; i < size; i++) {
            for (int j = 0; j < size; j++) {
                int g = ForodwaithDetail.top(level, p.ox + i, p.oz + j);
                if (Math.abs(g - (p.oy - 1)) > 1) return false;
                if (!ForodwaithDetail.natural(p.world(p.ox + i, g, p.oz + j))) return false;
                if (!p.world(p.ox + i, g + 1, p.oz + j).getFluidState().isEmpty()) return false;
                // Fill a dip under the bole so it never stands on air
                if (g < p.oy - 1 && !p.sink(p.ox + i, p.oy - 1, p.oz + j, p.log(Direction.Axis.Y))) return false;
            }
        }
        // Gentle ground round it, so the roots have somewhere to go
        for (Direction d : Direction.Plane.HORIZONTAL) {
            int g = ForodwaithDetail.top(level, p.ox + 3 * d.getStepX(), p.oz + 3 * d.getStepZ());
            if (Math.abs(g - (p.oy - 1)) > 3) return false;
        }

        List<int[]> spine = trunk(p, r, big);
        if (spine == null) return false;
        int h = spine.size();

        // Heavy limbs round the upper trunk
        int limbs = big ? 4 + r.nextInt(3) : 3 + r.nextInt(2);
        double a = r.nextDouble() * TAU;
        for (int i = 0; i < limbs; i++) {
            a += TAU / limbs + (r.nextDouble() - 0.5) * 0.9;
            int at = Mth.clamp((int) (h * (0.4 + 0.5 * (i + r.nextDouble()) / limbs)), 2, h - 1);
            double climb = r.nextInt(4) == 0 ? -0.2 : 0.2 + r.nextDouble() * 0.45;
            int length = big ? 5 + r.nextInt(4) : 3 + r.nextInt(3);
            limb(p, r, spine.get(at), a, length, climb, big ? 2 : 1, big ? 2 : 1);
        }
        // The crown splits into leaders
        int leaders = 2 + r.nextInt(2);
        double la = r.nextDouble() * TAU;
        for (int i = 0; i < leaders; i++) {
            la += TAU / leaders + (r.nextDouble() - 0.5) * 0.8;
            limb(p, r, spine.get(h - 1), la, 3 + r.nextInt(3), 0.8 + r.nextDouble() * 0.6, 1, 0);
        }

        burls(p, r, spine, big ? 2 + r.nextInt(3) : 1 + r.nextInt(2));
        roots(p, r, big);
        if (r.nextInt(5) < 2) fallen(p, r);
        deadBushes(p, r);
        return p.write();
    }

    // ── trunk ──────────────────────────────────────────────────────────────

    /**
     * Lays the trunk out level by level along a leaning helix; returns its core block
     * at each height, or null (and the tree is abandoned) if any of it can't be placed.
     */
    private static List<int[]> trunk(Plan p, RandomSource r, boolean big) {
        int h = big ? 11 + r.nextInt(7) : 8 + r.nextInt(5);
        int thickTo = big ? (int) (h * (0.45 + 0.2 * r.nextDouble())) : 0;
        double leanA = r.nextDouble() * TAU;
        double leanM = 0.08 + 0.16 * r.nextDouble();
        double twist = 0.5 + 0.8 * r.nextDouble();
        double freq = 0.3 + 0.25 * r.nextDouble();
        double phase = r.nextDouble() * TAU;
        double cx0 = big ? p.ox + 1.0 : p.ox + 0.5;
        double cz0 = big ? p.oz + 1.0 : p.oz + 0.5;
        double cx = cx0, cz = cz0;
        BlockState log = p.log(Direction.Axis.Y);

        List<int[]> spine = new ArrayList<>(h);
        int px = Integer.MIN_VALUE, pz = 0;
        for (int dy = 0; dy < h; dy++) {
            int y = p.oy + dy;
            if (dy >= 2) {
                double t = dy - 1;
                double tx = cx0 + Math.cos(leanA) * leanM * t + twist * (Math.sin(t * freq + phase) - Math.sin(phase));
                double tz = cz0 + Math.sin(leanA) * leanM * t + 0.8 * twist * (Math.cos(t * freq + phase) - Math.cos(phase));
                // At most most of a block sideways per level, so each level overlaps the last
                cx += Mth.clamp(tx - cx, -0.85, 0.85);
                cz += Mth.clamp(tz - cz, -0.85, 0.85);
            }
            if (big && dy < thickTo) {
                int x0 = Mth.floor(cx - 0.5), z0 = Mth.floor(cz - 0.5);
                for (int i = 0; i < 2; i++) {
                    for (int j = 0; j < 2; j++) {
                        // The foot may sit a block into a rise of the ground
                        boolean ok = dy == 0 ? p.sink(x0 + i, y, z0 + j, log) : p.trunk(x0 + i, y, z0 + j, log);
                        if (!ok) return null;
                    }
                }
                // floor(c) is always one of the 2x2, so a thin level above overlaps this one
                px = Mth.floor(cx);
                pz = Mth.floor(cz);
                spine.add(new int[]{x0 + (dy & 1), y, z0 + ((dy >> 1) & 1)});
                continue;
            }
            int nx = Mth.floor(cx), nz = Mth.floor(cz);
            if (px != Integer.MIN_VALUE && (nx != px || nz != pz)) {
                // A kink: keep the block above the last one, and bridge a diagonal step
                if (!p.trunk(px, y, pz, p.wood(nx != px ? Direction.Axis.X : Direction.Axis.Z))) return null;
                if (nx != px && nz != pz && !p.trunk(nx, y, pz, p.wood(Direction.Axis.X))) return null;
            }
            if (!(dy == 0 ? p.sink(nx, y, nz, log) : p.trunk(nx, y, nz, log))) return null;
            px = nx;
            pz = nz;
            spine.add(new int[]{nx, y, nz});
        }
        // Sometimes the top is snapped off in a splintered spike
        if (r.nextInt(3) == 0) {
            int[] top = spine.get(spine.size() - 1);
            for (int k = 1; k <= 1 + r.nextInt(2); k++) {
                if (!p.add(top[0], top[1] + k, top[2], log)) break;
            }
        }
        return spine;
    }

    // ── limbs ──────────────────────────────────────────────────────────────

    /**
     * A limb from {@code from}: walks {@code length} steps along a wandering heading,
     * climbing more steeply toward its tip, joined face to face throughout. Its first
     * {@code thick} steps get a second block under them, and it may fork into twigs.
     */
    private static void limb(Plan p, RandomSource r, int[] from, double angle, int length, double climb,
                             int forks, int thick) {
        double fx = from[0] + 0.5, fy = from[1] + 0.5, fz = from[2] + 0.5;
        int[] cur = from.clone();
        for (int i = 0; i < length; i++) {
            angle += (r.nextDouble() - 0.5) * 0.7;
            fx += Math.cos(angle);
            fz += Math.sin(angle);
            fy += climb + (r.nextDouble() - 0.5) * 0.35;
            climb += 0.12;
            if (!moveTo(p, cur, Mth.floor(fx), Mth.floor(fy), Mth.floor(fz))) return;
            if (i < thick) p.add(cur[0], cur[1] - 1, cur[2], p.wood(Direction.Axis.Y));
            if (forks > 0 && i >= 1 && i < length - 1 && r.nextInt(3) == 0) {
                forks--;
                double turn = (r.nextBoolean() ? 1 : -1) * (0.6 + r.nextDouble() * 0.6);
                limb(p, r, cur, angle + turn, Math.max(2, (length - i) * 2 / 3), climb + 0.3, 0, 0);
            }
        }
        // Curl the tip upward, sometimes with a crooked twig beside it
        int curl = r.nextInt(3);
        for (int k = 0; k < curl; k++) {
            if (!p.add(cur[0], cur[1] + 1, cur[2], p.wood(Direction.Axis.Y))) break;
            cur[1]++;
        }
        if (r.nextInt(4) == 0) {
            Direction d = Direction.Plane.HORIZONTAL.getRandomDirection(r);
            if (p.add(cur[0] + d.getStepX(), cur[1], cur[2] + d.getStepZ(), p.wood(d.getAxis()))) {
                p.add(cur[0] + d.getStepX(), cur[1] + 1, cur[2] + d.getStepZ(), p.wood(Direction.Axis.Y));
            }
        }
    }

    private static boolean moveTo(Plan p, int[] cur, int nx, int ny, int nz) {
        while (cur[0] != nx) {
            cur[0] += Integer.signum(nx - cur[0]);
            if (!p.add(cur[0], cur[1], cur[2], p.wood(Direction.Axis.X))) return false;
        }
        while (cur[2] != nz) {
            cur[2] += Integer.signum(nz - cur[2]);
            if (!p.add(cur[0], cur[1], cur[2], p.wood(Direction.Axis.Z))) return false;
        }
        while (cur[1] != ny) {
            cur[1] += Integer.signum(ny - cur[1]);
            if (cur[1] < p.oy + 2) return false;
            if (!p.add(cur[0], cur[1], cur[2], p.wood(Direction.Axis.Y))) return false;
        }
        return true;
    }

    private static void burls(Plan p, RandomSource r, List<int[]> spine, int count) {
        for (int i = 0; i < count; i++) {
            int[] at = spine.get(1 + r.nextInt(Math.max(1, spine.size() - 2)));
            Direction d = Direction.Plane.HORIZONTAL.getRandomDirection(r);
            int x = at[0] + d.getStepX(), z = at[2] + d.getStepZ();
            // Step out once more if this side is still inside a thick bole
            if (p.has(x, at[1], z)) {
                x += d.getStepX();
                z += d.getStepZ();
            }
            p.add(x, at[1], z, p.wood(d.getAxis()));
        }
    }

    // ── roots ──────────────────────────────────────────────────────────────

    /** Buttresses at the foot running out into roots that follow the ground and sink into it. */
    private static void roots(Plan p, RandomSource r, boolean big) {
        int roots = big ? 4 + r.nextInt(3) : 3 + r.nextInt(2);
        double a = r.nextDouble() * TAU;
        double cx = big ? p.ox + 1.0 : p.ox + 0.5;
        double cz = big ? p.oz + 1.0 : p.oz + 0.5;
        for (int k = 0; k < roots; k++) {
            a += TAU / roots + (r.nextDouble() - 0.5) * 0.7;
            double ra = a;
            double start = big ? 1.4 : 0.9;
            double fx = cx + Math.cos(ra) * start, fz = cz + Math.sin(ra) * start;
            int length = big ? 3 + r.nextInt(4) : 2 + r.nextInt(3);
            int px = Integer.MIN_VALUE, pz = 0, prevTop = 0;
            for (int s = 0; s < length; s++) {
                int x = Mth.floor(fx), z = Mth.floor(fz);
                if (px != Integer.MIN_VALUE && x != px && z != pz) {
                    // Bridge a diagonal step at the higher of the two levels
                    int g = ForodwaithDetail.top(p.level, x, pz);
                    if (Math.abs(g - (p.oy - 1)) > 3) break;
                    p.add(x, Math.max(g + 1, prevTop), pz, p.wood(Direction.Axis.X));
                }
                int g = ForodwaithDetail.top(p.level, x, z);
                if (Math.abs(g - (p.oy - 1)) > 3) break;
                Direction.Axis axis = Math.abs(Math.cos(ra)) > Math.abs(Math.sin(ra)) ? Direction.Axis.X : Direction.Axis.Z;
                int buttress = s == 0 ? (big ? 2 + r.nextInt(2) : 1) : s == 1 && big ? 1 : 0;
                int rootTop;
                if (s >= length - 1 || (s >= 2 && r.nextBoolean())) {
                    // The tail sinks into the ground
                    if (!p.sink(x, g, z, p.wood(axis))) break;
                    rootTop = g;
                } else {
                    if (!p.add(x, g + 1, z, p.wood(axis))) break;
                    rootTop = g + 1;
                    for (int b = 1; b <= buttress; b++) {
                        if (!p.add(x, g + 1 + b, z, p.wood(Direction.Axis.Y))) break;
                        rootTop = g + 1 + b;
                    }
                }
                // Stepping down the slope: stack the root up to the last one's level so they stay joined
                if (px != Integer.MIN_VALUE) {
                    for (int y = rootTop + 1; y <= prevTop; y++) p.add(x, y, z, p.wood(Direction.Axis.Y));
                }
                px = x;
                pz = z;
                prevTop = rootTop;
                fx += Math.cos(ra);
                fz += Math.sin(ra);
                ra += (r.nextDouble() - 0.5) * 0.5;
            }
        }
    }

    // ── deadwood ───────────────────────────────────────────────────────────

    /** A fallen trunk lying over level ground a few blocks off, broken where the ground drops away. */
    private static void fallen(Plan p, RandomSource r) {
        Direction d = Direction.Plane.HORIZONTAL.getRandomDirection(r);
        Direction side = d.getClockWise();
        int offset = r.nextInt(3) - 1;
        int gap = 3 + r.nextInt(2);
        int length = 4 + r.nextInt(4);
        int y = Integer.MIN_VALUE;
        List<int[]> cells = new ArrayList<>();
        for (int l = 0; l < length; l++) {
            int x = p.ox + d.getStepX() * (gap + l) + side.getStepX() * offset;
            int z = p.oz + d.getStepZ() * (gap + l) + side.getStepZ() * offset;
            int g = ForodwaithDetail.top(p.level, x, z);
            if (y == Integer.MIN_VALUE) y = g + 1;
            if (g + 1 != y || !ForodwaithDetail.natural(p.world(x, g, z))) break;
            cells.add(new int[]{x, z});
        }
        if (cells.size() < 3) return;
        BlockState log = DaleBlocks.CHARRED_LOG.get().defaultBlockState().setValue(RotatedPillarBlock.AXIS, d.getAxis());
        for (int[] c : cells) {
            if (!p.add(c[0], y, c[1], log)) return;
        }
    }

    private static void deadBushes(Plan p, RandomSource r) {
        int bushes = r.nextInt(4);
        for (int i = 0; i < bushes * 3 && bushes > 0; i++) {
            int x = p.ox + r.nextInt(11) - 5;
            int z = p.oz + r.nextInt(11) - 5;
            int g = ForodwaithDetail.top(p.level, x, z);
            if (p.has(x, g + 1, z) || p.has(x, g, z)) continue;
            if (!ForodwaithDetail.soil(p.world(x, g, z)) || !p.world(x, g + 1, z).isAir()) continue;
            if (p.add(x, g + 1, z, Blocks.DEAD_BUSH.defaultBlockState())) bushes--;
        }
    }

    // ── planning ───────────────────────────────────────────────────────────

    /** Every block of one tree, checked as it is planned and written only once the trunk is whole. */
    private static final class Plan {
        final WorldGenLevel level;
        final ResourceKey<Biome> biome;
        final int ox, oy, oz;
        final Long2ObjectLinkedOpenHashMap<BlockState> blocks = new Long2ObjectLinkedOpenHashMap<>();
        final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        final BlockState log = DaleBlocks.CHARRED_LOG.get().defaultBlockState();
        final BlockState wood = DaleBlocks.CHARRED_WOOD.get().defaultBlockState();

        Plan(WorldGenLevel level, BlockPos origin, ResourceKey<Biome> biome) {
            this.level = level;
            this.biome = biome;
            this.ox = origin.getX();
            this.oy = origin.getY();
            this.oz = origin.getZ();
        }

        BlockState log(Direction.Axis axis) {
            return log.setValue(RotatedPillarBlock.AXIS, axis);
        }

        BlockState wood(Direction.Axis axis) {
            return wood.setValue(RotatedPillarBlock.AXIS, axis);
        }

        private boolean inBounds(int x, int y, int z) {
            return Math.abs(x - ox) <= REACH && Math.abs(z - oz) <= REACH && y >= oy - 4 && y <= oy + MAX_RISE;
        }

        /** Plans a block into free room; true if it is (now) part of this tree. */
        boolean add(int x, int y, int z, BlockState state) {
            long key = BlockPos.asLong(x, y, z);
            if (blocks.containsKey(key)) return true;
            if (!inBounds(x, y, z)) return false;
            pos.set(x, y, z);
            if (!ForodwaithDetail.free(level.getBlockState(pos)) || !level.ensureCanWrite(pos)) return false;
            if (!level.getBiome(pos).is(biome)) return false;
            blocks.put(key, state);
            return true;
        }

        /** As {@link #add}, but the trunk always replaces what it plans over (only free blocks qualify). */
        boolean trunk(int x, int y, int z, BlockState state) {
            long key = BlockPos.asLong(x, y, z);
            if (blocks.containsKey(key)) {
                blocks.put(key, state);
                return true;
            }
            return add(x, y, z, state);
        }

        /** Plans a block into free room or into natural ground (soil, snow, stone): a sunk root. */
        boolean sink(int x, int y, int z, BlockState state) {
            long key = BlockPos.asLong(x, y, z);
            if (blocks.containsKey(key)) return true;
            if (!inBounds(x, y, z)) return false;
            pos.set(x, y, z);
            BlockState there = level.getBlockState(pos);
            if (!ForodwaithDetail.free(there) && !(ForodwaithDetail.natural(there) && there.getFluidState().isEmpty())) {
                return false;
            }
            if (!level.ensureCanWrite(pos) || !level.getBiome(pos).is(biome)) return false;
            blocks.put(key, state);
            return true;
        }

        boolean has(int x, int y, int z) {
            return blocks.containsKey(BlockPos.asLong(x, y, z));
        }

        BlockState world(int x, int y, int z) {
            return level.getBlockState(pos.set(x, y, z));
        }

        boolean write() {
            BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
            for (Long2ObjectMap.Entry<BlockState> e : blocks.long2ObjectEntrySet()) {
                long key = e.getLongKey();
                at.set(BlockPos.getX(key), BlockPos.getY(key), BlockPos.getZ(key));
                level.setBlock(at, e.getValue(), Block.UPDATE_CLIENTS);
            }
            return !blocks.isEmpty();
        }
    }
}
