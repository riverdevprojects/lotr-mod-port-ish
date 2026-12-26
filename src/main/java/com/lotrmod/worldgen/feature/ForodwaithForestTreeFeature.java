package com.lotrmod.worldgen.feature;

import com.lotrmod.block.DaleBlocks;
import com.lotrmod.worldgen.forodwaith.ForodwaithBiome;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.FeatureConfiguration;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code lotrmod:forodwaith_forest_tree} — the haunted wood of Forodwaith.
 *
 * <ul>
 *   <li>{@code withered}: leafless burnt trees of charred log and wood for
 *       {@code lotrmod:forodwaith_withered_north} — crooked snags, bare pole
 *       spires with snapped stubs, forked trunks, and stumps with a fallen log.</li>
 * </ul>
 *
 * <p>The Frosthaunted Forest's pale golden-crowned kind was cut after playtest feedback.
 *
 * <p>Each tree is planned in full first: the trunk must stand on solid ground with
 * solid ground under that, on a gentle slope, and every block of the trunk must be
 * free and inside the kind's own biome, or nothing is placed. Boughs stop where they
 * would run into anything, leave the biome, or reach more than {@link #REACH} blocks
 * from the trunk. Only free (replaceable, dry) blocks are ever written.
 *
 * <pre>{"type": "lotrmod:forodwaith_forest_tree", "config": {"kind": "withered"}}</pre>
 */
public final class ForodwaithForestTreeFeature extends Feature<ForodwaithForestTreeFeature.Config> {
    /** Furthest any block may lie from the trunk base, across. */
    private static final int REACH = 6;
    /** Highest any block may lie above the trunk base. */
    private static final int MAX_RISE = 18;
    /** Most the ground may differ from the trunk base two blocks out. */
    private static final int MAX_SLOPE = 2;
    private static final double TAU = Math.PI * 2.0;

    public enum Kind implements StringRepresentable {
        WITHERED("withered", ForodwaithBiome.WITHERED_NORTH);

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

    public ForodwaithForestTreeFeature(Codec<Config> codec) {
        super(codec);
    }

    @Override
    public boolean place(FeaturePlaceContext<Config> context) {
        WorldGenLevel level = context.level();
        RandomSource random = context.random();
        Kind kind = context.config().kind();
        BlockPos origin = context.origin();
        ResourceKey<Biome> biome = kind.biome.key();

        if (origin.getY() <= level.getMinBuildHeight() + 2
                || origin.getY() + MAX_RISE + 2 >= level.getMaxBuildHeight()) return false;
        if (!level.getBiome(origin).is(biome)) return false;

        // Leave any structure's chunk to the structure, as the Frostfire pools do.
        ChunkPos chunk = new ChunkPos(origin);
        ChunkAccess terrain = level.getChunk(chunk.x, chunk.z);
        if (!terrain.getAllStarts().isEmpty() || !terrain.getAllReferences().isEmpty()) return false;

        if (!grounded(level, origin) || !gentle(level, origin)) return false;

        Plan plan = new Plan(level, origin, biome);
        return withered(plan, random) && plan.write();
    }

    // ── the Withered North ──────────────────────────────────────────────────

    private static boolean withered(Plan p, RandomSource r) {
        Wood w = new Wood(DaleBlocks.CHARRED_LOG.get().defaultBlockState(),
                DaleBlocks.CHARRED_WOOD.get().defaultBlockState());
        Direction lean = Direction.Plane.HORIZONTAL.getRandomDirection(r);
        int roll = r.nextInt(20);

        if (roll < 4) {
            // A burnt-out stump, sometimes with its trunk lying beside it
            List<int[]> t = trunk(p, r, w, 1 + r.nextInt(3), 0, lean, true);
            if (t == null) return false;
            if (r.nextBoolean()) fallen(p, w, lean, 2, 3 + r.nextInt(3));
        } else if (roll < 8) {
            // A tall bare pole with snapped-off stubs
            int h = 8 + r.nextInt(6);
            List<int[]> t = trunk(p, r, w, h, r.nextInt(2), lean, true);
            if (t == null) return false;
            int stubs = 2 + r.nextInt(3);
            double a = r.nextDouble() * TAU;
            for (int s = 0; s < stubs; s++) {
                a += 1.6 + r.nextDouble() * 1.4;
                int[] at = t.get(h / 3 + r.nextInt(h - h / 3 - 1));
                bough(p, r, w, at, a, 1 + r.nextInt(2), 0.15, 0.2, 0, r.nextInt(3) == 0);
            }
        } else if (roll < 11) {
            // A short trunk split into two burnt leaders
            int h = 3 + r.nextInt(3);
            List<int[]> t = trunk(p, r, w, h, 0, lean, true);
            if (t == null) return false;
            int[] top = t.get(t.size() - 1);
            double a = r.nextDouble() * TAU;
            bough(p, r, w, top, a, 4 + r.nextInt(3), 1.1 + r.nextDouble() * 0.5, 0.35, 1, r.nextBoolean());
            bough(p, r, w, top, a + Math.PI + (r.nextDouble() - 0.5) * 0.9, 3 + r.nextInt(3),
                    1.0 + r.nextDouble() * 0.5, 0.35, 1, r.nextBoolean());
        } else {
            // A crooked snag with a few climbing boughs
            int h = 5 + r.nextInt(5);
            List<int[]> t = trunk(p, r, w, h, r.nextInt(3), lean, r.nextBoolean());
            if (t == null) return false;
            int boughs = 2 + r.nextInt(3);
            double a = r.nextDouble() * TAU;
            for (int b = 0; b < boughs; b++) {
                a += TAU / boughs + (r.nextDouble() - 0.5) * 1.2;
                int[] at = t.get(h / 2 + r.nextInt(h - h / 2));
                bough(p, r, w, at, a, 2 + r.nextInt(3), 0.35 + r.nextDouble() * 0.45, 0.5,
                        r.nextInt(3) == 0 ? 1 : 0, r.nextBoolean());
            }
            if (r.nextInt(3) == 0) {
                // A splintered spike left standing above the break
                int[] top = t.get(t.size() - 1);
                int spike = 1 + r.nextInt(2);
                for (int y = 1; y <= spike; y++) {
                    if (!p.add(top[0], top[1] + y, top[2], w.trunk(), false)) break;
                }
            }
        }

        roots(p, r, w, 3);
        // Burnt scrub on the bare soil around the tree
        int bushes = r.nextBoolean() ? 1 + r.nextInt(2) : 0;
        int attempts = bushes * 3;
        for (int i = 0; i < attempts && bushes > 0; i++) {
            int x = p.ox + r.nextInt(7) - 3;
            int z = p.oz + r.nextInt(7) - 3;
            if (x == p.ox && z == p.oz) continue;
            int y = p.level.getHeight(Heightmap.Types.OCEAN_FLOOR, x, z);
            if (!p.world(x, y, z).isAir() || !p.world(x, y - 1, z).is(BlockTags.DIRT)) continue;
            if (p.add(x, y, z, Blocks.DEAD_BUSH.defaultBlockState(), false)) bushes--;
        }
        return true;
    }

    // ── shared shapes ───────────────────────────────────────────────────────

    /**
     * A trunk {@code height} tall from the base, kinking a block sideways at up to
     * {@code shifts} heights (all toward {@code lean} if {@code sameLean}). At a kink
     * both columns get a block, so the trunk stays joined face to face. Returns the
     * trunk block at each height, or null if any of it can't be placed.
     */
    private static List<int[]> trunk(Plan p, RandomSource r, Wood w, int height, int shifts,
                                     Direction lean, boolean sameLean) {
        boolean[] kink = new boolean[height];
        if (height >= 5) {
            for (int s = 0; s < shifts; s++) kink[2 + r.nextInt(height - 3)] = true;
        }
        List<int[]> trunk = new ArrayList<>(height);
        int x = p.ox, z = p.oz;
        for (int dy = 0; dy < height; dy++) {
            int y = p.oy + dy;
            if (!p.add(x, y, z, w.trunk(), false)) return null;
            if (kink[dy]) {
                Direction d = sameLean ? lean : Direction.Plane.HORIZONTAL.getRandomDirection(r);
                x += d.getStepX();
                z += d.getStepZ();
                if (!p.add(x, y, z, w.along(d.getAxis()), false)) return null;
            }
            trunk.add(new int[]{x, y, z});
        }
        return trunk;
    }

    /**
     * A bough from {@code from}, walking {@code length} steps out along a wandering
     * heading and climbing {@code climb} a step, joined face to face throughout.
     * It may fork, and may turn its tip up. It stops at the first block it can't take.
     */
    private static void bough(Plan p, RandomSource r, Wood w, int[] from, double angle, int length,
                              double climb, double wiggle, int forks, boolean curl) {
        double fx = from[0] + 0.5, fy = from[1] + 0.5, fz = from[2] + 0.5;
        int[] cur = from.clone();
        for (int i = 0; i < length; i++) {
            angle += (r.nextDouble() - 0.5) * wiggle;
            fx += Math.cos(angle);
            fz += Math.sin(angle);
            fy += climb + (r.nextDouble() - 0.5) * 0.3;
            if (!moveTo(p, w, cur, Mth.floor(fx), Mth.floor(fy), Mth.floor(fz))) return;
            if (forks > 0 && i >= 1 && i < length - 1 && r.nextInt(3) == 0) {
                forks--;
                double turn = (r.nextBoolean() ? 1 : -1) * (0.7 + r.nextDouble() * 0.5);
                bough(p, r, w, cur, angle + turn, Math.max(1, (length - i) * 2 / 3), climb + 0.3, wiggle, 0, curl);
            }
        }
        if (curl && p.add(cur[0], cur[1] + 1, cur[2], w.trunk(), true)) cur[1]++;
        p.tips.add(cur);
    }

    private static boolean moveTo(Plan p, Wood w, int[] cur, int nx, int ny, int nz) {
        while (cur[0] != nx) {
            cur[0] += Integer.signum(nx - cur[0]);
            if (!p.add(cur[0], cur[1], cur[2], w.along(Direction.Axis.X), true)) return false;
        }
        while (cur[2] != nz) {
            cur[2] += Integer.signum(nz - cur[2]);
            if (!p.add(cur[0], cur[1], cur[2], w.along(Direction.Axis.Z), true)) return false;
        }
        while (cur[1] != ny) {
            cur[1] += Integer.signum(ny - cur[1]);
            if (!p.add(cur[0], cur[1], cur[2], w.along(Direction.Axis.Y), true)) return false;
        }
        return true;
    }

    /** Root flares beside the base, one in {@code oneIn} to a side, only onto solid ground. */
    private static void roots(Plan p, RandomSource r, Wood w, int oneIn) {
        for (Direction d : Direction.Plane.HORIZONTAL) {
            if (r.nextInt(oneIn) != 0) continue;
            int x = p.ox + d.getStepX();
            int z = p.oz + d.getStepZ();
            if (support(p.level, p.pos.set(x, p.oy - 1, z))) p.add(x, p.oy, z, w.along(d.getAxis()), false);
        }
    }

    /**
     * A trunk lying on the ground {@code gap} blocks off the base, along {@code d}:
     * only over level solid ground, and only if at least two blocks of it fit.
     */
    private static void fallen(Plan p, Wood w, Direction d, int gap, int length) {
        int fit = 0;
        for (int l = 0; l < length; l++) {
            int x = p.ox + d.getStepX() * (gap + l);
            int z = p.oz + d.getStepZ() * (gap + l);
            if (!p.world(x, p.oy, z).canBeReplaced() || !p.world(x, p.oy, z).getFluidState().isEmpty()
                    || !support(p.level, p.pos.set(x, p.oy - 1, z))) break;
            fit++;
        }
        if (fit < 2) return;
        for (int l = 0; l < fit; l++) {
            if (!p.add(p.ox + d.getStepX() * (gap + l), p.oy, p.oz + d.getStepZ() * (gap + l),
                    w.log().setValue(RotatedPillarBlock.AXIS, d.getAxis()), false)) return;
        }
    }

    // ── ground ──────────────────────────────────────────────────────────────

    /** Solid natural ground under the base, with solid ground under that too. */
    private static boolean grounded(WorldGenLevel level, BlockPos origin) {
        BlockPos under = origin.below(2);
        BlockState deeper = level.getBlockState(under);
        return support(level, origin.below()) && !deeper.canBeReplaced() && deeper.getFluidState().isEmpty();
    }

    private static boolean gentle(WorldGenLevel level, BlockPos origin) {
        for (Direction d : Direction.Plane.HORIZONTAL) {
            int h = level.getHeight(Heightmap.Types.OCEAN_FLOOR, origin.getX() + 2 * d.getStepX(),
                    origin.getZ() + 2 * d.getStepZ());
            if (Math.abs(h - origin.getY()) > MAX_SLOPE) return false;
        }
        return true;
    }

    private static boolean support(WorldGenLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        return state.getFluidState().isEmpty() && state.isFaceSturdy(level, pos, Direction.UP)
                && (state.is(BlockTags.DIRT) || state.is(Blocks.SNOW_BLOCK) || state.is(Blocks.GRAVEL)
                || state.is(Blocks.CALCITE) || state.is(BlockTags.BASE_STONE_OVERWORLD));
    }

    // ── planning ────────────────────────────────────────────────────────────

    private record Wood(BlockState log, BlockState bough) {
        BlockState trunk() {
            return log.setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y);
        }

        BlockState along(Direction.Axis axis) {
            return bough.setValue(RotatedPillarBlock.AXIS, axis);
        }
    }

    /** Every block of one tree, checked as it is planned, written only once the trunk is whole. */
    private static final class Plan {
        final WorldGenLevel level;
        final ResourceKey<Biome> biome;
        final int ox, oy, oz;
        final Long2ObjectLinkedOpenHashMap<BlockState> blocks = new Long2ObjectLinkedOpenHashMap<>();
        final LongArrayList boughs = new LongArrayList();
        final List<int[]> tips = new ArrayList<>();
        final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        Plan(WorldGenLevel level, BlockPos origin, ResourceKey<Biome> biome) {
            this.level = level;
            this.biome = biome;
            this.ox = origin.getX();
            this.oy = origin.getY();
            this.oz = origin.getZ();
        }

        /** Plans a block if it's free; true if it's (now) part of this tree. */
        boolean add(int x, int y, int z, BlockState state, boolean bough) {
            long key = BlockPos.asLong(x, y, z);
            if (blocks.containsKey(key)) return true;
            if (Math.abs(x - ox) > REACH || Math.abs(z - oz) > REACH || y < oy || y > oy + MAX_RISE) return false;
            BlockState there = level.getBlockState(pos.set(x, y, z));
            if (!there.canBeReplaced() || !there.getFluidState().isEmpty()) return false;
            if (!level.getBiome(pos).is(biome)) return false;
            blocks.put(key, state);
            if (bough) boughs.add(key);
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
