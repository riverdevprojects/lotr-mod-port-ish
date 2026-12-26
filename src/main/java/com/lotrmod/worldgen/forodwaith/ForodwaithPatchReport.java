package com.lotrmod.worldgen.forodwaith;

import com.lotrmod.worldgen.LandmaskLoader;
import com.lotrmod.worldgen.Region;
import com.lotrmod.worldgen.RegionMapLoader;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

/**
 * The minimum-size check. It samples Forodwaith on a fine lattice, finds
 * every connected patch of each landscape, and reports per landscape before
 * minimum sizes are enforced (the raw decision tree) and after (what is
 * actually generated), against {@link ForodwaithPatches#MIN_DIAMETER}.
 *
 * <p>"Diameter" here is that of a disc of the patch's area, tested with
 * {@link ForodwaithPatches#belowMinimum}, the same test the enforcement uses.
 *
 * <p>Patches below minimum after enforcement fall into two kinds, counted
 * separately:
 *
 * <ul>
 *   <li><b>Inland</b>: touching no sample outside Forodwaith's land. These must be
 *       none; any one fails the report.</li>
 *   <li><b>Cut</b>: touching the sea, a river channel, another region or the
 *       sampled area's edge. Such a patch is a piece of a larger patch that the
 *       map itself cuts short: the coastline, the river map and the painted
 *       regions are fixed, and must not change. It is not a speck inside another
 *       landscape. Why only cut pieces can remain: this lattice is the patch
 *       grid's fine lattice ({@link #STEP} = {@link ForodwaithPatches#FINE}, same
 *       offsets), and the lookup returns the fine label exactly at every
 *       lattice point, so an inland patch here contains a whole fine patch, and
 *       every fine patch the clean-up left below minimum touches off-land
 *       (proof in {@link ForodwaithPatches}).</li>
 * </ul>
 *
 * <p>The report also fails if any landscape has no patch at all after
 * enforcement, or (if it had any before) no patch of at least its minimum.
 *
 * <p>The cross-check line compares every sample with the patch grid's fine
 * label ({@link ForodwaithPatches#fineLabel}). Label mismatches must be 0: they
 * would mean the biome source is not answering from the grid. Land mismatches
 * (the biome source calls a spot land that the grid doesn't, or the other way
 * round) are expected to be 0 as the land test is reproduced exactly. If not,
 * they are harmless to the inland guarantee, and say where.
 *
 * <p>Run it with {@code /forodwaith patches} in game (which samples the real
 * biome source), or start the server with
 * {@code -Dlotrmod.forodwaithPatchReport=true} to log it once the maps load.
 */
public final class ForodwaithPatchReport {
    private ForodwaithPatchReport() {}

    /** Sample spacing, in blocks: the patch grid's fine spacing, on the same lattice (x, z = 4 mod 8). */
    public static final int STEP = ForodwaithPatches.FINE;

    /** The landscape at a block, or null where it isn't one of Forodwaith's (sea, rivers, other regions). */
    @FunctionalInterface
    public interface Sampler {
        ForodwaithBiome at(int x, int z);
    }

    /** One landscape's patch statistics. */
    public static final class Stats {
        public int patches, inland, belowMin, belowMinInland;
        public double smallest = Double.MAX_VALUE, smallestInland = Double.MAX_VALUE, largest = 0.0;
    }

    /** The decision tree's answer on Forodwaith's land (unwarped region map and landmask), before minimum sizes. */
    public static ForodwaithBiome before(int x, int z) {
        if (RegionMapLoader.getRegion(x, z) != Region.FORODWAITH) return null;
        if (LandmaskLoader.isLoaded() && LandmaskLoader.getShoreDistance(x, z) <= 0.0) return null;
        return ForodwaithGeography.rawBiome(x, z);
    }

    /** The geography's final answer wherever the biome source would ask it, after minimum sizes. */
    public static ForodwaithBiome after(int x, int z) {
        if (!ForodwaithPatches.isBiomeSourceLand(x, z)) return null;
        return ForodwaithGeography.biome(x, z);
    }

    private record Sampled(int x0, int z0, int w, int h, byte[] label) {
        int x(int i) {
            return (x0 + i) * STEP + STEP / 2;
        }

        int z(int j) {
            return (z0 + j) * STEP + STEP / 2;
        }
    }

    private static Sampled sample(Sampler sampler, int[] extent) {
        int x0 = Math.floorDiv(extent[0], STEP), z0 = Math.floorDiv(extent[1], STEP);
        int w = Math.floorDiv(extent[2], STEP) - x0 + 1;
        int h = Math.floorDiv(extent[3], STEP) - z0 + 1;
        byte[] label = new byte[w * h];
        Sampled s = new Sampled(x0, z0, w, h, label);
        IntStream.range(0, h).parallel().forEach(j -> {
            for (int i = 0; i < w; i++) {
                ForodwaithBiome b = sampler.at(s.x(i), s.z(j));
                label[j * w + i] = b == null ? (byte) -1 : (byte) b.ordinal();
            }
        });
        return s;
    }

    /** Patch statistics for every landscape, indexed by ordinal; null if the geography isn't built. */
    public static Stats[] measure(Sampler sampler) {
        int[] extent = ForodwaithGeography.extent();
        return extent == null ? null : stats(sample(sampler, extent));
    }

    private static Stats[] stats(Sampled s) {
        int w = s.w(), h = s.h();
        byte[] label = s.label();
        int[] comp = new int[label.length];
        int count = ForodwaithPatches.components(label, w, h, comp);
        int[] area = new int[count];
        byte[] kind = new byte[count];
        boolean[] edge = new boolean[count];
        for (int j = 0; j < h; j++) {
            for (int i = 0; i < w; i++) {
                int c = j * w + i;
                if (comp[c] < 0) continue;
                area[comp[c]]++;
                kind[comp[c]] = label[c];
                if (i == 0 || j == 0 || i == w - 1 || j == h - 1
                        || label[c - 1] < 0 || label[c + 1] < 0 || label[c - w] < 0 || label[c + w] < 0) {
                    edge[comp[c]] = true;
                }
            }
        }

        Stats[] stats = new Stats[ForodwaithBiome.COUNT];
        for (int b = 0; b < stats.length; b++) stats[b] = new Stats();
        for (int c = 0; c < count; c++) {
            ForodwaithBiome biome = ForodwaithBiome.byOrdinal(kind[c]);
            Stats st = stats[kind[c]];
            double blocks = area[c] * (double) STEP * STEP;
            double diameter = 2.0 * Math.sqrt(blocks / Math.PI);
            boolean below = ForodwaithPatches.belowMinimum(biome, blocks);
            st.patches++;
            st.smallest = Math.min(st.smallest, diameter);
            st.largest = Math.max(st.largest, diameter);
            if (below) st.belowMin++;
            if (!edge[c]) {
                st.inland++;
                st.smallestInland = Math.min(st.smallestInland, diameter);
                if (below) st.belowMinInland++;
            }
        }
        return stats;
    }

    /** The report, one line per landscape, ending with an overall PASS/FAIL line. */
    public static List<String> report(Sampler before, Sampler after) {
        List<String> lines = new ArrayList<>();
        int[] extent = ForodwaithGeography.extent();
        if (extent == null) {
            lines.add("Forodwaith patch report: geography not built (maps not loaded, or no Forodwaith)");
            return lines;
        }
        Stats[] a = stats(sample(before, extent));
        Sampled afterSamples = sample(after, extent);
        Stats[] b = stats(afterSamples);

        lines.add(String.format("Forodwaith patch sizes, sampled every %d blocks on the patch grid's fine lattice; "
                + "diameter of equal-area disc. inland = touching no sea/river/other region; "
                + "cut = touching one (cut short by the map, allowed). Grid ready: %s", STEP, ForodwaithPatches.isReady()));
        lines.addAll(ForodwaithPatches.summary());

        List<String> failures = new ArrayList<>();
        for (ForodwaithBiome biome : ForodwaithBiome.values()) {
            Stats s0 = a[biome.ordinal()], s1 = b[biome.ordinal()];
            lines.add(String.format("%-22s min %4d | before: %4d patches, smallest %s (inland %s), largest %s, %d below min (%d inland)"
                            + " | after: %4d patches, smallest %s (inland %s), largest %s, below min: %d inland, %d cut",
                    biome.displayName(), biome.minDiameter(),
                    s0.patches, size(s0.smallest), size(s0.smallestInland), size(s0.largest), s0.belowMin, s0.belowMinInland,
                    s1.patches, size(s1.smallest), size(s1.smallestInland), size(s1.largest),
                    s1.belowMinInland, s1.belowMin - s1.belowMinInland));
            if (s1.patches == 0) {
                failures.add(biome.displayName() + " has no patches" + (s0.patches == 0 ? " (none before either)" : ""));
            } else if (s0.patches > 0 && ForodwaithPatches.belowMinimum(biome, Math.PI * s1.largest * s1.largest / 4.0)) {
                failures.add(biome.displayName() + " has no patch of its minimum size");
            }
            if (s1.belowMinInland > 0) {
                failures.add(biome.displayName() + " has " + s1.belowMinInland + " inland patch(es) below minimum");
            }
        }

        // Cross-check: the biome source must answer the fine grid's label at every lattice point
        long labelMismatch = 0, landMismatch = 0;
        int firstX = 0, firstZ = 0;
        boolean seen = false;
        byte[] label = afterSamples.label();
        for (int j = 0; j < afterSamples.h(); j++) {
            for (int i = 0; i < afterSamples.w(); i++) {
                int x = afterSamples.x(i), z = afterSamples.z(j);
                byte got = label[j * afterSamples.w() + i];
                ForodwaithBiome expected = ForodwaithPatches.fineLabel(x, z);
                if (got < 0 && expected == null) continue;
                if (got < 0 || expected == null) {
                    landMismatch++;
                } else if (got != expected.ordinal()) {
                    labelMismatch++;
                    if (!seen) {
                        seen = true;
                        firstX = x;
                        firstZ = z;
                    }
                }
            }
        }
        lines.add(String.format("Cross-check against the patch grid: %d label mismatches (must be 0%s), "
                        + "%d land mismatches (expected 0; harmless to the inland guarantee)",
                labelMismatch, seen ? String.format("; first at %d, %d", firstX, firstZ) : "", landMismatch));
        if (ForodwaithPatches.isReady() && labelMismatch > 0) {
            failures.add(labelMismatch + " samples where the biome source disagrees with the patch grid");
        }

        if (failures.isEmpty()) {
            lines.add("PASS: every landscape present, each with a patch of at least its minimum; "
                    + "no inland patch below its minimum after enforcement");
        } else {
            lines.add("FAIL: " + String.join("; ", failures));
        }
        return lines;
    }

    private static String size(double d) {
        return d == Double.MAX_VALUE || d <= 0.0 ? "-" : String.format("%.0f", d);
    }
}
