package com.lotrmod.worldgen.feature;

import com.lotrmod.worldgen.forodwaith.ForodwaithBiome;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.FeatureConfiguration;

/**
 * {@code lotrmod:forodwaith_terrace_pools}: the Frostfire Basin's hot-spring terraces, as on
 * the concept sheet. Runs once per chunk ({@code lakes} step, placement {@code []}).
 *
 * <p>The basin floor is mostly one shallow aquifer lake (water over gravel/basalt) ringed
 * by the smooth benches {@code ForodwaithTerrain} gives the bowl. So the feature works
 * <em>with</em> the lake rather than around it:
 *
 * <ol>
 *   <li><b>Rimstone on the lake.</b> Every shallow lake column (water three deep or less) of
 *       the current chunk that lies on the edge network of a seeded Voronoi tiling (cells about
 *       6.5 blocks across) becomes a mineral dam flush with the water: calcite or white
 *       terracotta on top, white/yellow/orange terracotta under the water. The dams break the
 *       lake into travertine pools. Gaps and open stretches come from two value noises, and
 *       the odd dam carries a calcite bead one block above the water. Each dam is a function
 *       of its own column and world x/z only, so it is identical whichever chunk generates
 *       first.</li>
 *   <li><b>Shore cascades.</b> From dry shore columns next to the lake, a chain of one to
 *       four rounded pools climbs away from the water, one block per pool. The lowest pool
 *       stands one block above the lake. Any lake column touching a pool becomes its rim
 *       (built up out of the lake bed), so the cascade ends in the lake: the lake itself is
 *       the downhill end.</li>
 *   <li><b>Slope cascades.</b> Away from the water, chains of two or three pools climb
 *       the local slope from a random dry column. On flat ground they build up into a low
 *       travertine mound.</li>
 * </ol>
 *
 * <p>Every pool is held by a rim at its own water level or higher: a calcite/white top over
 * white, yellow and orange terracotta faces. The top pool of a chain is the vent: up to
 * three deep over smooth basalt, then tuff, then calcite. Up to {@code max_cascades} chains
 * per chunk. Shore chains are tried first, from up to ten candidates, then one or two slope
 * chains. A chain that doesn't fit is shortened, pool by pool, before it is given up.
 *
 * <p>Safety, by plan then verification. The cells are the current chunk's own 16×16 columns
 * and water never sits on the chunk's edge column, so every write is inside the chunk.
 * Footprints are checked per column: Frostfire Basin biome; no block entities or
 * structures; natural or mineral ground; cuts of at most 3 and fills of at most 5 against a
 * pool's level; a lake rim no more than 6 above the bed and never below the lake surface.
 * The finished plan is then checked block by block before anything is written. Every water
 * block must have planned water or a solid block below it and on all four sides. No planned
 * air may touch any fluid, planned or existing, at its sides or above. So no water floats
 * and nothing leaks. Solids go in first and water last. The basin is warm (0.42) and has no
 * freeze, so the water stays open.
 *
 * <pre>{"type": "lotrmod:forodwaith_terrace_pools", "config": {"one_in": 1, "max_cascades": 3}}</pre>
 */
public final class ForodwaithTerracePoolFeature extends Feature<ForodwaithTerracePoolFeature.Config> {
    private static final int BLOCKED = 0, DRY = 1, LAKE = 2;
    private static final int NONE = -1, RIM = -2;
    /** How far a pool or rim may be cut below / built above the ground under it. */
    private static final int MAX_CUT = 3, MAX_RAISE = 5;
    /** How far a rim may be built up out of the lake bed. */
    private static final int MAX_LAKE_FILL = 6;
    private static final int MAX_LAKE_DEPTH = 12;
    private static final long SALT = 0x3C6EF372FE94F82BL;
    private static final long SINTER_SALT = 0xA54FF53A5F1D36F1L;

    private static final BlockState CALCITE = Blocks.CALCITE.defaultBlockState();
    private static final BlockState WATER = Blocks.WATER.defaultBlockState();
    private static final BlockState[] SINTER = {
            CALCITE,
            Blocks.WHITE_TERRACOTTA.defaultBlockState(),
            Blocks.YELLOW_TERRACOTTA.defaultBlockState(),
            Blocks.ORANGE_TERRACOTTA.defaultBlockState(),
            Blocks.YELLOW_TERRACOTTA.defaultBlockState(),
            Blocks.WHITE_TERRACOTTA.defaultBlockState()};

    public record Config(int oneIn, int maxCascades) implements FeatureConfiguration {
        public static final Codec<Config> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.intRange(1, 4096).optionalFieldOf("one_in", 1).forGetter(Config::oneIn),
                Codec.intRange(0, 8).optionalFieldOf("max_cascades", 3).forGetter(Config::maxCascades)
        ).apply(instance, Config::new));
    }

    public ForodwaithTerracePoolFeature(Codec<Config> codec) {
        super(codec);
    }

    // ── shared with the basin's ground detail and rock faces ─────────────────

    /**
     * The basin's layered mineral banding at a block: calcite, white, yellow, orange, yellow,
     * white terracotta by height, in nearly level bands that wander a little. Each terrace
     * step of the bowl therefore shows its own colour ring. A function of the world seed and
     * x/y/z only.
     */
    static BlockState sinter(long worldSeed, int x, int y, int z) {
        long seed = worldSeed ^ SINTER_SALT;
        double tilt = 0.8 * (ForodwaithDetail.value(seed, x, z, 7.0) - 0.5) + 0.3 * Math.sin(x * 0.11 + z * 0.07);
        return SINTER[Math.floorMod(Mth.floor(y + 0.5 + tilt), SINTER.length)];
    }

    /** Mineral blocks the basin's own features lay, which later passes may build over like natural ground. */
    static boolean mineral(BlockState s) {
        return s.is(Blocks.CALCITE) || s.is(Blocks.WHITE_TERRACOTTA) || s.is(Blocks.YELLOW_TERRACOTTA)
                || s.is(Blocks.ORANGE_TERRACOTTA) || s.is(Blocks.TERRACOTTA) || s.is(Blocks.TUFF)
                || s.is(Blocks.SMOOTH_BASALT);
    }

    // ── survey ───────────────────────────────────────────────────────────────

    /** The current chunk's columns, index {@code (x - minX) * 16 + (z - minZ)}. */
    private static final class Survey {
        final int minX, minZ;
        final int[] kind = new int[256];
        /** The topmost solid block: dry ground, or the lake bed. */
        final int[] ground = new int[256];
        /** {@link #ground}, or the lake's top water block. */
        final int[] surface = new int[256];
        /** Claimed by a cascade already built in this chunk. */
        final boolean[] used = new boolean[256];

        Survey(int minX, int minZ) {
            this.minX = minX;
            this.minZ = minZ;
        }
    }

    private static boolean lakeWater(BlockState s) {
        return s.is(Blocks.WATER) && s.getFluidState().isSource();
    }

    private static Survey survey(WorldGenLevel level, ChunkPos chunk) {
        Survey s = new Survey(chunk.getMinBlockX(), chunk.getMinBlockZ());
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        boolean any = false;
        for (int c = 0; c < 256; c++) {
            int x = s.minX + (c >> 4), z = s.minZ + (c & 15);
            int g = ForodwaithDetail.top(level, x, z);
            s.ground[c] = g;
            s.surface[c] = g;
            s.kind[c] = BLOCKED;
            if (g <= level.getMinBuildHeight() + 2 || g + MAX_LAKE_DEPTH + 4 >= level.getMaxBuildHeight()) continue;
            if (ForodwaithDetail.biome(level, pos, x, g + 1, z) != ForodwaithBiome.FROSTFIRE_BASIN) continue;
            BlockState bed = level.getBlockState(pos.set(x, g, z));
            if (bed.hasBlockEntity() || !(ForodwaithDetail.natural(bed) || mineral(bed))) continue;
            BlockState above = level.getBlockState(pos.set(x, g + 1, z));
            if (lakeWater(above)) {
                int w = g + 1;
                while (w - g < MAX_LAKE_DEPTH && lakeWater(level.getBlockState(pos.set(x, w + 1, z)))) w++;
                if (!level.getBlockState(pos.set(x, w + 1, z)).isAir()) continue;
                s.kind[c] = LAKE;
                s.surface[c] = w;
            } else if (above.getFluidState().isEmpty() && !above.hasBlockEntity()) {
                s.kind[c] = DRY;
            } else {
                continue;
            }
            any = true;
        }
        return any ? s : null;
    }

    // ── place ────────────────────────────────────────────────────────────────

    @Override
    public boolean place(FeaturePlaceContext<Config> context) {
        WorldGenLevel level = context.level();
        RandomSource r = context.random();
        Config config = context.config();
        if (config.oneIn() > 1 && r.nextInt(config.oneIn()) != 0) return false;
        ChunkPos chunk = new ChunkPos(context.origin());
        if (ForodwaithDetail.hasStructure(level, chunk.x, chunk.z)) return false;
        Survey s = survey(level, chunk);
        if (s == null) return false;
        long seed = level.getSeed() ^ SALT;

        boolean changed = rimstone(level, s, seed);

        // Candidates: dry columns by the lake first, then any dry column
        int[] shore = new int[256], slope = new int[256];
        int ns = 0, nl = 0;
        for (int c = 0; c < 256; c++) {
            if (s.kind[c] != DRY) continue;
            if (nearestLake(s, c) >= 0) shore[ns++] = c;
            else slope[nl++] = c;
        }
        shuffle(shore, ns, r);
        shuffle(slope, nl, r);

        int max = config.maxCascades();
        int placed = 0;
        for (int t = 0; t < Math.min(ns, 10) && placed < max; t++) {
            int c = shore[t];
            if (s.used[c]) continue;
            if (shoreCascade(level, s, r, c)) {
                placed++;
                changed = true;
            }
        }
        int slopeMax = Math.min(max - placed, r.nextInt(3) == 0 ? 2 : 1);
        int slopes = 0;
        for (int t = 0; t < Math.min(nl, 8) && slopes < slopeMax; t++) {
            int c = slope[t];
            if (s.used[c]) continue;
            if (slopeCascade(level, s, r, c)) {
                slopes++;
                changed = true;
            }
        }
        return changed;
    }

    private static void shuffle(int[] a, int n, RandomSource r) {
        for (int i = n - 1; i > 0; i--) {
            int k = r.nextInt(i + 1);
            int t = a[i];
            a[i] = a[k];
            a[k] = t;
        }
    }

    /** The nearest lake column of the chunk within about three blocks of a column, or -1. */
    private static int nearestLake(Survey s, int c) {
        int ci = c >> 4, cj = c & 15;
        int best = -1;
        int bestD = Integer.MAX_VALUE;
        for (int di = -2; di <= 2; di++) {
            for (int dj = -2; dj <= 2; dj++) {
                int i = ci + di, j = cj + dj;
                if (i < 0 || j < 0 || i > 15 || j > 15) continue;
                int k = i * 16 + j;
                if (s.kind[k] != LAKE) continue;
                int d = di * di + dj * dj;
                if (d < bestD) {
                    bestD = d;
                    best = k;
                }
            }
        }
        return best;
    }

    // ── rimstone dams on the lake ────────────────────────────────────────────

    private static boolean rimstone(WorldGenLevel level, Survey s, long seed) {
        boolean changed = false;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int c = 0; c < 256; c++) {
            if (s.kind[c] != LAKE) continue;
            int g = s.ground[c], w = s.surface[c];
            if (w - g > 3) continue; // deep water stays open
            int x = s.minX + (c >> 4), z = s.minZ + (c & 15);
            double edge = cellEdge(seed, x, z);
            if (edge > 0.5) continue;
            if (ForodwaithDetail.value(seed + 1, x, z, 5.0) < 0.2) continue;  // spillways
            if (ForodwaithDetail.value(seed + 2, x, z, 32.0) < 0.3) continue; // open water between fields
            for (int y = g + 1; y <= w; y++) {
                level.setBlock(pos.set(x, y, z), y == w ? rimBlock(seed, x, z) : stain(seed, x, y, z, w), Block.UPDATE_CLIENTS);
            }
            if (edge < 0.22 && ForodwaithDetail.unit(ForodwaithDetail.hash(seed + 3, x, z)) < 0.25
                    && level.getBlockState(pos.set(x, w + 1, z)).isAir()) {
                level.setBlock(pos, CALCITE, Block.UPDATE_CLIENTS);
            }
            changed = true;
        }
        return changed;
    }

    /** Distance in blocks to the nearest edge of a jittered Voronoi tiling about 6.5 blocks across. */
    private static double cellEdge(long seed, int x, int z) {
        double size = 6.5;
        double fx = (x + 0.5) / size, fz = (z + 0.5) / size;
        int ci = Mth.floor(fx), cj = Mth.floor(fz);
        double d1 = Double.MAX_VALUE, d2 = Double.MAX_VALUE;
        for (int dj = -1; dj <= 1; dj++) {
            for (int di = -1; di <= 1; di++) {
                long h = ForodwaithDetail.hash(seed + 4, ci + di, cj + dj);
                double px = ci + di + 0.15 + 0.7 * ForodwaithDetail.unit(h);
                double pz = cj + dj + 0.15 + 0.7 * ForodwaithDetail.unit(ForodwaithDetail.mix(h));
                double d = (px - fx) * (px - fx) + (pz - fz) * (pz - fz);
                if (d < d1) {
                    d2 = d1;
                    d1 = d;
                } else if (d < d2) {
                    d2 = d;
                }
            }
        }
        return (Math.sqrt(d2) - Math.sqrt(d1)) * 0.5 * size;
    }

    // ── cascades ─────────────────────────────────────────────────────────────

    /** A chain of pool centres in chunk-local block coordinates, lowest first, each a level above the last. */
    private record Chain(double[] x, double[] z, double[] radius, long noise, int count) {}

    private static Chain chain(RandomSource r, double sx, double sz, double angle, double r0, int count) {
        double[] px = new double[count], pz = new double[count], pr = new double[count];
        px[0] = sx;
        pz[0] = sz;
        pr[0] = r0;
        for (int i = 1; i < count; i++) {
            pr[i] = i == count - 1 ? 1.8 + r.nextDouble() * 0.7 : 1.3 + r.nextDouble() * 0.8;
            double a = angle + (r.nextDouble() - 0.5) * 1.0;
            double step = pr[i - 1] + pr[i] + 0.4;
            px[i] = px[i - 1] + Math.cos(a) * step;
            pz[i] = pz[i - 1] + Math.sin(a) * step;
        }
        return new Chain(px, pz, pr, r.nextLong(), count);
    }

    /** Pools climbing away from the lake from a shore column; the lowest is one above the lake. */
    private static boolean shoreCascade(WorldGenLevel level, Survey s, RandomSource r, int c) {
        int lake = nearestLake(s, c);
        if (lake < 0) return false;
        double ux = (c >> 4) - (lake >> 4), uz = (c & 15) - (lake & 15);
        double len = Math.sqrt(ux * ux + uz * uz);
        ux /= len;
        uz /= len;
        double r0 = 1.3 + r.nextDouble() * 0.7;
        double sx = (lake >> 4) + 0.5 + ux * (r0 + 0.9);
        double sz = (lake & 15) + 0.5 + uz * (r0 + 0.9);
        Chain chain = chain(r, sx, sz, Math.atan2(uz, ux), r0, 2 + r.nextInt(3));
        int base = s.surface[lake] + 1;
        for (int n = chain.count(); n >= 1; n--) {
            if (build(level, s, chain, n, base)) return true;
        }
        return false;
    }

    /** Pools climbing the local slope from a dry column, the lowest at that column's ground. */
    private static boolean slopeCascade(WorldGenLevel level, Survey s, RandomSource r, int c) {
        int ci = c >> 4, cj = c & 15;
        double gx = s.surface[Math.min(15, ci + 2) * 16 + cj] - s.surface[Math.max(0, ci - 2) * 16 + cj];
        double gz = s.surface[ci * 16 + Math.min(15, cj + 2)] - s.surface[ci * 16 + Math.max(0, cj - 2)];
        double angle = gx * gx + gz * gz > 0.5 ? Math.atan2(gz, gx) : r.nextDouble() * Math.PI * 2.0;
        double r0 = 1.4 + r.nextDouble() * 0.7;
        Chain chain = chain(r, ci + 0.5, cj + 0.5, angle, r0, 2 + r.nextInt(2));
        int base = s.ground[c];
        for (int n = chain.count(); n >= 2; n--) {
            if (build(level, s, chain, n, base)) return true;
        }
        return false;
    }

    /** Lays out, plans, verifies and (if all is well) builds the first {@code n} pools of a chain. */
    private static boolean build(WorldGenLevel level, Survey s, Chain chain, int n, int base) {
        // Which pool's water each cell is
        int[] owner = new int[256];
        double[] depthT = new double[256];
        for (int c = 0; c < 256; c++) {
            int i = c >> 4, j = c & 15;
            owner[c] = NONE;
            double best = 1.0;
            for (int p = 0; p < n; p++) {
                double dx = i + 0.5 - chain.x()[p], dz = j + 0.5 - chain.z()[p];
                double dist = Math.sqrt(dx * dx + dz * dz);
                if (dist >= chain.radius()[p] * 1.08) continue; // beyond the widest wobble
                double wobble = 1.0 + 0.16 * (ForodwaithDetail.value(chain.noise() + p, i, j, 2.5) - 0.5);
                double t = dist / (chain.radius()[p] * wobble);
                if (t < best) {
                    best = t;
                    owner[c] = p;
                }
            }
            depthT[c] = best;
            // No water on the chunk's edge, in the lake or on blocked ground; such cells become rim (or fail)
            if (owner[c] >= 0 && (s.kind[c] != DRY || s.used[c] || i == 0 || j == 0 || i == 15 || j == 15)) {
                owner[c] = NONE;
            }
        }
        // A lower pool's cell touching a higher pool's water becomes rim
        int[] cell = owner.clone();
        for (int c = 0; c < 256; c++) {
            if (owner[c] < 0) continue;
            if (touches(owner, c, owner[c])) cell[c] = RIM;
        }
        // Everything round the water is rim, up to the highest water it holds
        int[] rimTop = new int[256];
        int[] waterCells = new int[n];
        for (int c = 0; c < 256; c++) {
            if (cell[c] >= 0) {
                waterCells[cell[c]]++;
                continue;
            }
            int high = Integer.MIN_VALUE;
            int ci = c >> 4, cj = c & 15;
            for (int di = -1; di <= 1; di++) {
                for (int dj = -1; dj <= 1; dj++) {
                    int i = ci + di, j = cj + dj;
                    if (i < 0 || j < 0 || i > 15 || j > 15) continue;
                    int k = cell[i * 16 + j];
                    if (k >= 0) high = Math.max(high, base + k);
                }
            }
            if (cell[c] == RIM) high = Math.max(high, base + owner[c]);
            if (high == Integer.MIN_VALUE) continue;
            cell[c] = RIM;
            rimTop[c] = high;
        }
        for (int p = 0; p < n; p++) {
            if (waterCells[p] < 2) return false;
        }

        // Plan every block against the world
        Plan plan = new Plan(level);
        BlockPos.MutableBlockPos pos = plan.pos;
        Long2ObjectLinkedOpenHashMap<BlockState> water = new Long2ObjectLinkedOpenHashMap<>();
        long noise = chain.noise();
        for (int c = 0; c < 256; c++) {
            if (cell[c] == NONE) continue;
            if (s.kind[c] == BLOCKED || s.used[c]) return false;
            int x = s.minX + (c >> 4), z = s.minZ + (c & 15);
            int g = s.ground[c];

            if (cell[c] == RIM) {
                int t = rimTop[c];
                if (s.kind[c] == LAKE) {
                    // Built up out of the lake bed, never lower than the lake's surface
                    if (t < s.surface[c] || t - g > MAX_LAKE_FILL) return false;
                    for (int y = g + 1; y <= t; y++) {
                        if (!plan.put(x, y, z, y == t ? rimBlock(noise, x, z) : stain(noise, x, y, z, t), true)) return false;
                    }
                    continue;
                }
                if (g > t + MAX_CUT || g < t - MAX_RAISE) return false;
                for (int y = Math.min(g + 1, t - 3); y <= t; y++) {
                    if (y == t) {
                        if (!plan.put(x, y, z, rimBlock(noise, x, z), false)) return false;
                    } else if (y > g) {
                        if (!plan.put(x, y, z, stain(noise, x, y, z, t), false)) return false;
                    } else if (!plan.solidOr(x, y, z, stain(noise, x, y, z, t))) {
                        return false;
                    }
                }
                if (!plan.clear(x, t + 1, z, Math.max(g, t) + 2)) return false;
                continue;
            }

            int p = cell[c];
            int w = base + p;
            boolean vent = p == n - 1;
            double t = depthT[c];
            int depth = vent ? (t < 0.38 ? 3 : t < 0.72 ? 2 : 1) : (t < 0.55 ? 2 : 1);
            int floor = w - depth;
            if (g > w + MAX_CUT || g < floor - MAX_RAISE) return false;
            BlockState lining = vent
                    ? (depth == 3 ? Blocks.SMOOTH_BASALT : depth == 2 ? Blocks.TUFF : Blocks.CALCITE).defaultBlockState()
                    : CALCITE;
            // Solid from natural ground up to the floor, so no water ever hangs over air
            for (int y = Math.min(g, floor); y <= floor; y++) {
                if (!plan.put(x, y, z, y == floor ? lining : CALCITE, false)) return false;
            }
            for (int y = floor + 1; y <= w; y++) {
                BlockState there = level.getBlockState(pos.set(x, y, z));
                if (!there.getFluidState().isEmpty() || there.hasBlockEntity()) return false;
                if (!(ForodwaithDetail.free(there) || ForodwaithDetail.natural(there) || mineral(there))) return false;
                if (!level.ensureCanWrite(pos)) return false;
                water.put(BlockPos.asLong(x, y, z), WATER);
            }
            if (!plan.clear(x, w + 1, z, Math.max(g, w) + 2)) return false;
        }
        if (water.isEmpty()) return false;

        // Verify: every water block held on all sides and below; no planned air beside or under any fluid
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        for (long key : water.keySet()) {
            int x = BlockPos.getX(key), y = BlockPos.getY(key), z = BlockPos.getZ(key);
            if (!holds(level, plan, water, x, y - 1, z, at)) return false;
            for (Direction d : Direction.Plane.HORIZONTAL) {
                if (!holds(level, plan, water, x + d.getStepX(), y, z + d.getStepZ(), at)) return false;
            }
        }
        for (Long2ObjectMap.Entry<BlockState> e : plan.blocks.long2ObjectEntrySet()) {
            if (!e.getValue().isAir()) continue;
            long key = e.getLongKey();
            int x = BlockPos.getX(key), y = BlockPos.getY(key), z = BlockPos.getZ(key);
            if (wet(level, plan, water, x, y + 1, z, at)) return false;
            for (Direction d : Direction.Plane.HORIZONTAL) {
                if (wet(level, plan, water, x + d.getStepX(), y, z + d.getStepZ(), at)) return false;
            }
        }

        // Build: solids and air first, water last
        plan.write();
        for (Long2ObjectMap.Entry<BlockState> e : water.long2ObjectEntrySet()) {
            long key = e.getLongKey();
            at.set(BlockPos.getX(key), BlockPos.getY(key), BlockPos.getZ(key));
            level.setBlock(at, e.getValue(), Block.UPDATE_CLIENTS);
        }
        for (int c = 0; c < 256; c++) {
            if (cell[c] != NONE) s.used[c] = true;
        }
        return true;
    }

    /** Whether a cell owned by pool {@code p} touches (8-neighbour) water of a higher pool. */
    private static boolean touches(int[] owner, int c, int p) {
        int ci = c >> 4, cj = c & 15;
        for (int di = -1; di <= 1; di++) {
            for (int dj = -1; dj <= 1; dj++) {
                int i = ci + di, j = cj + dj;
                if (i < 0 || j < 0 || i > 15 || j > 15) continue;
                if (owner[i * 16 + j] > p) return true;
            }
        }
        return false;
    }

    /** Planned water, or a solid block (planned or already there). */
    private static boolean holds(WorldGenLevel level, Plan plan, Long2ObjectLinkedOpenHashMap<BlockState> water,
                                 int x, int y, int z, BlockPos.MutableBlockPos at) {
        long key = BlockPos.asLong(x, y, z);
        if (water.containsKey(key)) return true;
        BlockState state = plan.blocks.get(key);
        if (state == null) state = level.getBlockState(at.set(x, y, z));
        return !state.isAir() && state.getFluidState().isEmpty() && state.blocksMotion();
    }

    /** Planned water, or a fluid already there that the plan doesn't replace. */
    private static boolean wet(WorldGenLevel level, Plan plan, Long2ObjectLinkedOpenHashMap<BlockState> water,
                               int x, int y, int z, BlockPos.MutableBlockPos at) {
        long key = BlockPos.asLong(x, y, z);
        if (water.containsKey(key)) return true;
        if (plan.blocks.containsKey(key)) return false;
        return !level.getBlockState(at.set(x, y, z)).getFluidState().isEmpty();
    }

    /** A rim's top: calcite, here and there stained. */
    private static BlockState rimBlock(long noise, int x, int z) {
        double n = ForodwaithDetail.value(noise ^ 0x2545F4914F6CDD1DL, x, z, 3.0);
        return (n > 0.72 ? Blocks.WHITE_TERRACOTTA : Blocks.CALCITE).defaultBlockState();
    }

    /** A rim's face below its top: bands of mineral staining down the step. */
    private static BlockState stain(long noise, int x, int y, int z, int top) {
        int below = top - y;
        double n = ForodwaithDetail.value(noise ^ 0x9E3779B97F4A7C15L, x + y * 3, z - y * 2, 2.0);
        if (below <= 1) return (n > 0.45 ? Blocks.WHITE_TERRACOTTA : Blocks.CALCITE).defaultBlockState();
        if (below == 2) return (n > 0.4 ? Blocks.YELLOW_TERRACOTTA : Blocks.WHITE_TERRACOTTA).defaultBlockState();
        return (n > 0.35 ? Blocks.ORANGE_TERRACOTTA : Blocks.YELLOW_TERRACOTTA).defaultBlockState();
    }

    /** The solid and air part of a cascade, checked as it is planned. */
    private static final class Plan {
        final WorldGenLevel level;
        final Long2ObjectLinkedOpenHashMap<BlockState> blocks = new Long2ObjectLinkedOpenHashMap<>();
        final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        Plan(WorldGenLevel level) {
            this.level = level;
        }

        /**
         * Plans a solid block over free room, natural ground or the basin's minerals; with
         * {@code lake}, also over a lake's still water (a rim rising out of the lake).
         */
        boolean put(int x, int y, int z, BlockState state, boolean lake) {
            pos.set(x, y, z);
            if (y <= level.getMinBuildHeight() || y >= level.getMaxBuildHeight()) return false;
            BlockState there = level.getBlockState(pos);
            if (there.hasBlockEntity()) return false;
            boolean fluid = !there.getFluidState().isEmpty();
            if (fluid && !(lake && lakeWater(there))) return false;
            if (!fluid && !(ForodwaithDetail.free(there) || ForodwaithDetail.natural(there) || mineral(there))) return false;
            if (!level.ensureCanWrite(pos)) return false;
            blocks.put(BlockPos.asLong(x, y, z), state);
            return true;
        }

        /** Keeps a solid block below the ground as it is, or fills a hollow (air, snow, a plant) with {@code fill}. */
        boolean solidOr(int x, int y, int z, BlockState fill) {
            pos.set(x, y, z);
            if (y <= level.getMinBuildHeight()) return false;
            BlockState there = level.getBlockState(pos);
            if (!there.getFluidState().isEmpty() || there.hasBlockEntity()) return false;
            if (!there.isAir() && there.blocksMotion()) return true;
            if (!ForodwaithDetail.free(there) || !level.ensureCanWrite(pos)) return false;
            blocks.put(BlockPos.asLong(x, y, z), fill);
            return true;
        }

        /** Plans air from {@code from} to {@code to}, over natural ground, minerals, snow and plants only. */
        boolean clear(int x, int from, int z, int to) {
            for (int y = from; y <= to && y < level.getMaxBuildHeight(); y++) {
                pos.set(x, y, z);
                BlockState there = level.getBlockState(pos);
                if (there.isAir()) continue;
                if (!there.getFluidState().isEmpty() || there.hasBlockEntity()) return false;
                if (!(ForodwaithDetail.free(there) || ForodwaithDetail.natural(there) || mineral(there))) return false;
                if (!level.ensureCanWrite(pos)) return false;
                blocks.put(BlockPos.asLong(x, y, z), Blocks.AIR.defaultBlockState());
            }
            return true;
        }

        void write() {
            BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
            for (Long2ObjectMap.Entry<BlockState> e : blocks.long2ObjectEntrySet()) {
                long key = e.getLongKey();
                at.set(BlockPos.getX(key), BlockPos.getY(key), BlockPos.getZ(key));
                level.setBlock(at, e.getValue(), Block.UPDATE_CLIENTS);
            }
        }
    }
}
