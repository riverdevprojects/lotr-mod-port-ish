package com.lotrmod.worldgen.forodwaith;

import com.lotrmod.LOTRMod;
import com.lotrmod.worldgen.DistanceTransform;
import com.lotrmod.worldgen.LandmaskLoader;
import com.lotrmod.worldgen.Region;
import com.lotrmod.worldgen.RegionMapLoader;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.synth.PerlinSimplexNoise;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static com.lotrmod.worldgen.forodwaith.ForodwaithBiome.*;

/**
 * Where each of Forodwaith's fifteen landscapes lies.
 *
 * <p>Nothing here is laid out per chunk or on a grid. Every landscape follows
 * from a handful of continuous fields, so neighbours are always ones that make
 * sense together and their borders are smooth curves:
 *
 * <ul>
 *   <li><b>How far north</b>: {@code border}, the distance to the nearest land
 *       of another region (Arnor, the Grey Mountains, the Rhovanian plains:
 *       Forodwaith's southern edge), against {@code coast}, the distance to
 *       the sea. {@code lat = border / (border + coast)} runs from 0 at the
 *       southern border to 1 on the coast however wide the land is, and
 *       {@code cold} is that with a little wobble.</li>
 *   <li><b>How near the mountains</b>: distance to the Grey and Misty
 *       Mountains, whose northern flanks rise as the Frostbitten Highlands.</li>
 *   <li>Seeded noises for relief, woodland, haunting, dryness, ruin, crystal
 *       and peaks, sampled through a domain warp so edges wander.</li>
 * </ul>
 *
 * <p>From south to north that gives: highland foothills under the mountains;
 * a belt of woods ({@code NORTHERN_TAIGA}, with {@code WITHERED_NORTH} deep
 * inside it, never touching the open ground, always ringed by ordinary taiga;
 * where the cut Frosthaunted Forest stood, the taiga simply carries on), thinning through the scattered
 * conifers of {@code AURORA_FIELDS} into {@code FROZEN_TUNDRA}; then open cold
 * country, {@code FROZEN_TUNDRA} and {@code WHITEOUT_PLAINS}, with the ruin
 * lands ({@code PALE_WASTES}, and nearer the ice {@code FORGOTTEN_ICEFIELDS})
 * where a slow noise says an old realm stood; {@code PERMAFROST_BARRENS} in a
 * ring along the ice; and then the connected ice belt, broken up along its
 * edge and its sea front ({@code SHATTERED_GLACIER}), with the
 * {@code ICEFANG_MOUNTAINS} as a spine along its middle, hollows of
 * {@code CRYSTAL_ICE_FIELDS}, and the rest {@code GLACIAL_EXPANSE}. Where the
 * ice reaches the sea, {@link ForodwaithFjords} cuts {@code FROZEN_FJORDS}
 * into it; and here and there in the open middle country lies a small, rare
 * {@code FROSTFIRE_BASIN}.
 *
 * <p>The choice is made by a decision tree whose every split is a smoothstep
 * rather than a hard threshold. Following the splits that are more than half
 * gives the biome; multiplying them down every branch gives each landscape a
 * share of the ground here, which {@link ForodwaithTerrain} blends the shapes
 * of the land with. So the biome and the ground always agree, and the ground
 * changes gradually over each border rather than stepping.
 *
 * <p>The tree's answer is then held to a minimum patch size per landscape by
 * {@link ForodwaithPatches}, which grows any landscape that would otherwise
 * vanish, merges specks and slivers into a neighbour and moves their ground
 * with them ({@link #biome}, {@link #terrainWeights}).
 *
 * <p>All of it is a pure function of the maps and fixed seeds, like the rest of
 * Middle-earth's shape: the same in every world, and the same whichever chunk
 * asks.
 */
public final class ForodwaithGeography {
    private ForodwaithGeography() {}

    // ------------------------------------------------------------ map fields
    private static final int PIXEL = RegionMapLoader.BLOCKS_PER_PIXEL;
    private static final int PIXELS_PER_CELL = 2;
    private static final double CELL = PIXEL * PIXELS_PER_CELL;
    /** Map pixels beyond Forodwaith's own read for its fields, so land just past it counts. */
    private static final int MARGIN_PIXELS = 96;
    /** Cap on the distance fields, in blocks. */
    private static final double FAR = 6000.0;
    /** What the fields read before the maps load, so lookups still answer something sensible. */
    private static final double UNLOADED_DISTANCE = 1000.0;

    // ------------------------------------------------------------ warp
    private static final double WARP_SCALE = 1.0 / 520.0;
    private static final double WARP_BLOCKS = 150.0;

    // ------------------------------------------------------------ bands, in "cold" (0 south .. 1 coast)
    /** How far the cold wanders either side of the true latitude. */
    private static final double COLD_WOBBLE = 0.08;
    /** Below this the land is the southern, wooded belt. */
    static final double SOUTH_EDGE = 0.34;
    /** Fade either side of a band's edge, in cold. */
    private static final double BAND_FADE = 0.025;
    /** Ruin lands nearer the ice than this are the Forgotten Icefields, the rest the Pale Wastes. */
    static final double FORGOTTEN_EDGE = 0.48;
    /** Open land colder than this, along the ice, is the Permafrost Barrens. */
    static final double PERIGLACIAL_EDGE = 0.555;
    /** Colder than this is the ice belt... */
    static final double ICE_EDGE = 0.64;
    private static final double ICE_FADE = 0.025;
    /** ...given at least this many blocks from the southern border. */
    static final double ICE_MIN_BORDER = 650.0;
    private static final double ICE_BORDER_FADE = 150.0;
    /** The ice's broken margin, in cold past its edge. */
    static final double ICE_MARGIN = 0.065;
    /** The ice's broken sea front, in blocks from the coast. */
    static final double ICE_FRONT = 140.0;
    private static final double ICE_FRONT_FADE = 40.0;
    /** The Icefang spine runs along this cold, through the middle of the ice. */
    static final double SPINE_COLD = 0.84;
    private static final double SPINE_HALF_WIDTH = 0.12;
    private static final double PEAK_NOISE = 0.9;
    private static final double ICEFANG_EDGE = 0.5;
    private static final double ICEFANG_FADE = 0.06;

    // ------------------------------------------------------------ noise splits
    private static final double RELIEF_EDGE = 0.26, RELIEF_FADE = 0.04;
    /** Highland foothills reach this far from the mountains, give or take relief. */
    private static final double FOOTHILL_DISTANCE = 260.0, FOOTHILL_VARIATION = 160.0, FOOTHILL_FADE = 80.0;
    /** Woods lean southward: this much more wood score at the border than at the belt's edge. */
    private static final double WOOD_SOUTH_BIAS = 0.20;
    static final double WOOD_EDGE = 0.04;
    /** Haunted woods only this far into the woods, so taiga always rings them. */
    private static final double DEEP_WOOD_EDGE = 0.12;
    /** The scattered conifers of the Aurora Fields, just short of the woods. */
    private static final double SPARSE_EDGE = -0.08;
    private static final double WOOD_FADE = 0.03;
    private static final double HAUNT_EDGE = 0.26, HAUNT_FADE = 0.04;
    private static final double RUIN_EDGE = 0.24, RUIN_FADE = 0.04;
    private static final double DRY_EDGE = 0.04, DRY_FADE = 0.04;
    private static final double CRYSTAL_EDGE = 0.20, CRYSTAL_FADE = 0.04;

    // ------------------------------------------------------------ frostfire basins
    /** One chance at a basin in each square this many blocks across. */
    static final int BASIN_CELL = 1100;
    private static final double BASIN_CHANCE = 0.5;
    private static final int BASIN_INSET = 200;
    private static final double BASIN_MIN_RADIUS = 80.0, BASIN_RADIUS_SPREAD = 45.0;
    private static final double BASIN_EDGE_WOBBLE = 14.0, BASIN_EDGE_FADE = 12.0;
    private static final long BASIN_SEED = 0x6A09E667F3BCC909L;

    private static final PerlinSimplexNoise WARP_X = noise(91001L, 0, 1);
    private static final PerlinSimplexNoise WARP_Z = noise(91002L, 0, 1);
    private static final PerlinSimplexNoise COLD = noise(91003L, 0, 1, 2);
    private static final PerlinSimplexNoise RELIEF = noise(91004L, 0, 1, 2);
    private static final PerlinSimplexNoise WOOD = noise(91005L, 0, 1, 2);
    private static final PerlinSimplexNoise HAUNT = noise(91006L, 0, 1);
    private static final PerlinSimplexNoise DRY = noise(91007L, 0, 1, 2);
    private static final PerlinSimplexNoise RUIN = noise(91008L, 0, 1);
    private static final PerlinSimplexNoise CRYSTAL = noise(91009L, 0, 1);
    private static final PerlinSimplexNoise PEAKS = noise(91010L, 0, 1);
    private static final PerlinSimplexNoise BASIN_EDGE = noise(91011L, 0);

    private static volatile Fields fields;

    /** Everything known about one spot, reused per thread. */
    public static final class Sample {
        /** The spot sampled. */
        public int x, z;
        /** Blocks to the nearest land of another region: how far north of the southern border. */
        public double border;
        /** Blocks to the sea, smoothed. */
        public double coast;
        /** Blocks to the nearest mountain range. */
        public double mountain;
        /** 0 at the southern border to 1 on the coast. */
        public double lat;
        /** {@link #lat}, wobbled. */
        public double cold;
        public double relief, wood, haunt, dry, ruin, crystal, peaks;
        /** Share of a fjord here ({@link ForodwaithFjords}), 0 to 1. */
        public double fjord;
        /** Share of a frostfire basin here, 0 to 1, and which basin. */
        public double basin;
        public Basin basinSite;
    }

    /** A frostfire basin: its middle, radius and the seed its pools are laid out from. */
    public record Basin(int x, int z, double radius, long seed) {}

    private static final ThreadLocal<Sample> SCRATCH = ThreadLocal.withInitial(Sample::new);

    // ================================================================ loading

    /** Rebuilds the fields from the maps. Call after the landmask and region map (re)load. */
    public static void rebuild() {
        long start = System.nanoTime();
        Fields built = RegionMapLoader.isLoaded() ? Fields.build() : null;
        fields = built;
        ForodwaithFjords.rebuild();
        // Laid out from the finished tree, fjords and basins included
        ForodwaithPatches.rebuild();
        ForodwaithAnchors.invalidate();
        if (built != null) {
            LOTRMod.LOGGER.info("Forodwaith geography built in {} ms: {} frostfire basins, {} fjords",
                    (System.nanoTime() - start) / 1_000_000, built.basins.size(), ForodwaithFjords.count());
        } else {
            LOTRMod.LOGGER.warn("Forodwaith geography not built: no region map, or no Forodwaith on it");
        }
        // The report's "after" here uses the biome source's land test and this geography, not the biome holders
        if (built != null && Boolean.getBoolean("lotrmod.forodwaithPatchReport")) {
            for (String line : ForodwaithPatchReport.report(ForodwaithPatchReport::before, ForodwaithPatchReport::after)) {
                LOTRMod.LOGGER.info(line);
            }
        }
    }

    /** Whether the fields are built (the maps are loaded and have a Forodwaith). */
    public static boolean isReady() {
        return fields != null;
    }

    /** Forodwaith's extent on the region map in blocks, {min x, min z, max x, max z}, or null. */
    public static int[] extent() {
        Fields f = fields;
        return f == null ? null : new int[] {f.minX, f.minZ, f.maxX, f.maxZ};
    }

    /** Every frostfire basin, in a fixed order. Empty until the maps load. */
    public static List<Basin> basins() {
        Fields f = fields;
        return f == null ? List.of() : f.basins;
    }

    // ================================================================ lookups

    /**
     * The landscape at a spot, assuming it is in Forodwaith: the decision
     * tree's, with patches smaller than their landscape's minimum size merged
     * into a neighbour ({@link ForodwaithPatches}).
     */
    public static ForodwaithBiome biome(int x, int z) {
        Sample p = sample(x, z, SCRATCH.get());
        return ForodwaithPatches.resolve(x, z, p, classify(p, null));
    }

    /** The decision tree's landscape at a spot, before minimum sizes are enforced; for reports. */
    public static ForodwaithBiome rawBiome(int x, int z) {
        return classify(sample(x, z, SCRATCH.get()), null);
    }

    static ForodwaithBiome rawBiome(int x, int z, Sample scratch) {
        return classify(sample(x, z, scratch), null);
    }

    /** Fills {@code out} with everything known about a spot. */
    public static Sample sample(int x, int z, Sample out) {
        sampleClimate(fields, x, z, out);
        out.fjord = ForodwaithFjords.zone(x, z);
        Basin basin = basinNear(x, z);
        out.basinSite = basin;
        out.basin = basin != null ? basinShare(basin, x, z) : 0.0;
        return out;
    }

    /** Everything but the fjords and basins, which are laid out from this. */
    private static Sample sampleClimate(Fields f, int x, int z, Sample out) {
        out.x = x;
        out.z = z;
        double wx = x + WARP_X.getValue(x * WARP_SCALE, z * WARP_SCALE, false) * WARP_BLOCKS;
        double wz = z + WARP_Z.getValue(x * WARP_SCALE, z * WARP_SCALE, false) * WARP_BLOCKS;
        if (f != null) {
            out.border = f.sample(f.border, wx, wz);
            out.coast = f.sample(f.coast, wx, wz);
            out.mountain = f.sample(f.mountain, wx, wz);
        } else {
            out.border = UNLOADED_DISTANCE;
            out.coast = UNLOADED_DISTANCE;
            out.mountain = FAR;
        }
        double s = Math.max(out.border, 0.0);
        double c = Math.max(out.coast, 0.0);
        out.lat = s / (s + c + 1.0);
        out.cold = out.lat + COLD_WOBBLE * COLD.getValue(wx / 900.0, wz / 900.0, false);
        out.relief = RELIEF.getValue(wx / 1100.0, wz / 1100.0, false);
        out.wood = WOOD.getValue(wx / 800.0, wz / 800.0, false);
        out.haunt = HAUNT.getValue(wx / 1000.0, wz / 1000.0, false);
        out.dry = DRY.getValue(wx / 1100.0, wz / 1100.0, false);
        out.ruin = RUIN.getValue(wx / 1400.0, wz / 1400.0, false);
        out.crystal = CRYSTAL.getValue(wx / 650.0, wz / 650.0, false);
        out.peaks = PEAKS.getValue(wx / 1300.0, wz / 1300.0, false);
        out.fjord = 0.0;
        out.basin = 0.0;
        out.basinSite = null;
        return out;
    }

    // ================================================================ the decision tree

    /**
     * The landscape at a sampled spot, and if {@code weights} is given (one
     * slot per {@link ForodwaithBiome}), every landscape's share of the
     * ground there. The shares leave out the frostfire basin, which
     * {@link ForodwaithTerrain} sinks into whatever ground surrounds it; they
     * otherwise sum to 1.
     */
    public static ForodwaithBiome classify(Sample p, double[] weights) {
        return classify(p, weights, false);
    }

    // Use wider slopes for height synthesis without moving the discrete biome decisions.
    // Patches merged away for being too small hand their ground to what they became.
    static void terrainWeights(Sample p, double[] weights) {
        classify(p, weights, true);
        ForodwaithPatches.adjustWeights(p.x, p.z, weights);
    }

    private static ForodwaithBiome classify(Sample p, double[] weights, boolean terrain) {
        double fjord = p.fjord;
        double ice = iceShare(p);
        double peaks = icefangShare(p, terrain ? 0.18 : ICEFANG_FADE);
        double margin = marginShare(p);
        double crystal = step(p.crystal, CRYSTAL_EDGE, terrain ? 0.13 : CRYSTAL_FADE);
        double highland = highlandShare(p, terrain ? 0.12 : RELIEF_FADE);
        double south = 1.0 - step(p.cold, SOUTH_EDGE, BAND_FADE);
        double woodScore = woodScore(p);
        double wood = step(woodScore, WOOD_EDGE, WOOD_FADE);
        double deep = step(woodScore, DEEP_WOOD_EDGE, WOOD_FADE);
        double withered = deep * step(-p.haunt, HAUNT_EDGE, HAUNT_FADE);
        double sparse = step(woodScore, SPARSE_EDGE, WOOD_FADE);
        double ruin = step(p.ruin, RUIN_EDGE, RUIN_FADE);
        double nearIce = step(p.cold, FORGOTTEN_EDGE, BAND_FADE);
        double periglacial = step(p.cold, PERIGLACIAL_EDGE, BAND_FADE);
        double dry = step(p.dry, DRY_EDGE, DRY_FADE);

        if (weights != null) {
            Arrays.fill(weights, 0.0);
            weights[FROZEN_FJORDS.ordinal()] = fjord;
            double rest = 1.0 - fjord;
            double iceW = rest * ice;
            double landW = rest * (1.0 - ice);

            weights[ICEFANG_MOUNTAINS.ordinal()] = iceW * peaks;
            double i2 = iceW * (1.0 - peaks);
            weights[SHATTERED_GLACIER.ordinal()] = i2 * margin;
            double i3 = i2 * (1.0 - margin);
            weights[CRYSTAL_ICE_FIELDS.ordinal()] = i3 * crystal;
            weights[GLACIAL_EXPANSE.ordinal()] = i3 * (1.0 - crystal);

            weights[FROSTBITTEN_HIGHLANDS.ordinal()] = landW * highland;
            double l2 = landW * (1.0 - highland);
            double southW = l2 * south;
            double middleW = l2 * (1.0 - south);

            double forest = southW * wood;
            double open = southW * (1.0 - wood);
            weights[WITHERED_NORTH.ordinal()] = forest * withered;
            weights[NORTHERN_TAIGA.ordinal()] = forest * (1.0 - withered);
            weights[AURORA_FIELDS.ordinal()] = open * sparse;
            weights[FROZEN_TUNDRA.ordinal()] = open * (1.0 - sparse);

            double ruinW = middleW * ruin;
            double plainW = middleW * (1.0 - ruin);
            weights[FORGOTTEN_ICEFIELDS.ordinal()] = ruinW * nearIce;
            weights[PALE_WASTES.ordinal()] = ruinW * (1.0 - nearIce);
            weights[PERMAFROST_BARRENS.ordinal()] = plainW * periglacial;
            double p2 = plainW * (1.0 - periglacial);
            weights[WHITEOUT_PLAINS.ordinal()] = p2 * dry;
            weights[FROZEN_TUNDRA.ordinal()] += p2 * (1.0 - dry);
        }

        if (p.basin > 0.5) return FROSTFIRE_BASIN;
        if (fjord > 0.5) return FROZEN_FJORDS;
        if (ice > 0.5) {
            if (peaks > 0.5) return ICEFANG_MOUNTAINS;
            if (margin > 0.5) return SHATTERED_GLACIER;
            return crystal > 0.5 ? CRYSTAL_ICE_FIELDS : GLACIAL_EXPANSE;
        }
        if (highland > 0.5) return FROSTBITTEN_HIGHLANDS;
        if (south > 0.5) {
            if (wood > 0.5) {
                if (withered > 0.5) return WITHERED_NORTH;
                return NORTHERN_TAIGA;
            }
            return sparse > 0.5 ? AURORA_FIELDS : FROZEN_TUNDRA;
        }
        if (ruin > 0.5) return nearIce > 0.5 ? FORGOTTEN_ICEFIELDS : PALE_WASTES;
        if (periglacial > 0.5) return PERMAFROST_BARRENS;
        return dry > 0.5 ? WHITEOUT_PLAINS : FROZEN_TUNDRA;
    }

    /** Share of the ice belt: cold enough, and far enough from the southern border. */
    static double iceShare(Sample p) {
        return step(p.cold, ICE_EDGE, ICE_FADE) * step(p.border, ICE_MIN_BORDER, ICE_BORDER_FADE);
    }

    /** Share of the Icefang spine, within the ice. */
    static double icefangShare(Sample p, double fade) {
        double spine = 1.0 - Math.abs(p.cold - SPINE_COLD) / SPINE_HALF_WIDTH;
        return step(spine + PEAK_NOISE * p.peaks, ICEFANG_EDGE, fade);
    }

    /** Share of the ice's broken margin: along its landward edge and its sea front. */
    static double marginShare(Sample p) {
        double edge = 1.0 - step(p.cold, ICE_EDGE + ICE_MARGIN, BAND_FADE);
        double front = 1.0 - step(p.coast, ICE_FRONT, ICE_FRONT_FADE);
        return Math.max(edge, front);
    }

    /** Share of highland: the foothills under the mountains, or uplands where the relief noise rises. */
    static double highlandShare(Sample p, double fade) {
        double foothills = 1.0 - step(p.mountain, FOOTHILL_DISTANCE + FOOTHILL_VARIATION * p.relief, FOOTHILL_FADE);
        double uplands = step(p.relief, RELIEF_EDGE, fade);
        return Math.max(foothills, uplands);
    }

    /** How wooded the southern belt is here: the woodland noise, leaning south. */
    static double woodScore(Sample p) {
        return p.wood + WOOD_SOUTH_BIAS * (1.0 - Mth.clamp(p.cold / SOUTH_EDGE, 0.0, 1.0));
    }

    /** Smoothstep from 0 at {@code edge - fade} to 1 at {@code edge + fade}. */
    static double step(double v, double edge, double fade) {
        double t = Mth.clamp((v - edge) / (2.0 * fade) + 0.5, 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }

    // ================================================================ frostfire basins

    /** The basin whose square this is in, if it has one, else null. */
    static Basin basinNear(int x, int z) {
        Fields f = fields;
        if (f == null || f.basinGrid == null) return null;
        int cx = Math.floorDiv(x, BASIN_CELL) - f.basinCellX;
        int cz = Math.floorDiv(z, BASIN_CELL) - f.basinCellZ;
        if (cx < 0 || cz < 0 || cx >= f.basinCellsX || cz >= f.basinCellsZ) return null;
        return f.basinGrid[cz * f.basinCellsX + cx];
    }

    /** How far from its middle a basin's share can be above zero; beyond this {@link #basinShare} is 0. */
    static double basinReach(Basin basin) {
        return basin.radius() + BASIN_EDGE_WOBBLE + BASIN_EDGE_FADE;
    }

    /** Share of a basin at a spot: 1 inside its wandering rim, 0 outside. */
    public static double basinShare(Basin basin, int x, int z) {
        double dx = x - basin.x();
        double dz = z - basin.z();
        double reach = basinReach(basin);
        if (Math.abs(dx) > reach || Math.abs(dz) > reach) return 0.0;
        double edge = basin.radius() + BASIN_EDGE_WOBBLE * BASIN_EDGE.getValue(x / 45.0, z / 45.0, false);
        return 1.0 - step(Math.sqrt(dx * dx + dz * dz), edge, BASIN_EDGE_FADE);
    }

    /**
     * Whether a basin may sit here: in the open middle country, clear of the
     * ice, the woods, the coast and the southern border, and wholly inside
     * Forodwaith. Decided once, at its middle, so a basin is never cut short.
     */
    private static boolean basinFits(Fields f, int x, int z, double radius) {
        Sample p = sampleClimate(f, x, z, new Sample());
        if (p.cold < SOUTH_EDGE + 0.02 || p.cold > PERIGLACIAL_EDGE + 0.04) return false;
        if (iceShare(p) > 0.02) return false;
        if (p.cold < SOUTH_EDGE + 0.06 && woodScore(p) > SPARSE_EDGE - 0.04) return false;
        if (p.border < radius + 220.0 || p.coast < radius + 240.0) return false;
        for (int i = 0; i < 12; i++) {
            double a = i * Math.PI / 6.0;
            int px = x + (int) Math.round(Math.cos(a) * (radius + 48.0));
            int pz = z + (int) Math.round(Math.sin(a) * (radius + 48.0));
            if (RegionMapLoader.getRegion(px, pz) != Region.FORODWAITH) return false;
            if (LandmaskLoader.isLoaded() && LandmaskLoader.getShoreDistance(px, pz) < 64.0) return false;
        }
        return RegionMapLoader.getRegion(x, z) == Region.FORODWAITH;
    }

    // ================================================================ debugging

    /** One line about a spot, for the debug screen. */
    public static String describe(int x, int z) {
        Sample p = sample(x, z, new Sample());
        ForodwaithBiome raw = classify(p, null);
        ForodwaithBiome resolved = ForodwaithPatches.resolve(x, z, p, raw);
        return String.format("%s%s; lat %.2f cold %.2f, %.0f from border, %.0f from coast, %.0f from mountains%s%s",
                resolved.displayName(), resolved != raw ? " (merged from " + raw.displayName() + ")" : "",
                p.lat, p.cold, p.border, p.coast, p.mountain,
                p.fjord > 0.0 ? String.format(", fjord %.0f%%", p.fjord * 100.0) : "",
                p.basin > 0.0 ? String.format(", basin %.0f%%", p.basin * 100.0) : "");
    }

    // ================================================================ fields

    private static PerlinSimplexNoise noise(long seed, Integer... octaves) {
        return new PerlinSimplexNoise(RandomSource.create(seed), List.of(octaves));
    }

    /** SplitMix64: a well-mixed hash of a long. */
    static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /** A hash of a grid cell and a seed, the same every run. */
    static long cellHash(int cx, int cz, long seed) {
        return mix(seed ^ mix(((long) cx << 32) ^ (cz & 0xFFFFFFFFL)));
    }

    /** A double in [0, 1) from 24 bits of {@code hash} starting at {@code shift}. */
    static double unit(long hash, int shift) {
        return ((hash >>> shift) & 0xFFFFFF) / (double) 0x1000000;
    }

    /**
     * The distance fields over Forodwaith and a margin round it, on cells of
     * {@link #PIXELS_PER_CELL} map pixels, sampled with a cubic B-spline so
     * they have no creases for the terrain to pick up; and the basins.
     */
    private static final class Fields {
        final int minPx, minPz, width, height;
        final double halfImageWidth, halfImageHeight;
        final float[] border, coast, mountain;
        final int minX, minZ, maxX, maxZ;
        List<Basin> basins = List.of();
        Basin[] basinGrid;
        int basinCellX, basinCellZ, basinCellsX, basinCellsZ;

        private Fields(int minPx, int minPz, int width, int height, int imageWidth, int imageHeight,
                       float[] border, float[] coast, float[] mountain, int minX, int minZ, int maxX, int maxZ) {
            this.minPx = minPx;
            this.minPz = minPz;
            this.width = width;
            this.height = height;
            this.halfImageWidth = imageWidth / 2.0;
            this.halfImageHeight = imageHeight / 2.0;
            this.border = border;
            this.coast = coast;
            this.mountain = mountain;
            this.minX = minX;
            this.minZ = minZ;
            this.maxX = maxX;
            this.maxZ = maxZ;
        }

        static Fields build() {
            int iw = RegionMapLoader.getImageWidth();
            int ih = RegionMapLoader.getImageHeight();
            int fMinPx = Integer.MAX_VALUE, fMinPz = Integer.MAX_VALUE, fMaxPx = -1, fMaxPz = -1;
            for (int pz = 0; pz < ih; pz++) {
                for (int px = 0; px < iw; px++) {
                    if (RegionMapLoader.getRegionAtPixel(px, pz) != Region.FORODWAITH) continue;
                    fMinPx = Math.min(fMinPx, px);
                    fMinPz = Math.min(fMinPz, pz);
                    fMaxPx = Math.max(fMaxPx, px);
                    fMaxPz = Math.max(fMaxPz, pz);
                }
            }
            if (fMaxPx < 0) return null;

            int x0 = Math.max(0, fMinPx - MARGIN_PIXELS);
            int z0 = Math.max(0, fMinPz - MARGIN_PIXELS);
            int x1 = Math.min(iw - 1, fMaxPx + MARGIN_PIXELS);
            int z1 = Math.min(ih - 1, fMaxPz + MARGIN_PIXELS);
            int w = Mth.positiveCeilDiv(x1 - x0 + 1, PIXELS_PER_CELL);
            int h = Mth.positiveCeilDiv(z1 - z0 + 1, PIXELS_PER_CELL);

            boolean[] otherLand = new boolean[w * h];
            boolean[] mountains = new boolean[w * h];
            for (int pz = z0; pz <= z1; pz++) {
                for (int px = x0; px <= x1; px++) {
                    Region region = RegionMapLoader.getRegionAtPixel(px, pz);
                    int cell = ((pz - z0) / PIXELS_PER_CELL) * w + (px - x0) / PIXELS_PER_CELL;
                    if (region != Region.OCEAN && region != Region.FORODWAITH) otherLand[cell] = true;
                    if (region.isMountain()) mountains[cell] = true;
                }
            }
            float[] border = DistanceTransform.distance(otherLand, w, h, CELL, FAR);
            float[] mountain = DistanceTransform.distance(mountains, w, h, CELL, FAR);

            float[] coast = new float[w * h];
            for (int cz = 0; cz < h; cz++) {
                for (int cx = 0; cx < w; cx++) {
                    int bx = (int) Math.round((x0 + cx * PIXELS_PER_CELL + 0.5 - iw / 2.0) * PIXEL);
                    int bz = (int) Math.round((z0 + cz * PIXELS_PER_CELL + 0.5 - ih / 2.0) * PIXEL);
                    double shore = LandmaskLoader.isLoaded() ? LandmaskLoader.getShoreDistance(bx, bz) : UNLOADED_DISTANCE;
                    coast[cz * w + cx] = (float) Mth.clamp(shore, -FAR, FAR);
                }
            }

            int minX = (int) Math.floor((fMinPx - 0.5 - iw / 2.0) * PIXEL);
            int minZ = (int) Math.floor((fMinPz - 0.5 - ih / 2.0) * PIXEL);
            int maxX = (int) Math.ceil((fMaxPx + 0.5 - iw / 2.0) * PIXEL);
            int maxZ = (int) Math.ceil((fMaxPz + 0.5 - ih / 2.0) * PIXEL);
            Fields f = new Fields(x0, z0, w, h, iw, ih, border, coast, mountain, minX, minZ, maxX, maxZ);
            f.layOutBasins();
            return f;
        }

        /** One chance per {@link #BASIN_CELL} square over Forodwaith, kept where {@link #basinFits}. */
        private void layOutBasins() {
            basinCellX = Math.floorDiv(minX, BASIN_CELL);
            basinCellZ = Math.floorDiv(minZ, BASIN_CELL);
            basinCellsX = Math.floorDiv(maxX, BASIN_CELL) - basinCellX + 1;
            basinCellsZ = Math.floorDiv(maxZ, BASIN_CELL) - basinCellZ + 1;
            basinGrid = new Basin[basinCellsX * basinCellsZ];
            List<Basin> found = new ArrayList<>();
            int span = BASIN_CELL - 2 * BASIN_INSET;
            for (int cz = 0; cz < basinCellsZ; cz++) {
                for (int cx = 0; cx < basinCellsX; cx++) {
                    int gx = basinCellX + cx;
                    int gz = basinCellZ + cz;
                    long hash = cellHash(gx, gz, BASIN_SEED);
                    if (unit(hash, 0) >= BASIN_CHANCE) continue;
                    int x = gx * BASIN_CELL + BASIN_INSET + (int) (unit(hash, 24) * span);
                    int z = gz * BASIN_CELL + BASIN_INSET + (int) (unit(mix(hash), 0) * span);
                    double radius = BASIN_MIN_RADIUS + unit(mix(hash), 24) * BASIN_RADIUS_SPREAD;
                    if (!basinFits(this, x, z, radius)) continue;
                    Basin basin = new Basin(x, z, radius, mix(hash ^ 0x5DEECE66DL));
                    basinGrid[cz * basinCellsX + cx] = basin;
                    found.add(basin);
                }
            }
            basins = Collections.unmodifiableList(found);
        }

        double sample(float[] field, double x, double z) {
            double cellX = ((x / PIXEL + halfImageWidth) - minPx - 0.5) / PIXELS_PER_CELL;
            double cellZ = ((z / PIXEL + halfImageHeight) - minPz - 0.5) / PIXELS_PER_CELL;
            int i = Mth.floor(cellX);
            int j = Mth.floor(cellZ);
            double tx = cellX - i;
            double tz = cellZ - j;
            double sum = 0.0;
            for (int b = 0; b < 4; b++) {
                int row = Mth.clamp(j - 1 + b, 0, height - 1) * width;
                double rowSum = 0.0;
                for (int a = 0; a < 4; a++) {
                    rowSum += bSpline(a, tx) * field[row + Mth.clamp(i - 1 + a, 0, width - 1)];
                }
                sum += bSpline(b, tz) * rowSum;
            }
            return sum;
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
}
