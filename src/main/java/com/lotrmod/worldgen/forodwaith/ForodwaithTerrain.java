package com.lotrmod.worldgen.forodwaith;

import com.lotrmod.worldgen.LandmaskLoader;
import com.lotrmod.worldgen.Region;
import com.lotrmod.worldgen.RegionMapLoader;

import static com.lotrmod.worldgen.forodwaith.ForodwaithBiome.*;

public final class ForodwaithTerrain {
    private static final double SEA = 63.0;
    private static final double BLOCKS_PER_DENSITY = 12.0;

    private static final Noise SWELL = new Noise(0x61DBF832A754C901L);
    private static final Noise DRIFT = new Noise(0xA31945CF6278BDE1L);
    private static final Noise ROLL = new Noise(0x37F61AC892E54D03L);
    private static final Noise FOLD = new Noise(0xD5AC390E71426B8FL);
    private static final Noise CREST = new Noise(0x82E74BC619AD5037L);
    private static final Noise DETAIL = new Noise(0x49C732BD85F061A3L);
    private static final Noise GRAIN = new Noise(0xB76319E42DA580CFL);
    private static final Noise BAND = new Noise(0x259AD7C1836E4BF1L);
    // Glacial Expanse ice massifs: where they stand, their aretes and their teeth
    private static final Noise MASSIF = new Noise(0x7C15E0A93B4D28F1L);
    private static final Noise ARETE = new Noise(0x1B9E4D7A06C3F852L);
    private static final Noise FANG = new Noise(0xE8320F5BA14C97D6L);

    /** Massifs stand where the slow field is above the first, at full height above the second. */
    private static final double MASSIF_FOOT = 0.30, MASSIF_SHOULDER = 0.56;
    private static final double MASSIF_SCALE = 880.0;

    // Permafrost Barrens landforms: one chance per cell at a pingo or a thaw pond
    private static final int PERMAFROST_CELL = 128;
    private static final long PERMAFROST_SEED = 0x3D8A61F7C2B05E49L;
    private static final double PINGO_CHANCE = 0.42, POND_CHANCE = 0.26;
    /** Ice-wedge polygons, about this many blocks across. */
    private static final double POLYGON = 13.0;
    private static final long POLYGON_SEED = 0x92E7C40B5F1A6D83L;

    private ForodwaithTerrain() {}

    public static final class Column {
        public double weight, height = SEA, fjordCut, fjordBed = SEA;
        /**
         * How far the Glacial Expanse's ice massifs raise the ground here, in
         * blocks, already scaled by every fade the height is: everything from
         * {@code height - iceRise} up is a massif, and is built of ice.
         */
        public double iceRise;

        public double density(int y) {
            return (height - y) / BLOCKS_PER_DENSITY;
        }

        public double fjordDensity(int y) {
            return (fjordBed - y) / BLOCKS_PER_DENSITY;
        }
    }

    private static final class Scratch {
        final ForodwaithGeography.Sample geography = new ForodwaithGeography.Sample();
        final ForodwaithFjords.Valley valley = new ForodwaithFjords.Valley();
        final double[] weights = new double[ForodwaithBiome.COUNT];
    }

    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    public static Column sample(int x, int z, Column out) {
        out.weight = out.fjordCut = out.iceRise = 0.0;
        out.height = out.fjordBed = SEA;
        if (!ForodwaithGeography.isReady() || !RegionMapLoader.isLoaded() || !LandmaskLoader.isLoaded())
            return out;

        double shore = LandmaskLoader.getShoreDistance(x, z);
        if (!Double.isFinite(shore)) return out;
        if (shore > 0.0 && RegionMapLoader.getRegion(x, z) != Region.FORODWAITH) return out;

        Scratch scratch = SCRATCH.get();
        ForodwaithGeography.Sample p = scratch.geography;
        if (shore > 0.0) ForodwaithGeography.sample(x, z, p);

        // The valley already includes the sea entrance fade. Never attenuate its cut twice.
        double wall = 0.0;
        if (shore <= 0.0 || p.fjord > 0.0) {
            ForodwaithFjords.Valley v = ForodwaithFjords.sample(x, z, scratch.valley);
            if (Double.isFinite(v.cut) && Double.isFinite(v.depth)) {
                out.fjordCut = Math.clamp(v.cut, 0.0, 1.0);
                out.fjordBed = Math.clamp(SEA - v.depth, 10.0, SEA);
            }
            if (Double.isFinite(v.wall)) wall = Math.clamp(v.wall, 0.0, 1.0);
        }
        if (shore <= 0.0) return out;

        double weight = smooth(24.0, 384.0, p.border) * smooth(0.0, 96.0, shore);
        if (!(weight > 0.0) || !Double.isFinite(weight)) return out;

        double[] w = scratch.weights;
        ForodwaithGeography.terrainWeights(p, w);
        double slow = SWELL.at(x, z, 620.0);
        double drift = DRIFT.at(x, z, 410.0);
        double u = x + 58.0 * drift;
        double v = z + 49.0 * slow;
        double mid = ROLL.at(u, v, 162.0);
        double detail = DETAIL.at(u, v, 64.0);
        double grain = GRAIN.at(x, z, 24.0);
        double fold = FOLD.at(u + 8.0 * detail, v + 13.0 * mid, 315.0);
        double crest = CREST.at(u, v, 108.0);
        double ridge = Math.max(0.0, 1.0 - Math.abs(fold));
        double tooth = Math.max(0.0, 1.0 - Math.abs(crest));
        double crack = 1.0 - smooth(0.02, 0.27, Math.abs(detail + 0.15 * grain));

        // A steep windward scarp and a much longer, descending backslope.
        double scarp = smooth(-0.34, 0.17, fold) * (1.0 - 0.76 * smooth(0.17, 0.95, fold));
        double h = w[FROZEN_TUNDRA.ordinal()] * (79 + 9 * slow + 5 * mid + 1.3 * detail);
        h += w[NORTHERN_TAIGA.ordinal()] * (88 + 13 * slow + 8 * mid + 2 * detail
                + 13 * smooth(-0.35, 0.65, drift + 0.3 * mid));
        h += w[FROSTBITTEN_HIGHLANDS.ordinal()] * (104 + 17 * slow + 12 * mid
                + 49 * scarp + 7 * crest + 4 * detail + 1.5 * grain);
        h += w[WHITEOUT_PLAINS.ordinal()] * (69 + 2.8 * slow + 1.4 * mid + 0.45 * detail);
        if (w[PERMAFROST_BARRENS.ordinal()] > 0.0) {
            // The same ground as before, with pingos, frozen thaw ponds and ice-wedge troughs on it
            double base = 76 + 4 * slow + terrace(5 * mid + 2.6 * detail, 3.2) - 3.6 * crack + 0.6 * grain;
            h += w[PERMAFROST_BARRENS.ordinal()] * (base + permafrostLandforms(x, z, base, detail));
        }

        double iceRise = 0.0;
        if (w[GLACIAL_EXPANSE.ordinal()] > 0.0) {
            double seam = BAND.at(u + 28 * mid, v + 17 * crest, 740.0) + 0.14 * mid;
            double band = 1.0 - smooth(0.025, 0.17, Math.abs(seam));
            double spires = band * smooth(0.18, 0.72, crest + 0.32 * detail)
                    * (32 + 15 * tooth + 8 * detail);
            double sheet = 119 + terrace(22 * slow + 11 * drift + 7 * mid, 10)
                    + 2.2 * detail + 0.7 * grain + spires;
            double massif = iceMassif(x, z, u, v, slow, drift, detail, grain);
            // Summits ease off above y 205, so they stay clear of the top slide at y 240
            double top = sheet + massif;
            if (massif > 0.0 && top > 205.0) massif = 205.0 + (top - 205.0) * 0.45 - sheet;
            massif = Math.max(0.0, massif);
            iceRise = w[GLACIAL_EXPANSE.ordinal()] * massif;
            h += w[GLACIAL_EXPANSE.ordinal()] * (sheet + massif);
        }
        h += w[ICEFANG_MOUNTAINS.ordinal()] * (137 + 22 * slow + 12 * mid
                + (77 + 14 * drift) * ridge * ridge + 24 * tooth * tooth * tooth
                + 5 * detail + 2 * grain);
        h += w[SHATTERED_GLACIER.ordinal()] * (94 + 11 * slow
                + terrace(15 * mid + 10 * crest + 3 * detail, 7.5) - 5 * crack + 0.9 * grain);
        h += w[FROZEN_FJORDS.ordinal()] * (77 + 8 * slow + 5 * mid + 2 * detail);
        h += w[CRYSTAL_ICE_FIELDS.ordinal()] * (91 + 18 * smooth(80, 1000, p.coast)
                + 7 * slow + 3.5 * mid + 1.2 * detail);
        h += w[WITHERED_NORTH.ordinal()] * (75 + 5 * slow + 2.8 * mid + 0.9 * detail);
        h += w[FORGOTTEN_ICEFIELDS.ordinal()] * (80 + 5.5 * slow + 3 * mid + 0.8 * detail);
        h += w[PALE_WASTES.ordinal()] * (72 + 2.4 * drift + 1.1 * mid + 0.35 * grain);
        h += w[AURORA_FIELDS.ordinal()] * (82 + 8 * drift + 6 * mid + 2.5 * crest + 1.2 * detail);

        // Basin floors stay broad and locally level; the benches return to the host relief.
        ForodwaithGeography.Basin site = p.basinSite;
        if (site != null && p.basin > 0.0 && site.radius() > 0.0) {
            double dx = (double) x - site.x(), dz = (double) z - site.z();
            double r = Math.sqrt(dx * dx + dz * dz) / site.radius();
            r *= 1.0 + 0.075 * mid + 0.035 * detail;
            double floor = 68.5 + 1.5 * SWELL.at(site.x(), site.z(), 620.0);
            double bowl = floor + 2.8 * smooth(0.20, 0.32, r) + 3.7 * smooth(0.47, 0.60, r)
                    + 5.2 * smooth(0.72, 0.89, r) + 0.55 * detail + 0.18 * grain;
            bowl += Math.max(0.0, h - bowl) * smooth(0.64, 1.10, r);
            h += p.basin * (bowl - h);
        }

        // Ordinary relief settles toward the strand; the valley supplies its own wall envelope.
        double strand = SEA + 2.5 + 1.6 * slow + 0.7 * detail;
        double inland = smooth(0.0, 220.0, shore);
        h = strand + inland * (h - strand);
        h += w[FROZEN_FJORDS.ordinal()] * wall * (56 + 19 * mid + 15 * ridge + 6 * detail + 2 * grain);
        if (Double.isFinite(h)) {
            out.height = Math.clamp(h, -8.0, 276.0);
            out.weight = Math.clamp(weight, 0.0, 1.0);
            // The massif's share of the finished height, as the density blend will build it
            double rise = iceRise * inland * out.weight;
            out.iceRise = Double.isFinite(rise) ? Math.clamp(rise, 0.0, Math.max(0.0, out.height - SEA)) : 0.0;
        }
        return out;
    }

    /**
     * The Glacial Expanse's ice massifs, in blocks above the ice sheet: here and
     * there, where a slow field rises, a mountain of solid ice some 300 to 500
     * blocks across, its flanks rising steeply off the sheet to jagged aretes
     * (a ridged noise) broken into fangs (a finer one), up to about 75 blocks
     * above the sheet. Zero elsewhere, and rising from zero smoothly, so a massif
     * grows out of the sheet with no step; the caller fades it out with the
     * Glacial Expanse's own share of the ground, so it never runs into a
     * neighbour. {@code MiddleEarthChunkGenerator} builds all of it of ice.
     */
    private static double iceMassif(int x, int z, double u, double v, double slow, double drift,
                                    double detail, double grain) {
        double field = MASSIF.at(x + 70.0 * drift, z - 70.0 * slow, MASSIF_SCALE);
        double core = smooth(MASSIF_FOOT, MASSIF_SHOULDER, field);
        if (core <= 0.0) return 0.0;
        // Aretes: sharp crests where the ridged noise peaks, wandering with the warp
        double arete = 1.0 - Math.abs(ARETE.at(u + 21.0 * detail, v - 17.0 * detail, 150.0));
        arete = Math.max(0.0, arete);
        double fang = Math.max(0.0, 1.0 - Math.abs(FANG.at(u, v, 46.0)));
        double body = core * core * (3.0 - 2.0 * core);
        return body * (24.0 + 20.0 * core)
                + body * core * (20.0 * arete * arete + 9.0 * fang * fang * fang)
                + core * (1.6 * detail + 0.6 * grain);
    }

    /**
     * Pingos and thaw ponds on the Permafrost Barrens, in blocks against the
     * ordinary ground {@code base}, plus the troughs of the ice-wedge polygons.
     * One chance per {@link #PERMAFROST_CELL} square at either: a pingo, a round
     * ice-cored hill 6 to 14 high and 24 to 52 across, a third of them burst open
     * into a crater at the top; or a pond, a flat frozen floor 28 to 60 across
     * sunk into the ground. Each stays well inside its square, so nothing is cut
     * at a square's edge.
     */
    private static double permafrostLandforms(int x, int z, double base, double detail) {
        double delta = 0.0;
        double pond = 0.0;
        int ci = Math.floorDiv(x, PERMAFROST_CELL), cj = Math.floorDiv(z, PERMAFROST_CELL);
        long h = hash(ci, cj, PERMAFROST_SEED);
        double roll = unit(h, 0);
        if (roll < PINGO_CHANCE + POND_CHANCE) {
            boolean pingo = roll < PINGO_CHANCE;
            long h2 = mix(h);
            double radius = pingo ? 12.0 + 14.0 * unit(h, 24) : 14.0 + 16.0 * unit(h, 24);
            double span = PERMAFROST_CELL - 2.0 * radius - 12.0;
            double cx = ci * PERMAFROST_CELL + radius + 6.0 + unit(h2, 0) * span;
            double cz = cj * PERMAFROST_CELL + radius + 6.0 + unit(h2, 24) * span;
            double dx = x - cx, dz = z - cz;
            double d = Math.sqrt(dx * dx + dz * dz) / radius * (1.0 + 0.07 * detail);
            if (pingo && d < 1.0) {
                double height = 6.0 + 8.0 * unit(mix(h2), 0);
                double t = 1.0 - d * d;
                delta += height * t * Math.sqrt(t);
                if (unit(mix(h2), 24) < 0.34 && d < 0.38) {
                    double c = d / 0.38;
                    delta -= 0.55 * height * (1.0 - c * c);
                }
            } else if (!pingo && d < 1.0) {
                pond = 1.0 - smooth(0.62, 1.0, d);
                delta += pond * (pondFloor(cx, cz) - base);
            }
        }
        // Ice-wedge troughs, a block deep, everywhere but on a pond's frozen floor
        double edge = polygonEdge(x, z);
        delta -= (1.0 - pond) * 1.15 * (1.0 - smooth(0.35, 1.35, edge));
        return delta;
    }

    /** A pond's frozen floor: two blocks under the ordinary ground at its middle, flat across. */
    private static double pondFloor(double cx, double cz) {
        double slow = SWELL.at(cx, cz, 620.0);
        double drift = DRIFT.at(cx, cz, 410.0);
        double u = cx + 58.0 * drift, v = cz + 49.0 * slow;
        double mid = ROLL.at(u, v, 162.0);
        double detail = DETAIL.at(u, v, 64.0);
        return Math.floor(76 + 4 * slow + terrace(5 * mid + 2.6 * detail, 3.2)) - 2.0;
    }

    /**
     * Where a Permafrost Barrens thaw pond's floor lies at a column, if the
     * column is well inside one: the y of the floor's top block. Otherwise
     * {@link Integer#MIN_VALUE}. For the feature that freezes the pond over.
     */
    public static int permafrostPondFloor(int x, int z) {
        int ci = Math.floorDiv(x, PERMAFROST_CELL), cj = Math.floorDiv(z, PERMAFROST_CELL);
        long h = hash(ci, cj, PERMAFROST_SEED);
        double roll = unit(h, 0);
        if (roll < PINGO_CHANCE || roll >= PINGO_CHANCE + POND_CHANCE) return Integer.MIN_VALUE;
        long h2 = mix(h);
        double radius = 14.0 + 16.0 * unit(h, 24);
        double span = PERMAFROST_CELL - 2.0 * radius - 12.0;
        double cx = ci * PERMAFROST_CELL + radius + 6.0 + unit(h2, 0) * span;
        double cz = cj * PERMAFROST_CELL + radius + 6.0 + unit(h2, 24) * span;
        double dx = x - cx, dz = z - cz;
        if (dx * dx + dz * dz > 0.58 * 0.58 * radius * radius) return Integer.MIN_VALUE;
        // The terrain's height is the floor exactly, so its top block is the one just under it
        return (int) Math.ceil(pondFloor(cx, cz)) - 1;
    }

    /**
     * Roughly how far, in blocks, a column is from the nearest edge of the
     * ice-wedge polygon network on the Permafrost Barrens (polygons about
     * {@link #POLYGON} blocks across, a jittered Voronoi tiling). Continuous.
     */
    public static double polygonEdge(int x, int z) {
        double fx = x / POLYGON, fz = z / POLYGON;
        int ci = (int) Math.floor(fx), cj = (int) Math.floor(fz);
        double d1 = Double.MAX_VALUE, d2 = Double.MAX_VALUE;
        for (int dj = -1; dj <= 1; dj++) {
            for (int di = -1; di <= 1; di++) {
                long h = hash(ci + di, cj + dj, POLYGON_SEED);
                double px = ci + di + 0.12 + 0.76 * unit(h, 0);
                double pz = cj + dj + 0.12 + 0.76 * unit(h, 24);
                double d = (px - fx) * (px - fx) + (pz - fz) * (pz - fz);
                if (d < d1) {
                    d2 = d1;
                    d1 = d;
                } else if (d < d2) {
                    d2 = d;
                }
            }
        }
        return (Math.sqrt(d2) - Math.sqrt(d1)) * 0.5 * POLYGON;
    }

    /**
     * Which ice-wedge polygon a column lies in: the nearest jittered site of the same
     * tiling {@link #polygonEdge} measures, as a stable id (its cell coordinates packed
     * into a long). Read-only: nothing about the terrain's height depends on it. For the
     * detail feature that whitens whole polygons into snow sheets.
     */
    public static long polygonCell(int x, int z) {
        double fx = x / POLYGON, fz = z / POLYGON;
        int ci = (int) Math.floor(fx), cj = (int) Math.floor(fz);
        double best = Double.MAX_VALUE;
        int bi = ci, bj = cj;
        for (int dj = -1; dj <= 1; dj++) {
            for (int di = -1; di <= 1; di++) {
                long h = hash(ci + di, cj + dj, POLYGON_SEED);
                double px = ci + di + 0.12 + 0.76 * unit(h, 0);
                double pz = cj + dj + 0.12 + 0.76 * unit(h, 24);
                double d = (px - fx) * (px - fx) + (pz - fz) * (pz - fz);
                if (d < best) {
                    best = d;
                    bi = ci + di;
                    bj = cj + dj;
                }
            }
        }
        return ((long) bi << 32) ^ (bj & 0xFFFFFFFFL);
    }

    private static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private static long hash(int i, int j, long seed) {
        return mix(seed ^ mix(((long) i << 32) ^ (j & 0xFFFFFFFFL)));
    }

    private static double unit(long hash, int shift) {
        return ((hash >>> shift) & 0xFFFFFF) / (double) 0x1000000;
    }

    private static double smooth(double lo, double hi, double value) {
        double t = Math.clamp((value - lo) / (hi - lo), 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }

    private static double terrace(double value, double rise) {
        double q = value / rise;
        double base = Math.floor(q);
        return rise * (base + smooth(0.29, 0.71, q - base));
    }

    // Immutable triangular gradient noise with coordinate-hashed, unit-length gradients.
    private record Noise(long seed) {
        private static final double G = 0.21132486540518713;

        double at(double x, double z, double scale) {
            x /= scale;
            z /= scale;
            double skew = (x + z) * 0.3660254037844386;
            int i = (int) Math.floor(x + skew), j = (int) Math.floor(z + skew);
            double unskew = (i + j) * G;
            x += unskew - i;
            z += unskew - j;
            int a = x > z ? 1 : 0, b = 1 - a;
            return 92.0 * (corner(i, j, x, z)
                    + corner(i + a, j + b, x - a + G, z - b + G)
                    + corner(i + 1, j + 1, x - 1 + 2 * G, z - 1 + 2 * G));
        }

        private double corner(int i, int j, double x, double z) {
            double t = 0.5 - x * x - z * z;
            if (t <= 0.0) return 0.0;
            long h = seed + i * 0x9E3779B97F4A7C15L + j * 0xD1B54A32D192ED03L;
            h = (h ^ (h >>> 30)) * 0xBF58476D1CE4E5B9L;
            h = (h ^ (h >>> 27)) * 0x94D049BB133111EBL;
            h ^= h >>> 31;
            double dot = (h & 4) == 0 ? ((h & 2) == 0 ? x : z)
                    : (x + ((h & 2) == 0 ? z : -z)) * 0.7071067811865476;
            t *= t;
            return t * t * ((h & 1) == 0 ? dot : -dot);
        }
    }
}
