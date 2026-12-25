package com.lotrmod.worldgen.feature;

import com.lotrmod.worldgen.Region;
import com.lotrmod.worldgen.RegionMapLoader;
import com.lotrmod.worldgen.forodwaith.ForodwaithBiome;
import com.lotrmod.worldgen.forodwaith.ForodwaithGeography;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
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
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.FeatureConfiguration;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * {@code lotrmod:forodwaith_ruin} — the ruins of the old northern realm.
 *
 * <p><b>Siting.</b> The world is cut into square cells ({@code cell} blocks, rounded down
 * to whole chunks). Each cell has {@code attempts} seeded candidate sites, always 6..9
 * blocks into a chunk on both axes. The first candidate that {@link ForodwaithGeography}
 * puts in the kind's biome (at the site and four probes {@code probe} blocks out) owns
 * the cell; only the chunk holding that site builds, so there is at most one ruin per
 * cell, and the choice depends only on the world seed and the maps, never on which
 * chunk generated first. Every block lies within {@value #REACH} blocks of the site, so
 * the whole ruin stays inside the 3x3 chunks a feature may write to.
 *
 * <p><b>Safety.</b> The ground of every column used is surveyed first (natural ground
 * only, no fluids, no block entities, the correct biome per column). The main body is
 * planned in full and checked block by block (replaceable above ground, natural ground
 * for the single foundation course one block down, writable, and no structure start or
 * reference in any touched chunk) before anything is written; if any check fails nothing
 * is placed. Smaller fragments are planned and checked the same way, each on its own,
 * and are dropped individually if they do not fit. Nothing is ever placed into a fluid,
 * a block entity or another non-replaceable block.
 *
 * <ul>
 *   <li>{@code forgotten_arcade} (Forgotten Icefields): a stone-brick hall about 24x11.
 *       A two-thick arcade of four round-headed bays (piers 2 wide, openings 3 wide and
 *       6 high, upside-down stair springers, chiseled keystones) runs from a tall
 *       gable end with an arched window (up to 13 courses) and crumbles in steps
 *       towards the far end; the opposite side and end walls are reduced to one or two
 *       courses with gaps; a one-course cobble and brick plinth steps out along the
 *       arcade and gable. Wall tops are set from the mean ground level, so on a slope
 *       the uphill side is buried and the downhill side shows its foundation.
 *       Around it, three of: a low rectangular foundation outline, a broken pier with
 *       its arch springing, and fallen blocks. Snow blocks drift against the foot of
 *       the taller walls and into the arch openings, and every new top surface gets the
 *       same single snow layer {@code freeze_top_layer} would give it, so the result is
 *       identical whichever chunk froze first.</li>
 *   <li>{@code pale_rubble} (The Pale Wastes): no arches and nothing over three blocks
 *       high. A truncated tuff-brick and cobbled-deepslate stub with a stepped broken top,
 *       a toppled line of drums half sunk into the ground, a one-course foundation corner
 *       and a few loose blocks and slabs, all within six blocks of the site.</li>
 * </ul>
 *
 * <pre>{"type": "lotrmod:forodwaith_ruin", "config": {"kind": "forgotten_arcade", "cell": 320, "attempts": 6}}</pre>
 */
public final class ForodwaithRuinFeature extends Feature<ForodwaithRuinFeature.Config> {
    /** Furthest any block lies from the site, on either axis. */
    private static final int REACH = 20;
    private static final int SPAN = REACH * 2 + 1;
    private static final int UNSURVEYED = Integer.MIN_VALUE;
    private static final int UNUSABLE = Integer.MIN_VALUE + 1;
    /** Most the ground may rise and fall under the Forgotten hall. */
    private static final int HALL_RELIEF = 5;
    /** How far down from the heightmap a survey looks for ground. */
    private static final int SURVEY_DEPTH = 20;

    public enum Kind implements StringRepresentable {
        FORGOTTEN_ARCADE("forgotten_arcade", ForodwaithBiome.FORGOTTEN_ICEFIELDS, 14, 0x3C6EF372FE94F82BL),
        PALE_RUBBLE("pale_rubble", ForodwaithBiome.PALE_WASTES, 6, 0xA54FF53A5F1D36F1L);

        public static final Codec<Kind> CODEC = StringRepresentable.fromEnum(Kind::values);
        private final String name;
        private final ForodwaithBiome biome;
        private final int probe;
        private final long salt;

        Kind(String name, ForodwaithBiome biome, int probe, long salt) {
            this.name = name;
            this.biome = biome;
            this.probe = probe;
            this.salt = salt;
        }

        @Override
        public String getSerializedName() {
            return name;
        }
    }

    /**
     * {@code kind}: forgotten_arcade (default) or pale_rubble.
     * {@code cell}: side of the square each ruin is chosen from, in blocks (whole chunks, at least 4).
     * {@code attempts}: candidate sites tried per cell.
     */
    public record Config(Kind kind, int cell, int attempts) implements FeatureConfiguration {
        public static final Codec<Config> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Kind.CODEC.optionalFieldOf("kind", Kind.FORGOTTEN_ARCADE).forGetter(Config::kind),
                Codec.intRange(64, 4096).optionalFieldOf("cell", 320).forGetter(Config::cell),
                Codec.intRange(1, 16).optionalFieldOf("attempts", 6).forGetter(Config::attempts)
        ).apply(instance, Config::new));
    }

    public ForodwaithRuinFeature(Codec<Config> codec) {
        super(codec);
    }

    private record Site(int x, int z, int rotation, boolean mirror, long seed) {}

    @Override
    public boolean place(FeaturePlaceContext<Config> context) {
        if (!ForodwaithGeography.isReady() || !RegionMapLoader.isLoaded()) return false;
        WorldGenLevel level = context.level();
        Config config = context.config();
        Kind kind = config.kind();
        ChunkPos chunk = new ChunkPos(context.origin());
        long seed = level.getSeed() ^ kind.salt;
        int cellChunks = Math.max(4, config.cell() >> 4);
        int cellX = Math.floorDiv(chunk.x, cellChunks);
        int cellZ = Math.floorDiv(chunk.z, cellChunks);

        // Cheap arithmetic first: almost every chunk holds no candidate at all.
        boolean any = false;
        for (int k = 0; k < config.attempts() && !any; k++) {
            any = inChunk(site(seed, cellChunks, cellX, cellZ, k), chunk);
        }
        if (!any) return false;

        // The first plausible candidate owns the cell; build only if it lies here.
        for (int k = 0; k < config.attempts(); k++) {
            Site s = site(seed, cellChunks, cellX, cellZ, k);
            if (!plausible(kind, s)) continue;
            if (!inChunk(s, chunk)) return false;
            Ruin ruin = new Ruin(level, kind, s, chunk);
            return kind == Kind.FORGOTTEN_ARCADE ? ruin.hall() : ruin.rubble();
        }
        return false;
    }

    private static boolean inChunk(Site s, ChunkPos chunk) {
        return (s.x() >> 4) == chunk.x && (s.z() >> 4) == chunk.z;
    }

    private static Site site(long seed, int cellChunks, int cellX, int cellZ, int k) {
        long h = mix(seed, cellX, cellZ, k);
        int inset = Math.max(1, cellChunks / 8);
        int span = Math.max(1, cellChunks - 2 * inset);
        int chunkX = cellX * cellChunks + inset + (int) Math.floorMod(h, (long) span);
        int chunkZ = cellZ * cellChunks + inset + (int) Math.floorMod(h >>> 21, (long) span);
        int x = (chunkX << 4) + 6 + (int) ((h >>> 42) & 3);
        int z = (chunkZ << 4) + 6 + (int) ((h >>> 44) & 3);
        return new Site(x, z, (int) ((h >>> 46) & 3), ((h >>> 48) & 1) != 0, mix(h, x, z, 0x5EED));
    }

    /** Whether the maps put the site and its probes in the kind's biome. */
    private static boolean plausible(Kind kind, Site s) {
        int r = kind.probe;
        int[][] probes = {{0, 0}, {r, 0}, {-r, 0}, {0, r}, {0, -r}};
        for (int[] p : probes) {
            int x = s.x() + p[0];
            int z = s.z() + p[1];
            if (RegionMapLoader.getRegion(x, z) != Region.FORODWAITH) return false;
            if (ForodwaithGeography.biome(x, z) != kind.biome) return false;
        }
        return true;
    }

    private static long mix(long seed, long a, long b, long c) {
        long h = seed ^ (a * 0x9E3779B97F4A7C15L) ^ (b * 0xC2B2AE3D27D4EB4FL) ^ (c * 0x165667B19E3779F9L);
        h = (h ^ (h >>> 30)) * 0xBF58476D1CE4E5B9L;
        h = (h ^ (h >>> 27)) * 0x94D049BB133111EBL;
        return h ^ (h >>> 31);
    }

    private static double unit(long h) {
        return (h >>> 11) * 0x1.0p-53;
    }

    /** Untouched ground a ruin may stand on and set its foundation course into. */
    private static boolean ground(BlockState s) {
        return s.is(Blocks.SNOW_BLOCK) || s.is(BlockTags.BASE_STONE_OVERWORLD) || s.is(BlockTags.DIRT)
                || s.is(Blocks.GRAVEL) || s.is(Blocks.CALCITE) || s.is(Blocks.PACKED_ICE) || s.is(Blocks.BLUE_ICE)
                || s.is(Blocks.COBBLED_DEEPSLATE) || s.is(Blocks.LIGHT_GRAY_TERRACOTTA)
                || s.is(Blocks.SMOOTH_BASALT)
                // The Forgotten Icefields' own surface speckle
                || s.is(Blocks.CRACKED_STONE_BRICKS);
    }

    private static boolean replaceable(BlockState s) {
        return s.isAir() || (s.canBeReplaced() && s.getFluidState().isEmpty() && !s.hasBlockEntity());
    }

    private static long column(int x, int z) {
        return ChunkPos.asLong(x, z);
    }

    /** Blocks to write, checked together before any is. */
    private static final class Plan {
        final Map<Long, BlockState> blocks = new LinkedHashMap<>();
    }

    private static final class Ruin {
        private static final int[][] SLOTS = {{-4, 12}, {6, -13}, {17, 1}, {-17, 0}};

        private final WorldGenLevel level;
        private final Site site;
        private final ChunkPos chunk;
        private final ResourceKey<Biome> biome;
        private final RandomSource random;
        private final int[] floors = new int[SPAN * SPAN];
        private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        /** Highest block written in each column. */
        private final Map<Long, Integer> tops = new LinkedHashMap<>();

        Ruin(WorldGenLevel level, Kind kind, Site site, ChunkPos chunk) {
            this.level = level;
            this.site = site;
            this.chunk = chunk;
            this.biome = kind.biome.key();
            this.random = RandomSource.create(site.seed());
            Arrays.fill(floors, UNSURVEYED);
        }

        // ------------------------------------------------------------ local frame

        private int dx(int u, int v) {
            int w = site.mirror() ? -v : v;
            return switch (site.rotation()) {
                case 0 -> u;
                case 1 -> -w;
                case 2 -> -u;
                default -> w;
            };
        }

        private int dz(int u, int v) {
            int w = site.mirror() ? -v : v;
            return switch (site.rotation()) {
                case 0 -> w;
                case 1 -> u;
                case 2 -> -w;
                default -> -u;
            };
        }

        private int x(int u, int v) {
            return site.x() + dx(u, v);
        }

        private int z(int u, int v) {
            return site.z() + dz(u, v);
        }

        /** The world direction of a local step. */
        private Direction facing(int du, int dv) {
            int fx = dx(du, dv);
            int fz = dz(du, dv);
            if (fx > 0) return Direction.EAST;
            if (fx < 0) return Direction.WEST;
            return fz > 0 ? Direction.SOUTH : Direction.NORTH;
        }

        private double roll(int a, int b, int c, int salt) {
            return unit(mix(site.seed() + salt * 0x632BE59BD9B4E019L, a, b, c));
        }

        private void put(Plan plan, int u, int y, int v, BlockState state) {
            plan.blocks.put(BlockPos.asLong(x(u, v), y, z(u, v)), state);
        }

        // ------------------------------------------------------------ survey

        private int floor(int u, int v) {
            return floorAt(x(u, v), z(u, v));
        }

        /** First free y above natural ground in this column, or UNUSABLE. */
        private int floorAt(int x, int z) {
            int ox = x - site.x();
            int oz = z - site.z();
            if (Math.abs(ox) > REACH || Math.abs(oz) > REACH) return UNUSABLE;
            int i = (ox + REACH) * SPAN + oz + REACH;
            if (floors[i] == UNSURVEYED) floors[i] = survey(x, z);
            return floors[i];
        }

        private int survey(int x, int z) {
            if (Math.abs((x >> 4) - chunk.x) > 1 || Math.abs((z >> 4) - chunk.z) > 1) return UNUSABLE;
            BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
            int top = Math.max(level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z),
                    level.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z)) + 3;
            top = Math.min(top, level.getMaxBuildHeight() - 1);
            int bottom = Math.max(level.getMinBuildHeight() + 2, top - SURVEY_DEPTH);
            for (int y = top; y > bottom; y--) {
                BlockState s = level.getBlockState(at.set(x, y, z));
                if (!s.getFluidState().isEmpty() || s.hasBlockEntity()) return UNUSABLE;
                if (s.isAir() || s.canBeReplaced()) continue;
                if (!ground(s) || !s.isCollisionShapeFullBlock(level, at)) return UNUSABLE;
                if (!level.getBiome(at.set(x, y + 1, z)).is(biome)) return UNUSABLE;
                return y + 1;
            }
            return UNUSABLE;
        }

        // ------------------------------------------------------------ check and write

        private boolean valid(Plan plan) {
            if (plan.blocks.isEmpty()) return false;
            Set<Long> chunks = new HashSet<>();
            for (Map.Entry<Long, BlockState> e : plan.blocks.entrySet()) {
                long key = e.getKey();
                int x = BlockPos.getX(key);
                int y = BlockPos.getY(key);
                int z = BlockPos.getZ(key);
                int f = floorAt(x, z);
                if (f == UNUSABLE || y < f - 1) return false;
                if (y <= level.getMinBuildHeight() || y >= level.getMaxBuildHeight()) return false;
                pos.set(x, y, z);
                if (!level.ensureCanWrite(pos)) return false;
                BlockState state = level.getBlockState(pos);
                if (state.hasBlockEntity() || !state.getFluidState().isEmpty()) return false;
                if (y < f ? !ground(state) : !replaceable(state)) return false;
                chunks.add(ChunkPos.asLong(x >> 4, z >> 4));
            }
            for (long c : chunks) {
                ChunkAccess access = level.getChunk(ChunkPos.getX(c), ChunkPos.getZ(c));
                if (!access.getAllStarts().isEmpty() || !access.getAllReferences().isEmpty()) return false;
            }
            return true;
        }

        private boolean commit(Plan plan) {
            boolean placed = false;
            for (Map.Entry<Long, BlockState> e : plan.blocks.entrySet()) {
                long key = e.getKey();
                pos.set(BlockPos.getX(key), BlockPos.getY(key), BlockPos.getZ(key));
                placed |= level.setBlock(pos, e.getValue(), Block.UPDATE_CLIENTS);
                tops.merge(column(pos.getX(), pos.getZ()), pos.getY(), Math::max);
            }
            return placed;
        }

        private boolean tryCommit(Plan plan) {
            return plan != null && valid(plan) && commit(plan);
        }

        // ============================================================ Forgotten Icefields

        boolean hall() {
            int low = Integer.MAX_VALUE;
            int high = Integer.MIN_VALUE;
            long sum = 0;
            int count = 0;
            for (int u = -13; u <= 12; u++) {
                for (int v = -6; v <= 6; v++) {
                    int f = floor(u, v);
                    if (f == UNUSABLE) return false;
                    low = Math.min(low, f);
                    high = Math.max(high, f);
                    sum += f;
                    count++;
                }
            }
            if (high - low > HALL_RELIEF) return false;
            int base = (int) Math.round((double) sum / count);
            if (base - 2 <= level.getMinBuildHeight() || base + 16 >= level.getMaxBuildHeight()) return false;

            Plan hall = new Plan();
            List<int[]> archDrifts = new ArrayList<>();
            arcade(hall, archDrifts, base);
            int gableSide = gable(hall, base);
            sideWall(hall, base, gableSide);
            endWall(hall, base);
            nave(hall, base);
            for (int u = -13; u <= 11; u++) plinth(hall, u, -6, base);
            for (int v = -5; v <= 6; v++) plinth(hall, -13, v, base);
            if (!valid(hall)) return false;
            commit(hall);

            satellites();

            // Snow heaped into the arch openings, where they stand near the ground.
            for (int[] cell : archDrifts) {
                int f = floorAt(cell[0], cell[1]);
                if (f == UNUSABLE || f < base || f > base + 2) continue;
                if (roll(cell[0], f, cell[1], 18) < 0.7) snowBlock(cell[0], f, cell[1]);
            }
            wrapInSnow();
            return true;
        }

        /** The two-thick arcade along v = -5 (outer) and v = -4, u from -10 to 11. */
        private void arcade(Plan plan, List<int[]> drifts, int base) {
            final int nominal = 8;
            int collapseFrom = -2 + random.nextInt(4);
            double slope = 0.6 + 0.25 * random.nextDouble();
            int notchBay = random.nextInt(3);
            int[][] heights = new int[2][22];
            for (int i = 0; i < 22; i++) {
                int u = i - 10;
                int t = nominal;
                if (u > collapseFrom) {
                    t = nominal - (int) Math.floor((u - collapseFrom) * slope);
                    t += (int) Math.floor(roll(u, 0, 0, 1) * 3.0) - 1;
                }
                heights[1][i] = Math.max(-1, Math.min(nominal, t));
                int outer = t - (t < nominal && roll(u, 0, 0, 2) < 0.5 ? 1 : 0);
                heights[0][i] = Math.max(-1, Math.min(nominal, outer));
            }

            // An arch stands only while both its piers reach above the crown.
            for (int[] t : heights) {
                for (int bay = 0; bay < 4; bay++) {
                    int left = t[5 * bay + 1];
                    int right = t[5 * bay + 5];
                    boolean intact = left >= 6 && right >= 6;
                    for (int o = 0; o < 3; o++) {
                        int i = 5 * bay + 2 + o;
                        if (!intact) {
                            t[i] = -1;
                            continue;
                        }
                        int own = t[i];
                        if (bay == notchBay && o != 1) own = Math.min(own, nominal - 1);
                        t[i] = Math.max(6, Math.min(own, Math.min(left, right)));
                    }
                }
            }

            for (int layer = 0; layer < 2; layer++) {
                int v = layer == 0 ? -5 : -4;
                for (int i = 0; i < 22; i++) {
                    int u = i - 10;
                    int top = heights[layer][i];
                    int bay = i / 5;
                    int o = i % 5;
                    boolean opening = bay < 4 && o >= 2;
                    int oc = o - 2;
                    int openTo = !opening ? -1 : oc == 1 ? 5 : 3;
                    wall(plan, u, v, base, top, 0, openTo, nominal);
                    if (opening) {
                        drifts.add(new int[] {x(u, v), z(u, v)});
                        if (top >= 6) {
                            if (oc != 1) {
                                put(plan, u, base + 4, v, springer(facing(oc == 0 ? -1 : 1, 0)));
                            } else if (layer == 0) {
                                put(plan, u, base + 6, v, Blocks.CHISELED_STONE_BRICKS.defaultBlockState());
                            }
                        }
                    } else {
                        taper(plan, u, v, base, top, nominal, 0.35);
                    }
                }
            }
        }

        /** The gable end, u = -12 (outer) and -11, with its arched window; returns its broken side. */
        private int gable(Plan plan, int base) {
            int side = random.nextBoolean() ? 1 : -1;
            for (int v = -5; v <= 5; v++) {
                int peak = 8 + Math.max(0, 4 - Math.abs(v));
                int reach = v * side;
                int broken = reach >= 2 ? (reach - 1) * 2 + (roll(0, v, 0, 3) < 0.5 ? 1 : 0) : 0;
                boolean window = Math.abs(v) <= 1;
                for (int u = -12; u <= -11; u++) {
                    int top = peak - broken - (u == -12 && broken > 0 && roll(u, v, 0, 4) < 0.5 ? 1 : 0);
                    top = Math.max(-1, top);
                    wall(plan, u, v, base, top, window ? 2 : 0, window ? (v == 0 ? 8 : 6) : -1, peak);
                    if (window && v != 0) {
                        put(plan, u, base + 7, v, springer(facing(0, v)));
                    } else if (window && u == -12) {
                        put(plan, u, base + 9, v, Blocks.CHISELED_STONE_BRICKS.defaultBlockState());
                    }
                    if (broken > 0) taper(plan, u, v, base, top, peak, 0.35);
                }
            }
            return side;
        }

        /** The far long wall, v = 5: a stub by the gable and a pier base, the rest one or two courses. */
        private void sideWall(Plan plan, int base, int gableSide) {
            int start = gableSide > 0 ? 2 : 6;
            for (int u = -10; u <= 11; u++) {
                double r = roll(u, 5, 0, 6);
                int top;
                if (u <= -8) top = start - 2 * (u + 10) - (r < 0.5 ? 0 : 1);
                else if (u == 0 || u == 1) top = 2 + (r < 0.5 ? 1 : 0);
                else top = r < 0.38 ? -1 : r < 0.8 ? 0 : 1;
                top = Math.max(-1, top);
                wall(plan, u, 5, base, top, 0, -1, 8);
                taper(plan, u, 5, base, top, 8, 0.3);
            }
        }

        /** The far end, u = 11: little more than its foundation. */
        private void endWall(Plan plan, int base) {
            for (int v = -3; v <= 4; v++) {
                double r = roll(11, v, 0, 7);
                int top = r < 0.3 ? -1 : r < 0.85 ? 0 : 1;
                wall(plan, 11, v, base, top, 0, -1, 8);
            }
        }

        /** Bases of the columns that once stood down the middle of the hall. */
        private void nave(Plan plan, int base) {
            for (int u : new int[] {-6, -1, 4}) {
                int top = (int) Math.floor(roll(u, 0, 1, 8) * 3.0);
                wall(plan, u, 0, base, top, 0, -1, 4);
                taper(plan, u, 0, base, top, 4, 0.5);
            }
        }

        /** One course of footing stepping out from the wall, where the ground falls to it. */
        private void plinth(Plan plan, int u, int v, int base) {
            int f = floor(u, v);
            if (f == UNUSABLE || f > base) return;
            double r = roll(u, v, 0, 9);
            if (r < 0.16) return;
            for (int y = f; y <= base; y++) {
                boolean top = y == base;
                put(plan, u, y, v, top && r > 0.6 ? slab(u, y, v) : footing(u, y, v));
            }
        }

        /**
         * A wall column: the foundation course one block into the ground, then masonry up to
         * {@code base + top}, leaving rows {@code openFrom..openTo} (relative to base) open.
         */
        private void wall(Plan plan, int u, int v, int base, int top, int openFrom, int openTo, int nominal) {
            int f = floor(u, v);
            if (f == UNUSABLE) return;
            double decay = Math.clamp((nominal - top) / (double) Math.max(1, nominal), 0.0, 1.0);
            int highest = Math.max(base + top, f - 1);
            for (int y = f - 1; y <= highest; y++) {
                int h = y - base;
                if (h >= openFrom && h <= openTo) continue;
                put(plan, u, y, v, h <= 0 || y < f ? footing(u, y, v) : masonry(u, y, v, h, top, decay));
            }
        }

        /** Sometimes a half block on a broken top, so it tapers instead of ending square. */
        private void taper(Plan plan, int u, int v, int base, int top, int nominal, double chance) {
            if (top < 0 || top >= nominal) return;
            int y = base + top + 1;
            int f = floor(u, v);
            if (f == UNUSABLE || y < f) return;
            if (roll(u, v, top, 10) < chance) put(plan, u, y, v, slab(u, y, v));
        }

        private BlockState masonry(int u, int y, int v, int h, int top, double decay) {
            double r = roll(x(u, v), y, z(u, v), 11);
            double crack = 0.14 + 0.28 * decay + (h >= top - 1 ? 0.18 : 0.0);
            if (r < crack) return Blocks.CRACKED_STONE_BRICKS.defaultBlockState();
            if (r < crack + 0.05) return Blocks.COBBLESTONE.defaultBlockState();
            if (r < crack + 0.08) return Blocks.STONE.defaultBlockState();
            return Blocks.STONE_BRICKS.defaultBlockState();
        }

        private BlockState footing(int u, int y, int v) {
            double r = roll(x(u, v), y, z(u, v), 12);
            return (r < 0.42 ? Blocks.COBBLESTONE : r < 0.72 ? Blocks.STONE_BRICKS
                    : r < 0.88 ? Blocks.CRACKED_STONE_BRICKS : Blocks.STONE).defaultBlockState();
        }

        private BlockState slab(int u, int y, int v) {
            double r = roll(x(u, v), y, z(u, v), 13);
            return (r < 0.65 ? Blocks.STONE_BRICK_SLAB : Blocks.COBBLESTONE_SLAB).defaultBlockState();
        }

        /** An upside-down stair whose full back sits against {@code back}: the curve of an arch. */
        private static BlockState springer(Direction back) {
            return Blocks.STONE_BRICK_STAIRS.defaultBlockState()
                    .setValue(StairBlock.FACING, back)
                    .setValue(StairBlock.HALF, Half.TOP);
        }

        // ------------------------------------------------------------ the smaller remains nearby

        private void satellites() {
            int skip = random.nextInt(SLOTS.length);
            int[] kinds = {0, 1, 2, 0};
            for (int i = kinds.length - 1; i > 0; i--) {
                int j = random.nextInt(i + 1);
                int t = kinds[i];
                kinds[i] = kinds[j];
                kinds[j] = t;
            }
            for (int s = 0; s < SLOTS.length; s++) {
                if (s == skip) continue;
                int cu = SLOTS[s][0];
                int cv = SLOTS[s][1];
                Plan plan = switch (kinds[s]) {
                    case 0 -> foundation(cu, cv);
                    case 1 -> pier(cu, cv);
                    default -> fallen(cu, cv);
                };
                tryCommit(plan);
            }
        }

        /** A low rectangular foundation outline, one course with taller corners and gaps. */
        private Plan foundation(int cu, int cv) {
            int w = 4 + random.nextInt(3);
            int d = 3 + random.nextInt(3);
            int u0 = cu - w / 2;
            int v0 = cv - d / 2;
            int low = Integer.MAX_VALUE;
            int high = Integer.MIN_VALUE;
            long sum = 0;
            for (int u = u0; u < u0 + w; u++) {
                for (int v = v0; v < v0 + d; v++) {
                    int f = floor(u, v);
                    if (f == UNUSABLE) return null;
                    low = Math.min(low, f);
                    high = Math.max(high, f);
                    sum += f;
                }
            }
            if (high - low > 2) return null;
            int base = (int) Math.round((double) sum / (w * d));
            Plan plan = new Plan();
            for (int u = u0; u < u0 + w; u++) {
                for (int v = v0; v < v0 + d; v++) {
                    boolean edgeU = u == u0 || u == u0 + w - 1;
                    boolean edgeV = v == v0 || v == v0 + d - 1;
                    if (!edgeU && !edgeV) continue;
                    boolean corner = edgeU && edgeV;
                    double r = roll(u, v, 1, 14);
                    if (!corner && r < 0.24) continue;
                    int top = corner ? (r < 0.55 ? 1 : 0) : (r < 0.78 ? 0 : -1);
                    int f = floor(u, v);
                    int highest = Math.max(base + top, f - 1);
                    for (int y = f - 1; y <= highest; y++) put(plan, u, y, v, footing(u, y, v));
                    if (base + top >= f && roll(u, v, 2, 15) < 0.4) {
                        put(plan, u, base + top, v, slab(u, base + top, v));
                    }
                }
            }
            return plan;
        }

        /** A broken 2x2 pier still carrying the springing of its lost arch, and a piece of the arch fallen beyond. */
        private Plan pier(int cu, int cv) {
            int dir = random.nextBoolean() ? 1 : -1;
            int lu = dir > 0 ? cu + 2 : cu - 1;
            int near = dir > 0 ? cu + 1 : cu;
            int low = Integer.MAX_VALUE;
            int high = Integer.MIN_VALUE;
            long sum = 0;
            for (int u = cu - 1; u <= cu + 2; u++) {
                for (int v = cv; v <= cv + 1; v++) {
                    int f = floor(u, v);
                    if (f == UNUSABLE) return null;
                    low = Math.min(low, f);
                    high = Math.max(high, f);
                    if (u == cu || u == cu + 1) sum += f;
                }
            }
            if (high - low > 2) return null;
            int base = (int) Math.round(sum / 4.0);
            int height = 5 + random.nextInt(3);
            Plan plan = new Plan();
            for (int u = cu; u <= cu + 1; u++) {
                for (int v = cv; v <= cv + 1; v++) {
                    int top = u == near ? height : height - 1 - (roll(u, v, 3, 16) < 0.5 ? 1 : 0);
                    wall(plan, u, v, base, top, 1, 0, height);
                }
            }
            for (int v = cv; v <= cv + 1; v++) {
                if (base + height - 1 < floor(lu, v) + 3) return null;
                put(plan, lu, base + height, v, masonry(lu, base + height, v, height, height, 0.6));
                put(plan, lu, base + height - 1, v, springer(facing(-dir, 0)));
            }
            for (int k = 0; k < 2; k++) {
                int fu = lu + dir * (2 + k);
                int fv = cv + random.nextInt(2);
                int f = floor(fu, fv);
                if (f == UNUSABLE) continue;
                put(plan, fu, f, fv, k == 0 ? masonry(fu, f, fv, 1, 1, 1.0) : slab(fu, f, fv));
            }
            return plan;
        }

        /** Blocks fallen from the walls: single stones, slabs and small heaps. */
        private Plan fallen(int cu, int cv) {
            Plan plan = new Plan();
            int pieces = 4 + random.nextInt(3);
            Set<Long> used = new HashSet<>();
            for (int i = 0; i < pieces; i++) {
                int u = cu + random.nextInt(5) - 2;
                int v = cv + random.nextInt(5) - 2;
                if (!used.add(column(u, v))) continue;
                int f = floor(u, v);
                if (f == UNUSABLE) continue;
                double r = random.nextDouble();
                if (r < 0.55) {
                    put(plan, u, f, v, masonry(u, f, v, 1, 1, 1.0));
                } else if (r < 0.8) {
                    put(plan, u, f, v, slab(u, f, v));
                } else {
                    put(plan, u, f, v, footing(u, f, v));
                    put(plan, u, f + 1, v, masonry(u, f + 1, v, 1, 1, 1.0));
                }
            }
            return plan.blocks.isEmpty() ? null : plan;
        }

        // ------------------------------------------------------------ snow

        private boolean snowBlock(int x, int y, int z) {
            pos.set(x, y, z);
            if (y >= level.getMaxBuildHeight() || !level.ensureCanWrite(pos)) return false;
            if (!replaceable(level.getBlockState(pos)) || !level.getBiome(pos).is(biome)) return false;
            level.setBlock(pos, Blocks.SNOW_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
            tops.merge(column(x, z), y, Math::max);
            return true;
        }

        /**
         * Drifts of snow blocks against the foot of every wall three or more blocks high
         * (two deep beside the tallest), then one snow layer on every new top surface that
         * will hold one: what {@code freeze_top_layer} gives it in this chunk, given here too
         * for the parts of the ruin in neighbouring chunks that may already have frozen.
         */
        private void wrapInSnow() {
            Map<Long, Integer> wanted = new LinkedHashMap<>();
            for (Map.Entry<Long, Integer> e : tops.entrySet()) {
                int x = ChunkPos.getX(e.getKey());
                int z = ChunkPos.getZ(e.getKey());
                int f = floorAt(x, z);
                if (f == UNUSABLE) continue;
                int height = e.getValue() - f + 1;
                if (height < 3) continue;
                for (int ox = -1; ox <= 1; ox++) {
                    for (int oz = -1; oz <= 1; oz++) {
                        if (ox == 0 && oz == 0) continue;
                        long key = column(x + ox, z + oz);
                        if (tops.containsKey(key)) continue;
                        double r = roll(x + ox, 0, z + oz, 17);
                        boolean side = ox == 0 || oz == 0;
                        int depth = side ? (height >= 6 && r < 0.4 ? 2 : 1) : (height >= 4 && r < 0.55 ? 1 : 0);
                        if (depth > 0) wanted.merge(key, depth, Math::max);
                    }
                }
            }
            for (Map.Entry<Long, Integer> e : wanted.entrySet()) {
                int x = ChunkPos.getX(e.getKey());
                int z = ChunkPos.getZ(e.getKey());
                int f = floorAt(x, z);
                if (f == UNUSABLE) continue;
                for (int d = 0; d < e.getValue(); d++) {
                    if (!snowBlock(x, f + d, z)) break;
                }
            }

            BlockState layer = Blocks.SNOW.defaultBlockState();
            for (Map.Entry<Long, Integer> e : tops.entrySet()) {
                int y = e.getValue() + 1;
                if (y >= level.getMaxBuildHeight()) continue;
                pos.set(ChunkPos.getX(e.getKey()), y, ChunkPos.getZ(e.getKey()));
                if (!level.ensureCanWrite(pos) || !level.getBlockState(pos).isAir()) continue;
                if (!layer.canSurvive(level, pos) || !level.getBiome(pos).is(biome)) continue;
                level.setBlock(pos, layer, Block.UPDATE_CLIENTS);
            }
        }

        // ============================================================ The Pale Wastes

        boolean rubble() {
            int su = random.nextBoolean() ? 1 : -1;
            int sv = random.nextBoolean() ? 1 : -1;

            // The truncated stub: 2x3, one corner three courses, stepping down from it.
            int low = Integer.MAX_VALUE;
            int high = Integer.MIN_VALUE;
            long sum = 0;
            for (int u = -1; u <= 0; u++) {
                for (int v = -1; v <= 1; v++) {
                    int f = floor(u, v);
                    if (f == UNUSABLE) return false;
                    low = Math.min(low, f);
                    high = Math.max(high, f);
                    sum += f;
                }
            }
            if (high - low > 2) return false;
            int base = (int) Math.round(sum / 6.0);
            Plan stub = new Plan();
            for (int u = -1; u <= 0; u++) {
                for (int v = -1; v <= 1; v++) {
                    int a = su > 0 ? u + 1 : -u;
                    int c = sv > 0 ? v + 1 : 1 - v;
                    int top = Math.clamp(2 - (a + c) + (roll(u, v, 0, 20) < 0.3 ? 1 : 0), 0, 2);
                    int f = floor(u, v);
                    int highest = Math.max(base + top, f - 1);
                    for (int y = f - 1; y <= highest; y++) put(stub, u, y, v, ash(u, y, v));
                    if (base + top >= f && roll(u, v, 1, 21) < 0.3) {
                        put(stub, u, base + top, v, ashSlab(u, base + top, v));
                    }
                }
            }
            if (!valid(stub)) return false;
            commit(stub);

            // A toppled line of drums lying out from the stub, half sunk.
            Plan line = new Plan();
            int lv = random.nextInt(3) - 1;
            int length = 3 + random.nextInt(2);
            int previous = UNUSABLE;
            for (int k = 0; k < length; k++) {
                int u = su > 0 ? 2 + k : -3 - k;
                int f = floor(u, lv);
                if (f == UNUSABLE || (previous != UNUSABLE && Math.abs(f - previous) > 1)) break;
                previous = f;
                double r = roll(u, lv, 2, 22);
                int y = r < 0.4 ? f - 1 : f;
                put(line, u, y, lv, k == length - 1 && r > 0.6 ? ashSlab(u, y, lv) : ash(u, y, lv));
            }
            tryCommit(line);

            // One course of a foundation corner on the other side.
            Plan corner = new Plan();
            int cu = su > 0 ? -5 : 4;
            int cv = sv > 0 ? -4 : 4;
            int du = su > 0 ? 1 : -1;
            int dv = sv > 0 ? 1 : -1;
            int[][] cells = {{cu, cv}, {cu + du, cv}, {cu + 2 * du, cv}, {cu, cv + dv}, {cu, cv + 2 * dv}};
            for (int[] cell : cells) {
                int f = floor(cell[0], cell[1]);
                if (f == UNUSABLE) continue;
                double r = roll(cell[0], cell[1], 3, 23);
                if (r < 0.25) continue;
                int y = r < 0.5 ? f - 1 : f;
                put(corner, cell[0], y, cell[1], ash(cell[0], y, cell[1]));
            }
            tryCommit(corner);

            // A few loose blocks and slabs.
            int pieces = 3 + random.nextInt(3);
            for (int i = 0; i < pieces; i++) {
                int u = random.nextInt(11) - 5;
                int v = random.nextInt(11) - 5;
                if (tops.containsKey(column(x(u, v), z(u, v)))) continue;
                int f = floor(u, v);
                if (f == UNUSABLE) continue;
                double r = random.nextDouble();
                Plan piece = new Plan();
                if (r < 0.5) put(piece, u, f, v, ashSlab(u, f, v));
                else if (r < 0.8) put(piece, u, f, v, ash(u, f, v));
                else put(piece, u, f - 1, v, ash(u, f - 1, v));
                tryCommit(piece);
            }
            return true;
        }

        private BlockState ash(int u, int y, int v) {
            double r = roll(x(u, v), y, z(u, v), 24);
            return (r < 0.42 ? Blocks.TUFF_BRICKS : r < 0.66 ? Blocks.COBBLED_DEEPSLATE
                    : r < 0.86 ? Blocks.TUFF : Blocks.POLISHED_TUFF).defaultBlockState();
        }

        private BlockState ashSlab(int u, int y, int v) {
            double r = roll(x(u, v), y, z(u, v), 25);
            return (r < 0.6 ? Blocks.TUFF_BRICK_SLAB : Blocks.COBBLED_DEEPSLATE_SLAB).defaultBlockState();
        }
    }
}
