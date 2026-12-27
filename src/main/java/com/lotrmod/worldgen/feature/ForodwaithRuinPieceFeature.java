package com.lotrmod.worldgen.feature;

import com.lotrmod.block.DaleBlocks;
import com.lotrmod.worldgen.forodwaith.ForodwaithBiome;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.FeatureConfiguration;

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * {@code lotrmod:forodwaith_ruin_piece}: smaller, more frequent ruins of the old northern
 * realm (December 2026 detail pass), between the big ones of {@code lotrmod:forodwaith_ruin}.
 * Each chunk that passes the placement's rarity filter builds one, of a design picked by its
 * own random, turned and mirrored freely:
 *
 * <ul>
 *   <li>{@code forgotten} (Forgotten Icefields), weathered stone brick with cracked, mossy,
 *       cobbled and chiseled variants, stairs, slabs and walls for shape, and snow settled on
 *       every ledge and drifted against the taller walls:
 *     <ul>
 *       <li><b>arched wall</b>: a wall 9 or 11 long with one or two round-headed arches
 *           (upside-down stair springers, chiseled keystones), buttressed at the piers,
 *           crumbling in steps toward one end with its fallen blocks below;</li>
 *       <li><b>colonnade</b>: a raised stylobate carrying a row of four to six columns
 *           (plinth, wall-post shaft, chiseled capital), some broken short, entablature
 *           blocks still bridging intact neighbours, one column toppled in drums beside it;</li>
 *       <li><b>tower stump</b>: a round tower's ring about seven across, high on one side
 *           and broken low on the other, with a doorway, arrow slits and snow drifted inside;</li>
 *       <li><b>foundations</b>: the one- and two-course outlines of a hall and an annex,
 *           doorways, an entrance step and broken paving inside.</li>
 *     </ul></li>
 *   <li>{@code pale} (The Pale Wastes), dark tuff brick, deepslate brick and cobbled
 *       deepslate, never arched, never snowy, ash heaped at the feet:
 *     <ul>
 *       <li><b>spires</b>: a jagged 2x2 spire 7 to 12 high, each corner broken off at its
 *           own height with a wall-post splinter on top, and one or two lesser spires;</li>
 *       <li><b>wall remnant</b>: a wall 6 to 10 long whose top wanders jaggedly from nothing
 *           to six courses, two thick at its root, with rubble at its foot;</li>
 *       <li><b>broken gate</b>: two stubs flanking a gap and the fallen lintel lying
 *           half sunk in front of them.</li>
 *     </ul></li>
 * </ul>
 *
 * <p><b>Safety.</b> Every block lies within {@value #REACH} blocks of a site inside the
 * current chunk. The ground under every column is surveyed (natural ground of the kind's
 * biome, no fluid); the design is planned in full and checked block by block (free room
 * above ground, natural ground for the course set into it, writable, no structure in any
 * touched chunk) and written only if all of it passes, so a ruin is never cut off and
 * never overwrites another. Snow is laid on the Forgotten ruins' tops here too, for any
 * part in a chunk that has already frozen, so they look the same whichever chunk came first.
 *
 * <pre>{"type": "lotrmod:forodwaith_ruin_piece", "config": {"kind": "forgotten"}}</pre>
 */
public final class ForodwaithRuinPieceFeature extends Feature<ForodwaithRuinPieceFeature.Config> {
    private static final int REACH = 8;
    private static final int SPAN = REACH * 2 + 1;
    private static final int UNSURVEYED = Integer.MIN_VALUE;
    private static final int UNUSABLE = Integer.MIN_VALUE + 1;

    public enum Kind implements StringRepresentable {
        FORGOTTEN("forgotten", ForodwaithBiome.FORGOTTEN_ICEFIELDS),
        PALE("pale", ForodwaithBiome.PALE_WASTES);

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

    public ForodwaithRuinPieceFeature(Codec<Config> codec) {
        super(codec);
    }

    @Override
    public boolean place(FeaturePlaceContext<Config> context) {
        WorldGenLevel level = context.level();
        RandomSource r = context.random();
        Kind kind = context.config().kind();
        ChunkPos chunk = new ChunkPos(context.origin());
        int x = chunk.getMinBlockX() + 6 + r.nextInt(4);
        int z = chunk.getMinBlockZ() + 6 + r.nextInt(4);
        Build b = new Build(level, kind, x, z, r.nextInt(4), r.nextBoolean(), r, chunk);
        if (b.floor(0, 0) == UNUSABLE) return false;

        boolean built;
        if (kind == Kind.FORGOTTEN) {
            built = switch (r.nextInt(4)) {
                case 0 -> b.archedWall();
                case 1 -> b.colonnade();
                case 2 -> b.towerStump();
                default -> b.foundations();
            };
        } else {
            built = switch (r.nextInt(3)) {
                case 0 -> b.spires();
                case 1 -> b.wallRemnant();
                default -> b.brokenGate();
            };
        }
        return built;
    }

    private static final class Build {
        final WorldGenLevel level;
        final Kind kind;
        final ResourceKey<Biome> biome;
        final int sx, sz, rotation;
        final boolean mirror;
        final RandomSource r;
        final ChunkPos chunk;
        final long seed;
        final int[] floors = new int[SPAN * SPAN];
        final Map<Long, BlockState> plan = new LinkedHashMap<>();
        final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        Build(WorldGenLevel level, Kind kind, int sx, int sz, int rotation, boolean mirror, RandomSource r, ChunkPos chunk) {
            this.level = level;
            this.kind = kind;
            this.biome = kind.biome.key();
            this.sx = sx;
            this.sz = sz;
            this.rotation = rotation;
            this.mirror = mirror;
            this.r = r;
            this.chunk = chunk;
            this.seed = ForodwaithDetail.hash(level.getSeed() ^ 0x243F6A8885A308D3L, sx, sz);
            Arrays.fill(floors, UNSURVEYED);
        }

        // ── local frame ─────────────────────────────────────────────────

        int x(int u, int v) {
            int w = mirror ? -v : v;
            return sx + switch (rotation) {
                case 0 -> u;
                case 1 -> -w;
                case 2 -> -u;
                default -> w;
            };
        }

        int z(int u, int v) {
            int w = mirror ? -v : v;
            return sz + switch (rotation) {
                case 0 -> w;
                case 1 -> u;
                case 2 -> -w;
                default -> -u;
            };
        }

        Direction facing(int du, int dv) {
            int fx = x(du, dv) - sx, fz = z(du, dv) - sz;
            if (fx > 0) return Direction.EAST;
            if (fx < 0) return Direction.WEST;
            return fz > 0 ? Direction.SOUTH : Direction.NORTH;
        }

        double roll(int a, int b, int c, int salt) {
            return ForodwaithDetail.unit(ForodwaithDetail.hash(seed + salt * 0x632BE59BD9B4E019L, a, b, c));
        }

        // ── survey ──────────────────────────────────────────────────────

        /** First free y above natural ground of the kind's biome in this column, or UNUSABLE. */
        int floor(int u, int v) {
            int x = x(u, v), z = z(u, v);
            int ox = x - sx, oz = z - sz;
            if (Math.abs(ox) > REACH || Math.abs(oz) > REACH) return UNUSABLE;
            int i = (ox + REACH) * SPAN + oz + REACH;
            if (floors[i] == UNSURVEYED) floors[i] = survey(x, z);
            return floors[i];
        }

        private int survey(int x, int z) {
            int g = ForodwaithDetail.top(level, x, z);
            if (g <= level.getMinBuildHeight() + 2 || g + 16 >= level.getMaxBuildHeight()) return UNUSABLE;
            BlockState s = level.getBlockState(pos.set(x, g, z));
            if (!ForodwaithDetail.natural(s) || s.hasBlockEntity()) return UNUSABLE;
            if (!level.getBlockState(pos.set(x, g + 1, z)).getFluidState().isEmpty()) return UNUSABLE;
            if (!level.getBiome(pos.set(x, g + 1, z)).is(biome)) return UNUSABLE;
            return g + 1;
        }

        /** Mean floor over a local rectangle, or UNUSABLE if any column is unusable or the relief exceeds {@code relief}. */
        int base(int u0, int v0, int u1, int v1, int relief) {
            int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
            long sum = 0;
            int n = 0;
            for (int u = u0; u <= u1; u++) {
                for (int v = v0; v <= v1; v++) {
                    int f = floor(u, v);
                    if (f == UNUSABLE) return UNUSABLE;
                    low = Math.min(low, f);
                    high = Math.max(high, f);
                    sum += f;
                    n++;
                }
            }
            if (high - low > relief) return UNUSABLE;
            return (int) Math.round((double) sum / n);
        }

        // ── plan, check, write ──────────────────────────────────────────

        void put(int u, int y, int v, BlockState state) {
            plan.put(BlockPos.asLong(x(u, v), y, z(u, v)), state);
        }

        void remove(int u, int y, int v) {
            plan.remove(BlockPos.asLong(x(u, v), y, z(u, v)));
        }

        /** A column of masonry from one block into the ground up to {@code top} (absolute), skipping rows in {@code open}. */
        void column(int u, int v, int top, int openFrom, int openTo) {
            int f = floor(u, v);
            if (f == UNUSABLE) return;
            for (int y = f - 1; y <= Math.max(top, f - 1); y++) {
                if (y >= openFrom && y <= openTo) continue;
                put(u, y, v, y < f ? footing(u, y, v) : masonry(u, y, v));
            }
        }

        boolean commit() {
            if (plan.isEmpty()) return false;
            Set<Long> chunks = new HashSet<>();
            for (Map.Entry<Long, BlockState> e : plan.entrySet()) {
                long key = e.getKey();
                int x = BlockPos.getX(key), y = BlockPos.getY(key), z = BlockPos.getZ(key);
                int ox = x - sx, oz = z - sz;
                if (Math.abs(ox) > REACH || Math.abs(oz) > REACH) return false;
                int f = floors[(ox + REACH) * SPAN + oz + REACH];
                if (f == UNSURVEYED) f = floors[(ox + REACH) * SPAN + oz + REACH] = survey(x, z);
                if (f == UNUSABLE || y < f - 2) return false;
                if (y <= level.getMinBuildHeight() || y >= level.getMaxBuildHeight()) return false;
                pos.set(x, y, z);
                if (!level.ensureCanWrite(pos)) return false;
                BlockState there = level.getBlockState(pos);
                if (there.hasBlockEntity() || !there.getFluidState().isEmpty()) return false;
                if (y < f ? !ForodwaithDetail.natural(there) : !ForodwaithDetail.free(there)) return false;
                if (!level.getBiome(pos).is(biome)) return false;
                chunks.add(ChunkPos.asLong(x >> 4, z >> 4));
            }
            for (long c : chunks) {
                if (ForodwaithDetail.hasStructure(level, ChunkPos.getX(c), ChunkPos.getZ(c))) return false;
            }
            Map<Long, Integer> tops = new LinkedHashMap<>();
            for (Map.Entry<Long, BlockState> e : plan.entrySet()) {
                long key = e.getKey();
                pos.set(BlockPos.getX(key), BlockPos.getY(key), BlockPos.getZ(key));
                level.setBlock(pos, e.getValue(), Block.UPDATE_CLIENTS);
                tops.merge(ChunkPos.asLong(pos.getX(), pos.getZ()), pos.getY(), Math::max);
            }
            if (kind == Kind.FORGOTTEN) snow(tops);
            return true;
        }

        /**
         * One snow layer on every top that will hold one, and drifts three to six layers deep
         * against the foot of walls three or more blocks high: what the freeze and the wind
         * would leave, given here for every part of the ruin whichever chunk froze first.
         */
        private void snow(Map<Long, Integer> tops) {
            for (Map.Entry<Long, Integer> e : tops.entrySet()) {
                int x = ChunkPos.getX(e.getKey()), z = ChunkPos.getZ(e.getKey());
                int y = e.getValue();
                ForodwaithDetail.settle(level, pos, x, y + 1, z, 1);
                int ox = x - sx, oz = z - sz;
                int f = floors[(ox + REACH) * SPAN + oz + REACH];
                if (f == UNSURVEYED || f == UNUSABLE || y - f < 2) continue;
                for (Direction d : Direction.Plane.HORIZONTAL) {
                    int nx = x + d.getStepX(), nz = z + d.getStepZ();
                    if (tops.containsKey(ChunkPos.asLong(nx, nz))) continue;
                    if (Math.abs(nx - sx) > REACH || Math.abs(nz - sz) > REACH) continue;
                    int g = ForodwaithDetail.top(level, nx, nz);
                    int layers = 3 + (int) (roll(nx, 0, nz, 40) * 4.0);
                    ForodwaithDetail.settle(level, pos, nx, g + 1, nz, layers);
                }
            }
        }

        // ── Forgotten palette ───────────────────────────────────────────

        BlockState masonry(int u, int y, int v) {
            if (kind == Kind.PALE) return dark(u, y, v);
            double q = roll(x(u, v), y, z(u, v), 1);
            return (q < 0.52 ? Blocks.STONE_BRICKS : q < 0.78 ? Blocks.CRACKED_STONE_BRICKS
                    : q < 0.85 ? Blocks.MOSSY_STONE_BRICKS : q < 0.93 ? Blocks.COBBLESTONE : Blocks.STONE).defaultBlockState();
        }

        BlockState footing(int u, int y, int v) {
            if (kind == Kind.PALE) return roll(x(u, v), y, z(u, v), 2) < 0.6
                    ? Blocks.COBBLED_DEEPSLATE.defaultBlockState() : Blocks.TUFF.defaultBlockState();
            double q = roll(x(u, v), y, z(u, v), 2);
            return (q < 0.45 ? Blocks.COBBLESTONE : q < 0.8 ? Blocks.STONE_BRICKS : Blocks.STONE).defaultBlockState();
        }

        BlockState slab(int u, int y, int v) {
            double q = roll(x(u, v), y, z(u, v), 3);
            if (kind == Kind.PALE) return (q < 0.5 ? Blocks.TUFF_BRICK_SLAB : q < 0.8 ? Blocks.DEEPSLATE_BRICK_SLAB
                    : Blocks.COBBLED_DEEPSLATE_SLAB).defaultBlockState();
            return (q < 0.7 ? Blocks.STONE_BRICK_SLAB : Blocks.COBBLESTONE_SLAB).defaultBlockState();
        }

        BlockState post() {
            return (kind == Kind.PALE ? Blocks.TUFF_BRICK_WALL : Blocks.STONE_BRICK_WALL).defaultBlockState();
        }

        BlockState springer(Direction back) {
            return Blocks.STONE_BRICK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, back)
                    .setValue(StairBlock.HALF, Half.TOP);
        }

        BlockState step(Direction facing) {
            return Blocks.STONE_BRICK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, facing);
        }

        BlockState dark(int u, int y, int v) {
            double q = roll(x(u, v), y, z(u, v), 4);
            return (q < 0.34 ? Blocks.TUFF_BRICKS : q < 0.54 ? Blocks.COBBLED_DEEPSLATE : q < 0.68 ? Blocks.DEEPSLATE_BRICKS
                    : q < 0.8 ? Blocks.CRACKED_DEEPSLATE_BRICKS : q < 0.94 ? Blocks.TUFF : Blocks.POLISHED_TUFF)
                    .defaultBlockState();
        }

        /** Loose blocks and slabs lying round a point, each on its own column's ground. */
        void rubble(int cu, int cv, int spread, int count) {
            for (int i = 0; i < count; i++) {
                int u = cu + r.nextInt(2 * spread + 1) - spread;
                int v = cv + r.nextInt(2 * spread + 1) - spread;
                int f = floor(u, v);
                if (f == UNUSABLE || plan.containsKey(BlockPos.asLong(x(u, v), f, z(u, v)))) continue;
                if (plan.containsKey(BlockPos.asLong(x(u, v), f - 1, z(u, v)))) continue;
                double q = r.nextDouble();
                put(u, f, v, q < 0.5 ? masonry(u, f, v) : slab(u, f, v));
            }
        }

        /** Ash heaped at a point for the Pale Wastes. */
        void ash(int cu, int cv, int count) {
            BlockState ash = DaleBlocks.ASH.get().defaultBlockState();
            for (int i = 0; i < count; i++) {
                int u = cu + r.nextInt(3) - 1, v = cv + r.nextInt(3) - 1;
                int f = floor(u, v);
                if (f == UNUSABLE || plan.containsKey(BlockPos.asLong(x(u, v), f, z(u, v)))) continue;
                put(u, f, v, ash);
            }
        }

        // ── Forgotten: arched wall ──────────────────────────────────────

        boolean archedWall() {
            boolean two = r.nextBoolean();
            int half = two ? 5 : 4;
            int base = base(-half, -1, half, 1, 3);
            if (base == UNUSABLE) return false;
            final int nominal = 7;
            int side = r.nextBoolean() ? 1 : -1;
            int breakAt = r.nextInt(3) - 1;
            double slope = 0.9 + r.nextDouble() * 0.6;
            int[] top = new int[2 * half + 1];
            for (int u = -half; u <= half; u++) {
                int t = nominal;
                int s = u * side;
                if (s > breakAt) t = nominal - (int) Math.floor((s - breakAt) * slope) + r.nextInt(2);
                top[u + half] = Math.max(-1, Math.min(nominal, t));
            }
            // Openings: one centred, or two either side of a middle pier
            int[] centres = two ? new int[]{-3, 3} : new int[]{0};
            boolean[] opening = new boolean[2 * half + 1];
            for (int c : centres) {
                boolean intact = top[c - 2 + half] >= 6 && top[c + 2 + half] >= 6;
                for (int o = -1; o <= 1; o++) {
                    opening[c + o + half] = true;
                    if (!intact) top[c + o + half] = -1;
                    else top[c + o + half] = Math.max(6, Math.min(top[c + o + half], Math.min(top[c - 2 + half], top[c + 2 + half])));
                }
            }
            for (int u = -half; u <= half; u++) {
                int t = top[u + half];
                boolean open = opening[u + half];
                int rel = u - nearest(centres, u);
                int openTo = !open ? Integer.MIN_VALUE : rel == 0 ? base + 5 : base + 3;
                column(u, 0, base + t, open ? base : Integer.MAX_VALUE, openTo);
                if (open && t >= 6) {
                    if (rel != 0) put(u, base + 4, 0, springer(facing(rel < 0 ? -1 : 1, 0)));
                    else put(u, base + 6, 0, Blocks.CHISELED_STONE_BRICKS.defaultBlockState());
                }
                if (!open && t >= 0 && t < nominal && roll(u, 0, t, 5) < 0.4) put(u, base + t + 1, 0, slab(u, base + t + 1, 0));
                // Buttresses at the piers, stepped down to a slab
                if (!open && t >= 3 && Math.floorMod(u, 3) == 0) {
                    for (int v : new int[]{-1, 1}) {
                        int f = floor(u, v);
                        if (f == UNUSABLE || f > base + 1) continue;
                        for (int y = f - 1; y <= base + 1; y++) put(u, y, v, y < f ? footing(u, y, v) : masonry(u, y, v));
                        put(u, base + 2, v, slab(u, base + 2, v));
                    }
                }
            }
            rubble(side * (half - 1), 2 * (r.nextBoolean() ? 1 : -1), 2, 4 + r.nextInt(3));
            return commit();
        }

        private static int nearest(int[] centres, int u) {
            int best = centres[0];
            for (int c : centres) if (Math.abs(u - c) < Math.abs(u - best)) best = c;
            return best;
        }

        // ── Forgotten: colonnade ────────────────────────────────────────

        boolean colonnade() {
            int n = 4 + r.nextInt(2);
            int u0 = -((n - 1) * 3) / 2;
            int u1 = u0 + (n - 1) * 3;
            if (u0 - 1 < -REACH + 1 || u1 + 1 > REACH - 1) return false;
            // The stylobate stands on the highest ground under it, showing its side downhill
            int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
            for (int u = u0 - 1; u <= u1 + 1; u++) {
                for (int v = -1; v <= 1; v++) {
                    int f = floor(u, v);
                    if (f == UNUSABLE) return false;
                    low = Math.min(low, f);
                    high = Math.max(high, f);
                }
            }
            if (high - low > 2) return false;
            int deck = high;
            for (int u = u0 - 1; u <= u1 + 1; u++) {
                for (int v = -1; v <= 1; v++) {
                    int f = floor(u, v);
                    boolean edge = v != 0 || u == u0 - 1 || u == u1 + 1;
                    if (edge && roll(u, v, 0, 6) < 0.18) continue; // missing stones
                    for (int y = f - 1; y < deck; y++) put(u, y, v, footing(u, y, v));
                    put(u, deck, v, edge && roll(u, v, 1, 7) < 0.5 ? slab(u, deck, v) : masonry(u, deck, v));
                }
            }
            int[] heights = new int[n];
            int toppled = r.nextInt(n);
            for (int k = 0; k < n; k++) {
                int u = u0 + 3 * k;
                double q = roll(u, 0, 2, 8);
                int h = k == toppled ? 0 : q < 0.42 ? 5 : 1 + (int) (q * 4.0);
                heights[k] = h;
                if (h == 0) continue;
                put(u, deck + 1, 0, Blocks.STONE_BRICKS.defaultBlockState());
                for (int y = deck + 2; y <= deck + Math.min(h, 4); y++) put(u, y, 0, post());
                if (h >= 5) put(u, deck + 5, 0, Blocks.CHISELED_STONE_BRICKS.defaultBlockState());
            }
            // Entablature still bridging intact neighbours
            for (int k = 0; k + 1 < n; k++) {
                if (heights[k] < 5 || heights[k + 1] < 5) continue;
                for (int u = u0 + 3 * k; u <= u0 + 3 * (k + 1); u++) put(u, deck + 6, 0, masonry(u, deck + 6, 0));
            }
            // The toppled column lies in drums off the stylobate
            int tu = u0 + 3 * toppled;
            int dir = r.nextBoolean() ? 1 : -1;
            for (int k = 0; k < 4; k++) {
                int v = dir * (2 + k);
                int f = floor(tu, v);
                if (f == UNUSABLE) break;
                put(tu, f, v, k == 3 ? Blocks.CHISELED_STONE_BRICKS.defaultBlockState() : masonry(tu, f, v));
            }
            rubble(0, -dir * 2, 4, 3 + r.nextInt(3));
            return commit();
        }

        // ── Forgotten: tower stump ──────────────────────────────────────

        boolean towerStump() {
            int base = base(-3, -3, 3, 3, 3);
            if (base == UNUSABLE) return false;
            double highAngle = r.nextDouble() * Math.PI * 2.0;
            double door = highAngle + Math.PI + (r.nextDouble() - 0.5) * 1.2;
            for (int u = -4; u <= 4; u++) {
                for (int v = -4; v <= 4; v++) {
                    double d = Math.sqrt(u * u + v * v);
                    if (d < 2.4 || d > 3.5) continue;
                    double a = Math.atan2(v, u);
                    int h = 2 + (int) Math.round(6.0 * (0.5 + 0.5 * Math.cos(a - highAngle))) + (int) (roll(u, v, 0, 9) * 2.0);
                    boolean doorway = angleDiff(a, door) < 0.4;
                    boolean slit = !doorway && (angleDiff(a, highAngle + Math.PI / 2.0) < 0.2
                            || angleDiff(a, highAngle - Math.PI / 2.0) < 0.2);
                    if (doorway) {
                        column(u, v, base + h, base, base + 2);
                        if (h >= 3) put(u, base + 3, v, masonry(u, base + 3, v));
                    } else if (slit && h >= 5) {
                        column(u, v, base + h, base + 3, base + 4);
                    } else {
                        column(u, v, base + h, Integer.MAX_VALUE, Integer.MIN_VALUE);
                    }
                    if (h < 7 && roll(u, v, 1, 10) < 0.3) put(u, base + h + 1, v, slab(u, base + h + 1, v));
                }
            }
            // Snow drifted against the low side inside, and a little fallen masonry
            for (int u = -2; u <= 2; u++) {
                for (int v = -2; v <= 2; v++) {
                    if (u * u + v * v > 5) continue;
                    double a = Math.atan2(v, u);
                    int f = floor(u, v);
                    if (f == UNUSABLE) continue;
                    if (Math.cos(a - highAngle) > 0.2 && roll(u, v, 2, 11) < 0.7) {
                        put(u, f, v, Blocks.SNOW_BLOCK.defaultBlockState());
                    } else if (roll(u, v, 3, 12) < 0.15) {
                        put(u, f, v, masonry(u, f, v));
                    }
                }
            }
            int du = (int) Math.round(Math.cos(door) * 5.0), dv = (int) Math.round(Math.sin(door) * 5.0);
            rubble(du, dv, 2, 3 + r.nextInt(3));
            return commit();
        }

        private static double angleDiff(double a, double b) {
            double d = Math.abs(a - b) % (Math.PI * 2.0);
            return d > Math.PI ? Math.PI * 2.0 - d : d;
        }

        // ── Forgotten: foundations ──────────────────────────────────────

        boolean foundations() {
            int w = 6 + r.nextInt(3), d = 5 + r.nextInt(2);
            int u0 = -w / 2, v0 = -d / 2, u1 = u0 + w - 1, v1 = v0 + d - 1;
            int aw = 3 + r.nextInt(2), ad = 3 + r.nextInt(2);
            int au0 = u1, av0 = v0 + 1, au1 = au0 + aw, av1 = av0 + ad - 1;
            if (au1 > REACH - 1 || u0 < -REACH + 1) return false;
            int base = base(u0, v0, au1, v1, 2);
            if (base == UNUSABLE) return false;
            int entrance = u0 + 1 + r.nextInt(Math.max(1, w - 3));
            int innerDoor = av0 + r.nextInt(Math.max(1, ad - 1));
            room(u0, v0, u1, v1, base, entrance, v0);
            room(au0, av0, au1, av1, base, Integer.MIN_VALUE, 0);
            // A doorway through the shared wall
            for (int v = innerDoor; v <= innerDoor + 1 && v <= av1; v++) {
                for (int y = base; y <= base + 2; y++) remove(u1, y, v);
            }
            // An entrance step outside the doorway
            int f = floor(entrance, v0 - 1);
            if (f != UNUSABLE && f <= base) put(entrance, f, v0 - 1, step(facing(0, 1)));
            // Broken paving inside the hall, flush with the ground
            for (int u = u0 + 1; u < u1; u++) {
                for (int v = v0 + 1; v < v1; v++) {
                    int ff = floor(u, v);
                    if (ff == UNUSABLE || roll(u, v, 4, 13) < 0.45) continue;
                    put(u, ff - 1, v, roll(u, v, 5, 14) < 0.6 ? Blocks.STONE_BRICKS.defaultBlockState()
                            : Blocks.CRACKED_STONE_BRICKS.defaultBlockState());
                }
            }
            return commit();
        }

        /** A room's outline, one or two courses with gaps, with an optional doorway in its v0 wall at {@code door}. */
        private void room(int u0, int v0, int u1, int v1, int base, int door, int doorV) {
            for (int u = u0; u <= u1; u++) {
                for (int v = v0; v <= v1; v++) {
                    boolean edge = u == u0 || u == u1 || v == v0 || v == v1;
                    if (!edge) continue;
                    if (v == doorV && (u == door || u == door + 1)) continue;
                    boolean corner = (u == u0 || u == u1) && (v == v0 || v == v1);
                    double q = roll(u, v, 6, 15);
                    if (!corner && q < 0.18) continue;
                    int top = corner ? base + 1 + (q < 0.4 ? 1 : 0) : q < 0.7 ? base : base + 1;
                    column(u, v, top, Integer.MAX_VALUE, Integer.MIN_VALUE);
                    if (roll(u, v, 7, 16) < 0.25) put(u, top + 1, v, slab(u, top + 1, v));
                }
            }
        }

        // ── Pale: spires ────────────────────────────────────────────────

        boolean spires() {
            int base = base(-1, -1, 2, 2, 2);
            if (base == UNUSABLE) return false;
            int h = 7 + r.nextInt(6);
            int[][] corners = {{0, 0}, {1, 0}, {0, 1}, {1, 1}};
            int tallest = r.nextInt(4);
            for (int i = 0; i < 4; i++) {
                int t = i == tallest ? h : i == (tallest + 1) % 4 ? h - 1 - r.nextInt(3)
                        : i == (tallest + 2) % 4 ? h / 2 + r.nextInt(3) : h - 3 - r.nextInt(3);
                int u = corners[i][0], v = corners[i][1];
                // Notches knocked out of the shaft, never at its foot or its top
                int notch = base + 2 + r.nextInt(Math.max(1, t - 3));
                column(u, v, base + t, notch, i == tallest ? Integer.MIN_VALUE : notch);
                if (i == tallest) {
                    int splinter = 1 + r.nextInt(2);
                    for (int y = base + t + 1; y <= base + t + splinter; y++) put(u, y, v, post());
                } else if (roll(u, v, t, 17) < 0.5) {
                    put(u, base + t + 1, v, slab(u, base + t + 1, v));
                }
            }
            int lesser = 1 + r.nextInt(2);
            for (int k = 0; k < lesser; k++) {
                double a = r.nextDouble() * Math.PI * 2.0;
                int u = (int) Math.round(0.5 + Math.cos(a) * (3.5 + r.nextDouble() * 1.5));
                int v = (int) Math.round(0.5 + Math.sin(a) * (3.5 + r.nextDouble() * 1.5));
                int f = floor(u, v);
                if (f == UNUSABLE) continue;
                int t = 2 + r.nextInt(4);
                column(u, v, f + t, Integer.MAX_VALUE, Integer.MIN_VALUE);
                if (r.nextBoolean()) put(u, f + t + 1, v, post());
            }
            rubble(0, 0, 3, 4 + r.nextInt(3));
            ash(r.nextBoolean() ? -2 : 3, r.nextBoolean() ? -2 : 3, 2 + r.nextInt(3));
            return commit();
        }

        // ── Pale: wall remnant ──────────────────────────────────────────

        boolean wallRemnant() {
            int len = 6 + r.nextInt(5);
            int u0 = -len / 2;
            int base = base(u0, -1, u0 + len - 1, 2, 3);
            if (base == UNUSABLE) return false;
            int h = 3 + r.nextInt(3);
            for (int k = 0; k < len; k++) {
                int u = u0 + k;
                h = Math.max(-1, Math.min(6, h + r.nextInt(3) - 1 - (k > len / 2 ? 1 : 0)));
                boolean gap = roll(u, 0, 0, 18) < 0.15;
                int t = gap ? -1 : h;
                column(u, 0, base + t, Integer.MAX_VALUE, Integer.MIN_VALUE);
                // Two thick at its root, stepping down
                if (k < len / 2 && t >= 1) column(u, 1, base + t - 1 - r.nextInt(2), Integer.MAX_VALUE, Integer.MIN_VALUE);
                if (t >= 2 && roll(u, 0, t, 19) < 0.35) put(u, base + t + 1, 0, r.nextBoolean() ? post() : slab(u, base + t + 1, 0));
            }
            rubble(0, -2, 3, 4 + r.nextInt(3));
            rubble(0, 3, 3, 2 + r.nextInt(3));
            ash(u0 + 1, -1, 2 + r.nextInt(2));
            return commit();
        }

        // ── Pale: broken gate ───────────────────────────────────────────

        boolean brokenGate() {
            int base = base(-3, -1, 3, 3, 2);
            if (base == UNUSABLE) return false;
            int left = 3 + r.nextInt(3), right = 2 + r.nextInt(3);
            for (int u : new int[]{-3, -2}) {
                for (int v = 0; v <= 1; v++) {
                    column(u, v, base + left - (u == -3 && v == 1 ? 1 : 0), Integer.MAX_VALUE, Integer.MIN_VALUE);
                }
            }
            for (int u : new int[]{2, 3}) {
                for (int v = 0; v <= 1; v++) {
                    column(u, v, base + right - (u == 3 && v == 0 ? 1 : 0), Integer.MAX_VALUE, Integer.MIN_VALUE);
                }
            }
            put(-2, base + left + 1, 0, post());
            // The fallen lintel, half sunk in front of the gap
            for (int u = -2; u <= 2; u++) {
                int f = floor(u, 3);
                if (f == UNUSABLE) continue;
                int y = roll(u, 3, 0, 20) < 0.4 ? f - 1 : f;
                put(u, y, 3, y < f ? Blocks.DEEPSLATE_BRICKS.defaultBlockState() : dark(u, y, 3));
            }
            rubble(0, 4, 3, 3 + r.nextInt(3));
            ash(0, -1, 2 + r.nextInt(2));
            return commit();
        }
    }
}
