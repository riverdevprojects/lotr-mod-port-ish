package com.lotrmod.worldgen.forodwaith;

import com.lotrmod.LOTRMod;
import com.lotrmod.worldgen.DistanceTransform;
import com.lotrmod.worldgen.LandmaskLoader;
import com.lotrmod.worldgen.MiddleEarthClimate;
import com.lotrmod.worldgen.Region;
import com.lotrmod.worldgen.RegionMapLoader;
import com.lotrmod.worldgen.RiverMap;
import com.lotrmod.worldgen.RiverTerrain;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.synth.PerlinSimplexNoise;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.stream.IntStream;

import static com.lotrmod.worldgen.forodwaith.ForodwaithBiome.*;

/**
 * Minimum patch sizes for Forodwaith's landscapes, so there are no specks or
 * slivers of one landscape inside another, and no landscape disappears.
 *
 * <p>{@link ForodwaithGeography}'s decision tree on its own leaves small
 * islands wherever a noise just crosses a threshold. This class looks at the
 * whole of Forodwaith once, when the maps load, in four steps:
 *
 * <ol>
 *   <li><b>Coarse grid</b> ({@link #CELL} blocks). Every cell is labelled with the
 *       tree's landscape. Then:
 *     <ul>
 *       <li><b>Growth.</b> A landscape all of whose patches are too small would be
 *           merged away entirely, so it is first grown out of its densest cluster
 *           of specks to its minimum size plus a margin. It grows only over
 *           landscapes it borders in the tree's own layout, if it can. It never
 *           grows over basins, fjords or another grown patch. Nor over another
 *           landscape's best full-size patch, unless that patch is so big it stays
 *           well over its minimum whatever growth takes.</li>
 *       <li><b>Merging.</b> Every patch still smaller than its landscape's
 *           {@link #MIN_DIAMETER} (by area, or too thin to hold a disc of an eighth
 *           of it) is merged into the neighbour it shares the longest border with,
 *           smallest first, until nothing changes.</li>
 *     </ul></li>
 *   <li><b>Fine grid</b> ({@link #FINE} blocks, the patch report's own sample
 *       lattice). Along borders the tree is sampled again, so borders between
 *       kept patches follow the tree's curves at 8-block resolution. Inside the
 *       coarse patches the coarse label is copied.</li>
 *   <li><b>Fine clean-up.</b> Any fine patch below its minimum that touches another
 *       landscape is first put back to the coarse layout locally. If that doesn't
 *       fix it, it is merged as above. Each landscape's largest patch is never
 *       merged, so none can vanish here either.</li>
 *   <li><b>Lookups</b> ({@link #resolve}): the bilinear interpolation of the
 *       cleaned fine labels, taking the label with the largest share.</li>
 * </ol>
 *
 * <p><b>Why no inland speck can remain</b>, measured as {@link ForodwaithPatchReport}
 * measures, on the fine lattice:
 *
 * <ol>
 *   <li><i>At a fine cell's centre the lookup returns that cell's label.</i> There
 *       the bilinear weights are 1 for the cell and 0 for the other three corners.
 *       Basins are the same answer by construction (see {@link #resolve}). The
 *       fine land test is the biome source's own test ({@link #isBiomeSourceLand}),
 *       so where the fine grid says "not land", the report's sample is null too.</li>
 *   <li>So every patch the report sees that touches no null sample contains a
 *       whole fine patch:
 *     <ul>
 *       <li>Start from any of its samples and walk across that sample's fine
 *           patch. Every land sample on the way has the same label, so the first
 *           non-land sample met would touch the report's patch, which therefore
 *           wouldn't be inland.</li>
 *       <li>The same walk works for a sample the fine grid calls off-land: its
 *           label was filled in from the nearest land cell through a chain of
 *           off-land cells ({@link Grid#buildLookup}).</li>
 *     </ul></li>
 *   <li>After the clean-up, every fine patch below its minimum touches the
 *       sea, a river, another region or the grid's edge, and so can't be inland.
 *       The only exception is a landscape's single largest patch when even that
 *       is too small: logged, and failed by the report.</li>
 * </ol>
 *
 * <p>Between the lattice points the lookup is still speck-free:
 *
 * <ul>
 *   <li>In any square between four fine centres, each connected region where one
 *       label wins contains a corner of that label. This can be checked case by
 *       case for every 2x2 labelling: a difference of two bilinear functions is
 *       harmonic, so each region where it is positive reaches a corner. The cases
 *       with three or four labels are checked directly.</li>
 *   <li>Two 4-adjacent centres of one label are joined by a segment on which that
 *       label has weight 1.</li>
 *   <li>So every region of one landscape, at any resolution, holds a whole fine
 *       patch.</li>
 * </ul>
 *
 * <p>Everything is a pure function of the maps and fixed seeds: the same in
 * every world, the same whichever chunk asks, and nothing outside Forodwaith is
 * looked at or changed. Frostfire basins keep their exact rims (they are wobbly
 * circles of 140 to 270 blocks by construction). Fjords are exempt from the
 * thinness test, being long, narrow inlets. Neither is ever grown.
 */
public final class ForodwaithPatches {
    private ForodwaithPatches() {}

    /** Coarse grid spacing, in blocks: merging and growth. */
    static final int CELL = 16;
    /** Fine grid spacing, in blocks: borders and the final clean-up; the patch report's lattice. */
    static final int FINE = CELL / 2;
    private static final int MARGIN_CELLS = 4;
    /** Merging repeats at most this often; it normally settles in two or three. */
    private static final int MAX_PASSES = 10;
    /** Fine clean-up: at most this many rounds of putting the coarse layout back. */
    private static final int MAX_LOCK_PASSES = 8;
    /** Above this many coarse cells (about 1600 by 1600) the grid isn't built and nothing is enforced. */
    private static final long MAX_CELLS = 2_600_000L;
    /** How many cells beyond a merged patch the terrain mask reaches before its B-spline fade. */
    private static final int MASK_DILATION = 2;
    /** A patch must somewhere be at least this fraction of its minimum diameter across, as a radius. */
    private static final double CORE_FRACTION = 1.0 / 8.0;
    /** A grown patch is grown to this much more than the minimum area, so a river or the coast nibbling it can't undo it. */
    private static final double GROWTH_AREA_MARGIN = 1.3;
    /** ...and to this much more than the minimum core. */
    private static final double GROWTH_CORE_MARGIN = 1.5;
    /** Growth stops, unfinished, at this multiple of its target area. */
    private static final int GROWTH_CAP = 3;
    /** A landscape is a sensible neighbour to grow over if it has at least this share of the grown one's border in the tree. */
    private static final double SENSIBLE_SHARE = 0.05;
    /** Coarse cells this far inland (blocks of shore distance) and clear of rivers and borders need no per-block land test. */
    private static final double DEEP_SHORE = 64.0;
    /** ...checking the region map this far round, a multiple of {@link #CELL}, which covers the biome source's region warp. */
    private static final int DEEP_REACH = 32;
    /** Coarse cells this much beyond a basin's furthest reach are refined; more than half a cell's diagonal. */
    private static final double BASIN_REFINE_PAD = CELL;

    private static final byte NONE = -1;
    private static final byte BASIN = (byte) FROSTFIRE_BASIN.ordinal();
    private static final byte FJORD = (byte) FROZEN_FJORDS.ordinal();

    // The biome source's region-border warp (MiddleEarthBiomeSource#getRegion), reproduced
    // exactly: same noise class, seed, octaves, scale and rounding. If that warp ever
    // changes, update this too. The proofs above still hold (off-land cells are filled
    // from their land neighbours); only the report's land cross-check would show differences.
    private static final double REGION_WARP_SCALE = 1.0 / 40.0;
    private static final double REGION_WARP_BLOCKS = 18.0;
    private static final PerlinSimplexNoise REGION_WARP =
            new PerlinSimplexNoise(RandomSource.create(24680L), List.of(0, 1, 2));

    /**
     * Approximate smallest diameter, in blocks, of a patch of each landscape.
     * A patch is kept only if its area is at least that of a disc this wide,
     * and (on the coarse grid) it is somewhere at least a quarter of this wide:
     * a disc of radius {@link #CORE_FRACTION} of it fits inside. The reasons,
     * one line each:
     *
     * <ul>
     *   <li>Frozen Tundra 640: the broad open matrix of the north; small scraps of it read as noise.</li>
     *   <li>Northern Taiga 512: a forest belt should feel like walking into a wood, not a copse.</li>
     *   <li>Frostbitten Highlands 448: an upland mass with scarps needs room to rise and fall.</li>
     *   <li>Whiteout Plains 512: the flat white emptiness only works when it fills the view.</li>
     *   <li>Permafrost Barrens 384: a ring along the ice; a band, but wide enough to cross for a while.</li>
     *   <li>Glacial Expanse 640: the great ice sheet, with ice massifs on it; broad by definition.</li>
     *   <li>Icefang Mountains 384: a mountain spine; at least a lone peak's worth.</li>
     *   <li>Shattered Glacier 256: the broken margin of the ice, a band along its edges.</li>
     *   <li>Frozen Fjords 160: narrow inlets by nature (exempt from the thinness test).</li>
     *   <li>Crystal Ice Fields 288: hollows in the ice; a pocket, but one with room for its clusters.</li>
     *   <li>The Withered North 256: a haunted pocket deep in the taiga: special, so smaller.</li>
     *   <li>Forgotten Icefields 320: ruin land; needs room for its arcaded halls.</li>
     *   <li>The Pale Wastes 384: ash-grey ruin plain; broad and empty.</li>
     *   <li>Frostfire Basin 140: a small warm pocket; rims of radius 80-125 give 140-270 by construction (exempt).</li>
     *   <li>Aurora Fields 256: the open band under constant auroras: findable, and wide enough to camp in.</li>
     * </ul>
     */
    public static final Map<ForodwaithBiome, Integer> MIN_DIAMETER = table();

    private static Map<ForodwaithBiome, Integer> table() {
        EnumMap<ForodwaithBiome, Integer> m = new EnumMap<>(ForodwaithBiome.class);
        m.put(FROZEN_TUNDRA, 640);
        m.put(NORTHERN_TAIGA, 512);
        m.put(FROSTBITTEN_HIGHLANDS, 448);
        m.put(WHITEOUT_PLAINS, 512);
        m.put(PERMAFROST_BARRENS, 384);
        m.put(GLACIAL_EXPANSE, 640);
        m.put(ICEFANG_MOUNTAINS, 384);
        m.put(SHATTERED_GLACIER, 256);
        m.put(FROZEN_FJORDS, 160);
        m.put(CRYSTAL_ICE_FIELDS, 288);
        m.put(WITHERED_NORTH, 256);
        m.put(FORGOTTEN_ICEFIELDS, 320);
        m.put(PALE_WASTES, 384);
        m.put(FROSTFIRE_BASIN, 140);
        m.put(AURORA_FIELDS, 256);
        for (ForodwaithBiome b : ForodwaithBiome.values()) {
            if (!m.containsKey(b)) throw new IllegalStateException("No minimum patch size for " + b);
        }
        return Collections.unmodifiableMap(m);
    }

    private static final ForodwaithBiome[] VALUES = ForodwaithBiome.values();
    private static final int COUNT = VALUES.length;

    private static volatile Grid grid;

    private static final ThreadLocal<double[]> ORIGINAL = ThreadLocal.withInitial(() -> new double[COUNT]);

    /**
     * Whether a patch of {@code areaBlocks} square blocks is below the
     * landscape's minimum: its equal-area disc is narrower than
     * {@link #MIN_DIAMETER}. The single test shared by the fine clean-up and the
     * patch report, so they can't disagree at the threshold.
     */
    public static boolean belowMinimum(ForodwaithBiome biome, double areaBlocks) {
        return 2.0 * Math.sqrt(areaBlocks / Math.PI) < biome.minDiameter();
    }

    // ================================================================ land

    /**
     * Whether the Middle-earth biome source would ask Forodwaith's geography
     * about this spot: not sea (its own warped coast), not a river channel, and
     * Forodwaith on its warped region lookup. The same tests the biome source
     * makes, in its order. The only difference: a river whose region has no biome
     * listed counts as a river here too, which only errs towards "not land", and
     * the proofs allow for that.
     */
    public static boolean isBiomeSourceLand(int x, int z) {
        if (LandmaskLoader.isLoaded() && MiddleEarthClimate.coastDistance(x, z) < 0) return false;
        RiverMap.Sample river = RiverMap.sample(x, z);
        if (river != null && RiverTerrain.inChannel(river)) return false;
        return warpedRegion(x, z) == Region.FORODWAITH;
    }

    /** The region the biome source sees here, through its border warp. */
    static Region warpedRegion(int x, int z) {
        if (!RegionMapLoader.isLoaded()) return Region.ERIADOR;
        int wx = (int) Math.round(REGION_WARP.getValue(x * REGION_WARP_SCALE, z * REGION_WARP_SCALE, false) * REGION_WARP_BLOCKS);
        int wz = (int) Math.round(REGION_WARP.getValue((x + 7919) * REGION_WARP_SCALE, (z - 7919) * REGION_WARP_SCALE, false) * REGION_WARP_BLOCKS);
        return RegionMapLoader.getRegion(x + wx, z + wz);
    }

    /**
     * Whether every spot within a fine cell of this coarse cell's middle is
     * certainly {@link #isBiomeSourceLand}, so it needn't be tested spot by spot:
     * <ul>
     *   <li>more than {@link #DEEP_SHORE} from the shore, against the coast warp's
     *       10 blocks;</li>
     *   <li>no river within {@link RiverMap#MAX_REACH} of the middle, against the
     *       meander's 22 blocks each way. The river index files every segment
     *       under every cell within that reach, so a null sample means none is
     *       near;</li>
     *   <li>Forodwaith on every region pixel within {@link #DEEP_REACH} blocks
     *       (sampled every {@link #CELL}, so every pixel is seen), against the
     *       region warp's 18.</li>
     * </ul>
     */
    private static boolean deepLand(int x, int z) {
        if (LandmaskLoader.isLoaded() && LandmaskLoader.getShoreDistance(x, z) <= DEEP_SHORE) return false;
        if (RiverMap.sample(x, z) != null) return false;
        for (int dz = -DEEP_REACH; dz <= DEEP_REACH; dz += CELL) {
            for (int dx = -DEEP_REACH; dx <= DEEP_REACH; dx += CELL) {
                if (RegionMapLoader.getRegion(x + dx, z + dz) != Region.FORODWAITH) return false;
            }
        }
        return true;
    }

    // ================================================================ building

    /**
     * Rebuilds the grids. Call after the geography's fields and the fjords are
     * built; the previous grids stay live until the new ones are ready.
     */
    static synchronized void rebuild() {
        int[] extent = ForodwaithGeography.extent();
        if (extent == null) {
            grid = null;
            return;
        }
        long start = System.nanoTime();
        Grid built = Grid.build(extent);
        grid = built;
        if (built == null) {
            LOTRMod.LOGGER.warn("Forodwaith patch grid not built: Forodwaith is too large for the grid cap");
        } else {
            LOTRMod.LOGGER.info("Forodwaith patch grid built in {} ms", (System.nanoTime() - start) / 1_000_000);
            for (String line : built.summary()) LOTRMod.LOGGER.info(line);
        }
    }

    /** Whether the grid is built, so sizes are being enforced. */
    public static boolean isReady() {
        return grid != null;
    }

    /** What the last build did, a line per step; empty if no grid. */
    public static List<String> summary() {
        Grid g = grid;
        return g == null ? List.of() : g.summary();
    }

    /**
     * The fine grid's landscape for the fine cell holding a spot: what the
     * biome source must answer at that cell's centre. Null off Forodwaith's
     * land or the grid. For the patch report's cross-check.
     */
    public static ForodwaithBiome fineLabel(int x, int z) {
        Grid g = grid;
        if (g == null) return null;
        int fi = Math.floorDiv(x - g.originX, FINE), fj = Math.floorDiv(z - g.originZ, FINE);
        if (fi < 0 || fj < 0 || fi >= g.fineWidth || fj >= g.fineHeight) return null;
        byte l = g.fine[fj * g.fineWidth + fi];
        return l < 0 ? null : VALUES[l];
    }

    private record Growth(int[] cells, boolean reached) {}

    private static final class Grid {
        /** Block coordinates of the low corner of cell (0, 0), on both grids. */
        final int originX, originZ;
        final int width, height;
        /** The decision tree's landscape at each coarse cell's middle, or -1 off Forodwaith's land. */
        final byte[] raw;
        /** The landscape after growth and merging. */
        final byte[] label;
        /** {@link #label}, with basins and off-land cells filled from the nearest landscape. */
        byte[] base;
        /** Patches that are never merged: grown ones, and built shapes that have no patch of full size. */
        final boolean[] keep;
        /** For the terrain mask: the landscape moved away here (or near here), and what it became; -1 if none. */
        final byte[] from, to;
        int merged, passes;
        final List<String> notes = new ArrayList<>();

        final int fineWidth, fineHeight;
        /** Fine labels: -1 off-land, the basin where the tree says basin, else the cleaned landscape. */
        byte[] fine;
        /** The tree's landscape at each fine cell (copied from the coarse cell inside patches). */
        byte[] fineRaw;
        /** Holes in a basin's rim filled as basin ({@link #cleanFine}). */
        boolean[] hole;
        /** {@link #fine} with off-land and basin cells filled from the nearest landscape, for lookups. */
        byte[] lookup;
        int refined, locked, lockPasses, fineMerged, finePasses, holes;
        /** Fine patches still below minimum: cut by sea/river/region, or not (must be 0). */
        int residueCut, residueInland;

        private Grid(int originX, int originZ, int width, int height, byte[] raw) {
            this.originX = originX;
            this.originZ = originZ;
            this.width = width;
            this.height = height;
            this.raw = raw;
            this.label = raw.clone();
            this.keep = new boolean[raw.length];
            this.from = new byte[raw.length];
            this.to = new byte[raw.length];
            Arrays.fill(from, NONE);
            Arrays.fill(to, NONE);
            this.fineWidth = width * 2;
            this.fineHeight = height * 2;
        }

        static Grid build(int[] extent) {
            int cx0 = Math.floorDiv(extent[0], CELL) - MARGIN_CELLS;
            int cz0 = Math.floorDiv(extent[1], CELL) - MARGIN_CELLS;
            int cx1 = Math.floorDiv(extent[2], CELL) + MARGIN_CELLS;
            int cz1 = Math.floorDiv(extent[3], CELL) + MARGIN_CELLS;
            int w = cx1 - cx0 + 1;
            int h = cz1 - cz0 + 1;
            if (w <= 0 || h <= 0 || (long) w * h > MAX_CELLS) return null;

            int originX = cx0 * CELL;
            int originZ = cz0 * CELL;
            byte[] raw = new byte[w * h];
            boolean[] deep = new boolean[w * h];
            IntStream.range(0, h).parallel().forEach(j -> {
                ForodwaithGeography.Sample sample = new ForodwaithGeography.Sample();
                for (int i = 0; i < w; i++) {
                    int x = originX + i * CELL + CELL / 2;
                    int z = originZ + j * CELL + CELL / 2;
                    int c = j * w + i;
                    deep[c] = deepLand(x, z);
                    boolean land = deep[c] || isBiomeSourceLand(x, z);
                    raw[c] = land ? (byte) ForodwaithGeography.rawBiome(x, z, sample).ordinal() : NONE;
                }
            });

            Grid g = new Grid(originX, originZ, w, h, raw);
            g.grow();
            g.merge();
            g.verifyCoarse();
            g.fillBase();
            g.refine(deep);
            g.cleanFine();
            g.buildLookup();
            g.buildMask();
            return g;
        }

        List<String> summary() {
            List<String> lines = new ArrayList<>();
            lines.add(String.format("Forodwaith patches: coarse %dx%d cells of %d blocks, %d small patches merged in %d passes",
                    width, height, CELL, merged, passes));
            lines.addAll(notes);
            lines.add(String.format("Forodwaith patches: fine %dx%d cells of %d blocks, %d refined from the tree; "
                            + "clean-up put %d coarse cells back in %d rounds, merged %d fine patches in %d passes, filled %d basin holes",
                    fineWidth, fineHeight, FINE, refined, locked, lockPasses, fineMerged, finePasses, holes));
            lines.add(String.format("Forodwaith patches: fine patches left below minimum: %d cut by sea/river/region (allowed), %d not (must be 0)",
                    residueCut, residueInland));
            return lines;
        }

        // ------------------------------------------------------------ growth

        /**
         * Grows every landscape that has patches but none of full size, so
         * merging can't erase it.
         */
        private void grow() {
            int n = label.length;
            int[] comp = new int[n];
            int count = components(label, width, height, comp);
            if (count == 0) return;
            int[] area = new int[count];
            byte[] kind = new byte[count];
            for (int c = 0; c < n; c++) {
                if (comp[c] < 0) continue;
                area[comp[c]]++;
                kind[comp[c]] = label[c];
            }
            double[] inset = insets(label, comp, count);

            boolean[] present = new boolean[COUNT];
            int[] largest = new int[COUNT];
            int[] largestGood = new int[COUNT];
            Arrays.fill(largest, -1);
            Arrays.fill(largestGood, -1);
            for (int p = 0; p < count; p++) {
                int b = kind[p];
                present[b] = true;
                if (largest[b] < 0 || area[p] > area[largest[b]]) largest[b] = p;
                if (!tooSmall(VALUES[b], area[p], inset[p]) && (largestGood[b] < 0 || area[p] > area[largestGood[b]])) {
                    largestGood[b] = p;
                }
            }

            // The most cells all growth together can take
            long budget = 0;
            for (ForodwaithBiome biome : VALUES) {
                int b = biome.ordinal();
                if (!present[b] || largestGood[b] >= 0 || biome == FROSTFIRE_BASIN || biome == FROZEN_FJORDS) continue;
                budget += (long) targetCells(biome) * GROWTH_CAP;
            }

            // Growth never takes a landscape's best full-size patch unless that patch could give up the whole
            // budget and still be twice its minimum, so growth never undoes another landscape. (A big matrix,
            // like the tundra round the Pale Wastes' specks, can be grown into; a modest best patch can't.)
            boolean[] locked = new boolean[n];
            for (int c = 0; c < n; c++) {
                if (comp[c] < 0) continue;
                int p = comp[c];
                if (largestGood[kind[p]] == p && area[p] < 2L * minCells(VALUES[kind[p]]) + budget) locked[c] = true;
            }

            // Which landscapes the tree itself puts side by side, and how much
            long[][] adjacency = new long[COUNT][COUNT];
            long[] borders = new long[COUNT];
            for (int j = 0; j < height; j++) {
                for (int i = 0; i < width; i++) {
                    int c = j * width + i;
                    if (i + 1 < width) pair(label[c], label[c + 1], adjacency, borders);
                    if (j + 1 < height) pair(label[c], label[c + width], adjacency, borders);
                }
            }

            for (ForodwaithBiome biome : VALUES) {
                int b = biome.ordinal();
                if (!present[b] || largestGood[b] >= 0) continue;
                if (biome == FROSTFIRE_BASIN || biome == FROZEN_FJORDS) {
                    // Built shapes, not grown: keep the largest one as it is
                    int p = largest[b];
                    for (int c = 0; c < n; c++) {
                        if (comp[c] == p) {
                            keep[c] = true;
                            locked[c] = true;
                        }
                    }
                    notes.add(String.format("Forodwaith patches: %s has no full-size patch; its largest (%d cells) is kept as it is",
                            biome.displayName(), area[p]));
                    continue;
                }
                Growth growth = growLandscape(b, adjacency[b], borders[b], locked);
                if (growth == null) {
                    notes.add("Forodwaith patches: could not grow " + biome.displayName() + " (no seed)");
                    continue;
                }
                int before = 0;
                for (int c : growth.cells()) {
                    if (label[c] == b) before++;
                    label[c] = (byte) b;
                    keep[c] = true;
                    locked[c] = true;
                }
                notes.add(String.format("Forodwaith patches: %s had no full-size patch; grown from %d of its own cells to %d cells%s",
                        biome.displayName(), before, growth.cells().length,
                        growth.reached() ? "" : " (target NOT reached: hemmed in)"));
                if (!growth.reached()) {
                    LOTRMod.LOGGER.warn("Forodwaith patches: {} could not be grown to its minimum size", biome.displayName());
                }
            }
        }

        /** Coarse cells in a disc of the landscape's minimum diameter. */
        private static int minCells(ForodwaithBiome biome) {
            double d = MIN_DIAMETER.get(biome);
            return (int) Math.ceil(Math.PI * d * d / 4.0 / (CELL * CELL));
        }

        /** Coarse cells a grown patch aims for: the minimum plus {@link #GROWTH_AREA_MARGIN}. */
        private static int targetCells(ForodwaithBiome biome) {
            double d = MIN_DIAMETER.get(biome);
            return (int) Math.ceil(Math.PI * d * d / 4.0 * GROWTH_AREA_MARGIN / (CELL * CELL));
        }

        private static void pair(byte a, byte b, long[][] adjacency, long[] borders) {
            if (a < 0 || b < 0 || a == b || a == BASIN || b == BASIN) return;
            adjacency[a][b]++;
            adjacency[b][a]++;
            borders[a]++;
            borders[b]++;
        }

        /**
         * Grows landscape {@code b} out of its densest cluster: first only over
         * landscapes that are at least {@link #SENSIBLE_SHARE} of its border in
         * the tree, then, if that is hemmed in, over any. Returns null if it has
         * no cell left to start from.
         */
        private Growth growLandscape(int b, long[] adjacency, long border, boolean[] locked) {
            double d = MIN_DIAMETER.get(VALUES[b]);
            int targetCells = targetCells(VALUES[b]);
            double targetCore = d * CORE_FRACTION * GROWTH_CORE_MARGIN;
            int centre = densest(b, (int) Math.ceil(d / 2.0 / CELL));
            if (centre < 0) return null;
            Growth first = growFrom(centre, b, true, adjacency, border, locked, targetCells, targetCore, d);
            if (first.reached()) return first;
            Growth second = growFrom(centre, b, false, adjacency, border, locked, targetCells, targetCore, d);
            return second.reached() || second.cells().length > first.cells().length ? second : first;
        }

        /** The cell of landscape {@code b} with the most cells of {@code b} in the square of half-side {@code r} round it; -1 if none. */
        private int densest(int b, int r) {
            int sw = width + 1;
            int[] sat = new int[sw * (height + 1)];
            for (int j = 0; j < height; j++) {
                int row = 0;
                for (int i = 0; i < width; i++) {
                    if (label[j * width + i] == b) row++;
                    sat[(j + 1) * sw + i + 1] = sat[j * sw + i + 1] + row;
                }
            }
            int best = -1, bestCount = -1;
            for (int j = 0; j < height; j++) {
                for (int i = 0; i < width; i++) {
                    int c = j * width + i;
                    if (label[c] != b) continue;
                    int i0 = Math.max(0, i - r), i1 = Math.min(width - 1, i + r) + 1;
                    int j0 = Math.max(0, j - r), j1 = Math.min(height - 1, j + r) + 1;
                    int inside = sat[j1 * sw + i1] - sat[j0 * sw + i1] - sat[j1 * sw + i0] + sat[j0 * sw + i0];
                    if (inside > bestCount) {
                        bestCount = inside;
                        best = c;
                    }
                }
            }
            return best;
        }

        /**
         * Region growing from {@code centre}, nearest first, cells already of
         * {@code b} counting a quarter diameter nearer (so nearby specks are
         * gathered in), until the region has the target area and core, or can't
         * grow, or reaches {@link #GROWTH_CAP} times the target.
         */
        private Growth growFrom(int centre, int b, boolean sensibleOnly, long[] adjacency, long border,
                                boolean[] locked, int targetCells, double targetCore, double d) {
            int n = label.length;
            boolean[] queued = new boolean[n];
            boolean[] in = new boolean[n];
            int[] cells = new int[Math.max(16, targetCells)];
            int size = 0;
            PriorityQueue<Long> frontier = new PriorityQueue<>();
            int ci = centre % width, cj = centre / width;
            queued[centre] = true;
            frontier.add(growthKey(centre, ci, cj, b, d));
            int nextCheck = targetCells;
            boolean reached = false;
            while (!frontier.isEmpty() && size < targetCells * GROWTH_CAP) {
                int c = (int) (frontier.poll() & 0xFFFFFFFFL);
                in[c] = true;
                if (size == cells.length) cells = Arrays.copyOf(cells, size * 2);
                cells[size++] = c;
                if (size >= nextCheck) {
                    if (core(cells, size, in) >= targetCore) {
                        reached = true;
                        break;
                    }
                    nextCheck = size + Math.max(8, targetCells / 16);
                }
                int i = c % width, j = c / width;
                for (int k = 0; k < 4; k++) {
                    int ni = i + (k == 0 ? 1 : k == 1 ? -1 : 0);
                    int nj = j + (k == 2 ? 1 : k == 3 ? -1 : 0);
                    if (ni < 0 || nj < 0 || ni >= width || nj >= height) continue;
                    int o = nj * width + ni;
                    if (queued[o] || !admissible(o, b, sensibleOnly, adjacency, border, locked)) continue;
                    queued[o] = true;
                    frontier.add(growthKey(o, ci, cj, b, d));
                }
            }
            if (!reached && size >= targetCells) reached = core(cells, size, in) >= targetCore;
            return new Growth(Arrays.copyOf(cells, size), reached);
        }

        /** Priority queue key: distance from the seed in blocks (less a bonus for own cells), then cell index. */
        private long growthKey(int c, int ci, int cj, int b, double d) {
            double di = c % width - ci, dj = c / width - cj;
            double priority = Math.sqrt(di * di + dj * dj) * CELL - (label[c] == b ? d / 4.0 : 0.0) + d;
            return ((long) Math.floor(Math.max(0.0, priority) * 16.0) << 32) | (c & 0xFFFFFFFFL);
        }

        private boolean admissible(int c, int b, boolean sensibleOnly, long[] adjacency, long border, boolean[] locked) {
            int l = label[c];
            if (l < 0 || l == BASIN || raw[c] == BASIN || locked[c]) return false;
            if (l == b) return true;
            if (l == FJORD) return false;
            return !sensibleOnly || (adjacency[l] > 0 && adjacency[l] >= SENSIBLE_SHARE * border);
        }

        /** Radius in blocks of the largest disc that fits in the region, roughly (as {@link #insets} measures). */
        private double core(int[] cells, int size, boolean[] in) {
            int i0 = Integer.MAX_VALUE, j0 = Integer.MAX_VALUE, i1 = Integer.MIN_VALUE, j1 = Integer.MIN_VALUE;
            for (int k = 0; k < size; k++) {
                int i = cells[k] % width, j = cells[k] / width;
                i0 = Math.min(i0, i);
                j0 = Math.min(j0, j);
                i1 = Math.max(i1, i);
                j1 = Math.max(j1, j);
            }
            int bw = i1 - i0 + 3, bh = j1 - j0 + 3;
            boolean[] outside = new boolean[bw * bh];
            for (int y = 0; y < bh; y++) {
                for (int x = 0; x < bw; x++) {
                    int gi = i0 - 1 + x, gj = j0 - 1 + y;
                    outside[y * bw + x] = gi < 0 || gj < 0 || gi >= width || gj >= height || !in[gj * width + gi];
                }
            }
            double[] squared = DistanceTransform.squared(outside, bw, bh);
            double best = 0.0;
            for (int k = 0; k < squared.length; k++) {
                if (!outside[k]) best = Math.max(best, Math.sqrt(squared[k]));
            }
            return (best - 0.5) * CELL;
        }

        // ------------------------------------------------------------ coarse merging

        /** Merges every too-small patch into its longest-bordering neighbour, smallest first, until settled. */
        private void merge() {
            int n = label.length;
            int[] comp = new int[n];
            for (int pass = 0; pass < MAX_PASSES; pass++) {
                passes = pass + 1;
                int count = components(label, width, height, comp);
                if (count == 0) return;

                int[] area = new int[count];
                byte[] kind = new byte[count];
                boolean[] kept = new boolean[count];
                for (int c = 0; c < n; c++) {
                    if (comp[c] < 0) continue;
                    area[comp[c]]++;
                    kind[comp[c]] = label[c];
                    if (keep[c]) kept[comp[c]] = true;
                }
                double[] inset = insets(label, comp, count);

                int[] startAt = new int[count + 1];
                int[] cells = cellsByPatch(comp, count, area, startAt);

                Integer[] small = IntStream.range(0, count)
                        .filter(c -> !kept[c] && tooSmall(VALUES[kind[c]], area[c], inset[c]))
                        .boxed().toArray(Integer[]::new);
                if (small.length == 0) return;
                Arrays.sort(small, (a, b) -> area[a] != area[b] ? Integer.compare(area[a], area[b]) : Integer.compare(a, b));

                boolean changed = false;
                int[] border = new int[COUNT];
                for (int c : small) {
                    int target = neighbour(label, width, height, comp, c, kind[c], cells, startAt[c], startAt[c + 1], border);
                    if (target < 0) continue;
                    for (int k = startAt[c]; k < startAt[c + 1]; k++) label[cells[k]] = (byte) target;
                    merged++;
                    changed = true;
                }
                if (!changed) return;
            }
        }

        /** Notes (and warns about) any landscape of the tree that has no full-size coarse patch after merging. */
        private void verifyCoarse() {
            boolean[] present = new boolean[COUNT];
            for (byte r : raw) if (r >= 0) present[r] = true;
            int[] comp = new int[label.length];
            int count = components(label, width, height, comp);
            int[] area = new int[count];
            byte[] kind = new byte[count];
            for (int c = 0; c < label.length; c++) {
                if (comp[c] < 0) continue;
                area[comp[c]]++;
                kind[comp[c]] = label[c];
            }
            double[] inset = insets(label, comp, count);
            boolean[] good = new boolean[COUNT];
            boolean[] any = new boolean[COUNT];
            for (int p = 0; p < count; p++) {
                any[kind[p]] = true;
                if (kind[p] == BASIN || !tooSmall(VALUES[kind[p]], area[p], inset[p])) good[kind[p]] = true;
            }
            for (ForodwaithBiome biome : VALUES) {
                int b = biome.ordinal();
                if (!present[b] || good[b]) continue;
                String line = String.format("Forodwaith patches: %s has %s after merging", biome.displayName(),
                        any[b] ? "no full-size patch" : "NO patch at all");
                notes.add(line);
                LOTRMod.LOGGER.warn(line);
            }
        }

        /** For each patch, the radius in blocks of the largest disc that fits inside it, roughly. */
        private double[] insets(byte[] labels, int[] comp, int count) {
            boolean[] edge = new boolean[labels.length];
            for (int j = 0; j < height; j++) {
                for (int i = 0; i < width; i++) {
                    int c = j * width + i;
                    if (comp[c] < 0) continue;
                    edge[c] = i == 0 || j == 0 || i == width - 1 || j == height - 1
                            || labels[c - 1] != labels[c] || labels[c + 1] != labels[c]
                            || labels[c - width] != labels[c] || labels[c + width] != labels[c];
                }
            }
            double[] squared = DistanceTransform.squared(edge, width, height);
            double[] inset = new double[count];
            for (int c = 0; c < labels.length; c++) {
                if (comp[c] < 0) continue;
                inset[comp[c]] = Math.max(inset[comp[c]], (Math.sqrt(squared[c]) + 0.5) * CELL);
            }
            return inset;
        }

        /** {@link #label} with basins and off-land cells filled from the nearest landscape, breadth first. */
        private void fillBase() {
            base = label.clone();
            dilate(label, base, width, height, true);
            dilate(label, base, width, height, false);
        }

        // ------------------------------------------------------------ fine grid

        /**
         * Builds the fine grid. Coarse cells whose 3x3 neighbourhood is all one
         * landscape, in the tree and after merging, and away from any basin,
         * copy their label into their four fine cells. Elsewhere the tree is
         * sampled at each fine centre, and its answer is taken through what the
         * nearest coarse cell of that landscape became. So borders between kept
         * patches follow the tree, and specks in merged ground follow their merge.
         */
        private void refine(boolean[] deep) {
            int n = label.length;
            boolean[] needs = new boolean[n];
            for (int j = 0; j < height; j++) {
                for (int i = 0; i < width; i++) {
                    int c = j * width + i;
                    boolean differs = false;
                    for (int dj = -1; dj <= 1 && !differs; dj++) {
                        for (int di = -1; di <= 1; di++) {
                            int ni = i + di, nj = j + dj;
                            if (ni < 0 || nj < 0 || ni >= width || nj >= height) continue;
                            int o = nj * width + ni;
                            if (raw[o] != raw[c] || base[o] != base[c]) {
                                differs = true;
                                break;
                            }
                        }
                    }
                    needs[c] = differs;
                }
            }
            // Every fine cell a basin's rim could reach is sampled, so the fine grid says "basin" exactly where the tree does
            for (ForodwaithGeography.Basin basin : ForodwaithGeography.basins()) {
                double reach = ForodwaithGeography.basinReach(basin) + BASIN_REFINE_PAD;
                int ia = Math.max(0, (int) Math.floor((basin.x() - reach - originX) / CELL));
                int ib = Math.min(width - 1, (int) Math.floor((basin.x() + reach - originX) / CELL));
                int ja = Math.max(0, (int) Math.floor((basin.z() - reach - originZ) / CELL));
                int jb = Math.min(height - 1, (int) Math.floor((basin.z() + reach - originZ) / CELL));
                for (int j = ja; j <= jb; j++) {
                    for (int i = ia; i <= ib; i++) {
                        double dx = originX + i * CELL + CELL / 2.0 - basin.x();
                        double dz = originZ + j * CELL + CELL / 2.0 - basin.z();
                        if (dx * dx + dz * dz <= reach * reach) needs[j * width + i] = true;
                    }
                }
            }

            int fw = fineWidth;
            fine = new byte[fw * fineHeight];
            fineRaw = new byte[fw * fineHeight];
            hole = new boolean[fw * fineHeight];
            int[] sampled = new int[fineHeight];
            IntStream.range(0, fineHeight).parallel().forEach(fj -> {
                ForodwaithGeography.Sample sample = new ForodwaithGeography.Sample();
                int done = 0;
                for (int fi = 0; fi < fw; fi++) {
                    int c = (fj >> 1) * width + (fi >> 1);
                    int s = fj * fw + fi;
                    int x = originX + fi * FINE + FINE / 2;
                    int z = originZ + fj * FINE + FINE / 2;
                    if (!deep[c] && !isBiomeSourceLand(x, z)) {
                        fine[s] = NONE;
                        fineRaw[s] = NONE;
                        continue;
                    }
                    if (!needs[c]) {
                        fine[s] = base[c];
                        fineRaw[s] = raw[c];
                        continue;
                    }
                    ForodwaithBiome r = ForodwaithGeography.rawBiome(x, z, sample);
                    done++;
                    fineRaw[s] = (byte) r.ordinal();
                    fine[s] = r == FROSTFIRE_BASIN ? BASIN : mapRaw(c, x, z, r.ordinal());
                }
                sampled[fj] = done;
            });
            for (int v : sampled) refined += v;
        }

        /** What the tree's landscape {@code r} became near coarse cell {@code c}: the nearest coarse cell of it in the 3x3. */
        private byte mapRaw(int c, int x, int z, int r) {
            int ci = c % width, cj = c / width;
            int best = -1;
            double bestDistance = Double.MAX_VALUE;
            for (int dj = -1; dj <= 1; dj++) {
                for (int di = -1; di <= 1; di++) {
                    int i = ci + di, j = cj + dj;
                    if (i < 0 || j < 0 || i >= width || j >= height) continue;
                    int o = j * width + i;
                    if (raw[o] != r) continue;
                    double dx = originX + i * CELL + CELL / 2.0 - x;
                    double dz = originZ + j * CELL + CELL / 2.0 - z;
                    double d = dx * dx + dz * dz;
                    if (d < bestDistance) {
                        bestDistance = d;
                        best = o;
                    }
                }
            }
            // A kept or merged cell of a non-basin landscape is never basin or -1
            return best >= 0 ? label[best] : base[c];
        }

        /**
         * The fine clean-up. First, every fine patch below its minimum that
         * touches another landscape has its coarse cells, and their neighbours,
         * put back to the coarse layout (which met the minimums), round after
         * round. Then whatever is still too small is merged into its
         * longest-bordering neighbour, smallest first, as on the coarse grid.
         * Each landscape's largest patch is never merged. A too-small patch
         * enclosed by a basin alone (a notch in its rim) becomes basin.
         */
        private void cleanFine() {
            int fw = fineWidth, fh = fineHeight, fn = fine.length;
            int[] comp = new int[fn];
            boolean[] lockedCell = new boolean[width * height];
            boolean[] newly = new boolean[width * height];

            for (int pass = 0; pass < MAX_LOCK_PASSES; pass++) {
                int count = components(fine, fw, fh, comp);
                FineStats st = fineStats(comp, count);
                int added = 0;
                Arrays.fill(newly, false);
                for (int s = 0; s < fn; s++) {
                    int p = comp[s];
                    if (p < 0 || !st.other[p] || st.kind[p] == BASIN || !fineTooSmall(st.kind[p], st.area[p])) continue;
                    int ci = (s % fw) >> 1, cj = (s / fw) >> 1;
                    for (int dj = -1; dj <= 1; dj++) {
                        for (int di = -1; di <= 1; di++) {
                            int i = ci + di, j = cj + dj;
                            if (i < 0 || j < 0 || i >= width || j >= height) continue;
                            int o = j * width + i;
                            if (lockedCell[o]) continue;
                            lockedCell[o] = true;
                            newly[o] = true;
                            added++;
                        }
                    }
                }
                if (added == 0) break;
                lockPasses = pass + 1;
                locked += added;
                for (int o = 0; o < newly.length; o++) {
                    if (!newly[o] || base[o] < 0) continue;
                    int i = o % width, j = o / width;
                    for (int b = 0; b < 2; b++) {
                        for (int a = 0; a < 2; a++) {
                            int s = (2 * j + b) * fw + 2 * i + a;
                            if (fine[s] >= 0 && fine[s] != BASIN) fine[s] = base[o];
                        }
                    }
                }
            }

            int[] border = new int[COUNT];
            for (int pass = 0; pass < MAX_PASSES; pass++) {
                int count = components(fine, fw, fh, comp);
                FineStats st = fineStats(comp, count);
                int[] startAt = new int[count + 1];
                int[] cells = cellsByPatch(comp, count, st.area, startAt);
                int[] largest = largestPerLandscape(st, count);

                boolean changed = false;
                // Notches in a basin's rim: a speck touching nothing but the basin
                for (int p = 0; p < count; p++) {
                    if (st.kind[p] == BASIN || st.other[p] || st.cut[p] || !st.basin[p]) continue;
                    if (!fineTooSmall(st.kind[p], st.area[p])) continue;
                    for (int k = startAt[p]; k < startAt[p + 1]; k++) {
                        fine[cells[k]] = BASIN;
                        hole[cells[k]] = true;
                    }
                    holes++;
                    changed = true;
                }

                final FineStats fs = st;
                Integer[] small = IntStream.range(0, count)
                        .filter(p -> fs.kind[p] != BASIN && fs.other[p] && largest[fs.kind[p]] != p
                                && fineTooSmall(fs.kind[p], fs.area[p]))
                        .boxed().toArray(Integer[]::new);
                Arrays.sort(small, (a, b) -> fs.area[a] != fs.area[b] ? Integer.compare(fs.area[a], fs.area[b]) : Integer.compare(a, b));
                for (int p : small) {
                    int target = neighbour(fine, fw, fh, comp, p, st.kind[p], cells, startAt[p], startAt[p + 1], border);
                    if (target < 0) continue;
                    for (int k = startAt[p]; k < startAt[p + 1]; k++) fine[cells[k]] = (byte) target;
                    fineMerged++;
                    changed = true;
                }
                finePasses = pass + 1;
                if (!changed) break;
            }

            // What is left below minimum, for the log and the report
            int count = components(fine, fw, fh, comp);
            FineStats st = fineStats(comp, count);
            for (int p = 0; p < count; p++) {
                if (st.kind[p] == BASIN || !fineTooSmall(st.kind[p], st.area[p])) continue;
                if (st.cut[p]) residueCut++;
                else residueInland++;
            }
            if (residueInland > 0) {
                LOTRMod.LOGGER.warn("Forodwaith patches: {} fine patches below minimum touch no sea, river or border "
                        + "(a landscape whose largest patch is too small)", residueInland);
            }
        }

        private static final class FineStats {
            int[] area;
            byte[] kind;
            /** Touches another (non-basin) landscape. */
            boolean[] other;
            /** Touches off-land (sea, river, another region) or the grid's edge. */
            boolean[] cut;
            /** Touches a basin. */
            boolean[] basin;
        }

        private FineStats fineStats(int[] comp, int count) {
            int fw = fineWidth, fh = fineHeight;
            FineStats st = new FineStats();
            st.area = new int[count];
            st.kind = new byte[count];
            st.other = new boolean[count];
            st.cut = new boolean[count];
            st.basin = new boolean[count];
            for (int s = 0; s < fine.length; s++) {
                int p = comp[s];
                if (p < 0) continue;
                st.area[p]++;
                st.kind[p] = fine[s];
                int i = s % fw, j = s / fw;
                if (i == 0 || j == 0 || i == fw - 1 || j == fh - 1) st.cut[p] = true;
                for (int k = 0; k < 4; k++) {
                    int ni = i + (k == 0 ? 1 : k == 1 ? -1 : 0);
                    int nj = j + (k == 2 ? 1 : k == 3 ? -1 : 0);
                    if (ni < 0 || nj < 0 || ni >= fw || nj >= fh) continue;
                    byte l = fine[nj * fw + ni];
                    if (l == fine[s]) continue;
                    if (l < 0) st.cut[p] = true;
                    else if (l == BASIN) st.basin[p] = true;
                    else if (fine[s] != BASIN) st.other[p] = true;
                }
            }
            return st;
        }

        private static int[] largestPerLandscape(FineStats st, int count) {
            int[] largest = new int[COUNT];
            Arrays.fill(largest, -1);
            for (int p = 0; p < count; p++) {
                int b = st.kind[p];
                if (largest[b] < 0 || st.area[p] > st.area[largest[b]]) largest[b] = p;
            }
            return largest;
        }

        /**
         * The lookup grid: {@link #fine} with each off-land cell given the
         * landscape of the nearest land cell, through a chain of off-land cells,
         * and likewise each basin cell through basin cells. The two are kept
         * apart so a chain of either kind leads back to a landscape patch through
         * cells of its own kind. The proof in the class comment needs that.
         */
        private void buildLookup() {
            lookup = fine.clone();
            dilate(fine, lookup, fineWidth, fineHeight, false);
            dilate(fine, lookup, fineWidth, fineHeight, true);
        }

        /**
         * The terrain mask: in each coarse cell, the commonest change of
         * landscape among its fine cells (tree's landscape to final one), spread
         * a couple of cells, never into a kept cell of the landscape moved away.
         */
        private void buildMask() {
            int n = label.length;
            int fw = fineWidth;
            boolean[] kept = new boolean[n];
            boolean any = false;
            byte[] pf = new byte[4], pt = new byte[4];
            int[] pc = new int[4];
            for (int c = 0; c < n; c++) {
                int i = c % width, j = c / width;
                int pairs = 0;
                for (int b = 0; b < 2; b++) {
                    for (int a = 0; a < 2; a++) {
                        int s = (2 * j + b) * fw + 2 * i + a;
                        byte r = fineRaw[s], l = fine[s];
                        if (r < 0 || l < 0 || r == BASIN || l == BASIN || r == l) continue;
                        int k = 0;
                        while (k < pairs && (pf[k] != r || pt[k] != l)) k++;
                        if (k == pairs) {
                            pf[k] = r;
                            pt[k] = l;
                            pc[k] = 0;
                            pairs++;
                        }
                        pc[k]++;
                    }
                }
                if (pairs == 0) {
                    kept[c] = true;
                    continue;
                }
                int best = 0;
                for (int k = 1; k < pairs; k++) if (pc[k] > pc[best]) best = k;
                from[c] = pf[best];
                to[c] = pt[best];
                any = true;
            }
            if (!any) return;
            for (int step = 0; step < MASK_DILATION; step++) {
                byte[] f = from.clone();
                byte[] t = to.clone();
                for (int j = 0; j < height; j++) {
                    for (int i = 0; i < width; i++) {
                        int c = j * width + i;
                        if (f[c] >= 0) continue;
                        for (int d = 0; d < 4; d++) {
                            int ni = i + (d == 0 ? 1 : d == 1 ? -1 : 0);
                            int nj = j + (d == 2 ? 1 : d == 3 ? -1 : 0);
                            if (ni < 0 || nj < 0 || ni >= width || nj >= height) continue;
                            int o = nj * width + ni;
                            if (f[o] < 0) continue;
                            // Never reach into a kept patch of the very landscape being moved away
                            if (raw[c] == f[o] && kept[c]) continue;
                            from[c] = f[o];
                            to[c] = t[o];
                            break;
                        }
                    }
                }
            }
        }
    }

    // ================================================================ shared grid helpers

    static boolean tooSmall(ForodwaithBiome biome, int cells, double inset) {
        if (biome == FROSTFIRE_BASIN) return false;
        double d = MIN_DIAMETER.get(biome);
        double area = (double) cells * CELL * CELL;
        if (area < Math.PI * d * d / 4.0) return true;
        return biome != FROZEN_FJORDS && inset < d * CORE_FRACTION;
    }

    private static boolean fineTooSmall(byte kind, int cells) {
        return belowMinimum(VALUES[kind], (double) cells * FINE * FINE);
    }

    /** Cells of each patch, contiguous, by counting sort; fills {@code startAt} (length count + 1). */
    private static int[] cellsByPatch(int[] comp, int count, int[] area, int[] startAt) {
        for (int c = 0; c < count; c++) startAt[c + 1] = startAt[c] + area[c];
        int[] fill = Arrays.copyOf(startAt, count);
        int[] cells = new int[startAt[count]];
        for (int c = 0; c < comp.length; c++) if (comp[c] >= 0) cells[fill[comp[c]]++] = c;
        return cells;
    }

    /**
     * The landscape patch {@code c} shares the longest border with, by the
     * labels as they stand (so a cascade of small patches settles into a big
     * one), or -1 to leave it: if it touches nothing else, or now touches its own
     * kind (it was joined by a merge this pass, so is measured again next pass).
     * Basins are never a target; fjords only if nothing else is.
     */
    private static int neighbour(byte[] label, int width, int height, int[] comp, int c, byte own,
                                 int[] cells, int from, int until, int[] border) {
        Arrays.fill(border, 0);
        for (int k = from; k < until; k++) {
            int cell = cells[k];
            int i = cell % width, j = cell / width;
            for (int d = 0; d < 4; d++) {
                int ni = i + (d == 0 ? 1 : d == 1 ? -1 : 0);
                int nj = j + (d == 2 ? 1 : d == 3 ? -1 : 0);
                if (ni < 0 || nj < 0 || ni >= width || nj >= height) continue;
                int other = nj * width + ni;
                if (comp[other] == c) continue;
                int l = label[other];
                if (l < 0) continue;
                if (l == own) return -1;
                if (l == BASIN) continue;
                border[l]++;
            }
        }
        // Dry ground never becomes fjord while any land neighbour will take it
        int best = -1;
        for (int l = 0; l < COUNT; l++) {
            if (l == FJORD && own != FJORD) continue;
            if (border[l] > 0 && (best < 0 || border[l] > border[best])) best = l;
        }
        if (best < 0 && border[FJORD] > 0) best = FJORD;
        return best;
    }

    /**
     * Breadth-first fill: every cell of {@code src} that is a landscape (not -1,
     * not basin) is a source. Then {@code out} gets, in each basin cell (if
     * {@code intoBasin}) or each -1 cell (if not), the landscape of the source
     * it is reached from through cells of that kind only. Unreached cells keep
     * their value. Fixed scan and neighbour order, so deterministic.
     */
    private static void dilate(byte[] src, byte[] out, int width, int height, boolean intoBasin) {
        int n = src.length;
        int[] queue = new int[n];
        boolean[] done = new boolean[n];
        int head = 0, tail = 0;
        for (int c = 0; c < n; c++) {
            if (src[c] >= 0 && src[c] != BASIN) {
                queue[tail++] = c;
                done[c] = true;
            }
        }
        while (head < tail) {
            int c = queue[head++];
            int i = c % width, j = c / width;
            for (int d = 0; d < 4; d++) {
                int ni = i + (d == 0 ? 1 : d == 1 ? -1 : 0);
                int nj = j + (d == 2 ? 1 : d == 3 ? -1 : 0);
                if (ni < 0 || nj < 0 || ni >= width || nj >= height) continue;
                int o = nj * width + ni;
                if (done[o]) continue;
                if (intoBasin ? src[o] != BASIN : src[o] >= 0) continue;
                done[o] = true;
                out[o] = out[c];
                queue[tail++] = o;
            }
        }
    }

    /**
     * Connected (four-way) patches of equal non-negative label. Fills {@code comp}
     * with each cell's patch, -1 for unlabelled cells, and returns the count.
     */
    static int components(byte[] label, int width, int height, int[] comp) {
        Arrays.fill(comp, -1);
        int[] stack = new int[label.length];
        int count = 0;
        for (int start = 0; start < label.length; start++) {
            if (label[start] < 0 || comp[start] >= 0) continue;
            byte l = label[start];
            int top = 0;
            stack[top++] = start;
            comp[start] = count;
            while (top > 0) {
                int c = stack[--top];
                int i = c % width, j = c / width;
                if (i > 0 && comp[c - 1] < 0 && label[c - 1] == l) { comp[c - 1] = count; stack[top++] = c - 1; }
                if (i < width - 1 && comp[c + 1] < 0 && label[c + 1] == l) { comp[c + 1] = count; stack[top++] = c + 1; }
                if (j > 0 && comp[c - width] < 0 && label[c - width] == l) { comp[c - width] = count; stack[top++] = c - width; }
                if (j < height - 1 && comp[c + width] < 0 && label[c + width] == l) { comp[c + width] = count; stack[top++] = c + width; }
            }
            count++;
        }
        return count;
    }

    // ================================================================ lookups

    /**
     * The landscape at a block, given the decision tree's answer there
     * ({@code raw}); {@code p} is the sample it came from (kept for callers).
     *
     * <ol>
     *   <li>Where the tree says basin, basin: the rims stay exactly as built.</li>
     *   <li>In a fine cell filled as a notch of a basin's rim, basin.</li>
     *   <li>Where all four surrounding fine centres are basin, basin: closes
     *       notches smaller than a fine cell.</li>
     *   <li>Otherwise the bilinear interpolation of the four surrounding fine
     *       centres' lookup labels, taking the landscape with the largest summed
     *       weight. Ties go to the largest single corner weight, then the lower
     *       ordinal.</li>
     * </ol>
     *
     * <p>At a fine centre this returns that cell's fine label, exactly: its own
     * weight is 1. A fine cell is basin only where the tree says basin at its
     * centre (rule 1) or it is a notch (rule 2). That is the identity the class
     * comment's proof rests on.
     */
    static ForodwaithBiome resolve(int x, int z, ForodwaithGeography.Sample p, ForodwaithBiome raw) {
        if (raw == FROSTFIRE_BASIN) return raw;
        Grid g = grid;
        if (g == null || g.lookup == null) return raw;
        int fw = g.fineWidth;
        int hi = Math.floorDiv(x - g.originX, FINE), hj = Math.floorDiv(z - g.originZ, FINE);
        if (hi >= 0 && hj >= 0 && hi < fw && hj < g.fineHeight && g.hole[hj * fw + hi]) return FROSTFIRE_BASIN;

        double fx = (x - g.originX) / (double) FINE - 0.5;
        double fz = (z - g.originZ) / (double) FINE - 0.5;
        int i0 = Mth.floor(fx), j0 = Mth.floor(fz);
        if (i0 < 0 || j0 < 0 || i0 + 1 >= fw || j0 + 1 >= g.fineHeight) return raw;
        int c00 = j0 * fw + i0, c10 = c00 + 1, c01 = c00 + fw, c11 = c01 + 1;
        byte[] f = g.fine;
        if (f[c00] == BASIN && f[c10] == BASIN && f[c01] == BASIN && f[c11] == BASIN) return FROSTFIRE_BASIN;

        double tx = fx - i0, tz = fz - j0;
        double w00 = (1.0 - tx) * (1.0 - tz), w10 = tx * (1.0 - tz), w01 = (1.0 - tx) * tz, w11 = tx * tz;
        byte[] lk = g.lookup;
        int l00 = lk[c00], l10 = lk[c10], l01 = lk[c01], l11 = lk[c11];

        int best = -1;
        double bestShare = 0.0, bestPeak = 0.0;
        for (int k = 0; k < 4; k++) {
            int l = k == 0 ? l00 : k == 1 ? l10 : k == 2 ? l01 : l11;
            if (l < 0 || l == BASIN || l == best) continue;
            double share = (l00 == l ? w00 : 0.0) + (l10 == l ? w10 : 0.0) + (l01 == l ? w01 : 0.0) + (l11 == l ? w11 : 0.0);
            if (share <= 0.0) continue;
            double peak = Math.max(Math.max(l00 == l ? w00 : 0.0, l10 == l ? w10 : 0.0),
                    Math.max(l01 == l ? w01 : 0.0, l11 == l ? w11 : 0.0));
            if (best < 0 || share > bestShare
                    || (share == bestShare && (peak > bestPeak || (peak == bestPeak && l < best)))) {
                best = l;
                bestShare = share;
                bestPeak = peak;
            }
        }
        return best >= 0 ? VALUES[best] : raw;
    }

    /**
     * Moves the terrain weights of landscapes moved away (merged, grown over
     * or cleaned up) to what they became, through a cubic B-spline over the
     * coarse grid, so the move fades in and out smoothly. Weights stay
     * non-negative and keep their sum.
     */
    static void adjustWeights(int x, int z, double[] weights) {
        Grid g = grid;
        if (g == null) return;
        double fx = (x - g.originX) / (double) CELL - 0.5;
        double fz = (z - g.originZ) / (double) CELL - 0.5;
        int i0 = Mth.floor(fx), j0 = Mth.floor(fz);
        if (i0 + 2 < 0 || j0 + 2 < 0 || i0 - 1 >= g.width || j0 - 1 >= g.height) return;

        boolean any = false;
        for (int b = 0; b < 4 && !any; b++) {
            int j = j0 - 1 + b;
            if (j < 0 || j >= g.height) continue;
            for (int a = 0; a < 4; a++) {
                int i = i0 - 1 + a;
                if (i >= 0 && i < g.width && g.from[j * g.width + i] >= 0) {
                    any = true;
                    break;
                }
            }
        }
        if (!any) return;

        double tx = fx - i0, tz = fz - j0;
        double[] original = ORIGINAL.get();
        System.arraycopy(weights, 0, original, 0, COUNT);
        for (int b = 0; b < 4; b++) {
            int j = j0 - 1 + b;
            if (j < 0 || j >= g.height) continue;
            double kz = bSpline(b, tz);
            for (int a = 0; a < 4; a++) {
                int i = i0 - 1 + a;
                if (i < 0 || i >= g.width) continue;
                int c = j * g.width + i;
                int f = g.from[c];
                if (f < 0) continue;
                double moved = original[f] * kz * bSpline(a, tx);
                if (moved <= 0.0) continue;
                moved = Math.min(moved, weights[f]);
                weights[f] -= moved;
                weights[g.to[c]] += moved;
            }
        }
    }

    /** Uniform cubic B-spline weight of the {@code k}th of four neighbouring cells. */
    private static double bSpline(int k, double t) {
        double t2 = t * t;
        double t3 = t2 * t;
        return switch (k) {
            case 0 -> (1.0 - 3.0 * t + 3.0 * t2 - t3) / 6.0;
            case 1 -> (4.0 - 6.0 * t2 + 3.0 * t3) / 6.0;
            case 2 -> (1.0 + 3.0 * t + 3.0 * t2 - 3.0 * t3) / 6.0;
            default -> t3 / 6.0;
        };
    }
}
