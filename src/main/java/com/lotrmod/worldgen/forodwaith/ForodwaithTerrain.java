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

    private ForodwaithTerrain() {}

    public static final class Column {
        public double weight, height = SEA, fjordCut, fjordBed = SEA;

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
        out.weight = out.fjordCut = 0.0;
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
        h += w[PERMAFROST_BARRENS.ordinal()] * (76 + 4 * slow
                + terrace(5 * mid + 2.6 * detail, 3.2) - 3.6 * crack + 0.6 * grain);

        if (w[GLACIAL_EXPANSE.ordinal()] > 0.0) {
            double seam = BAND.at(u + 28 * mid, v + 17 * crest, 740.0) + 0.14 * mid;
            double band = 1.0 - smooth(0.025, 0.17, Math.abs(seam));
            double spires = band * smooth(0.18, 0.72, crest + 0.32 * detail)
                    * (32 + 15 * tooth + 8 * detail);
            h += w[GLACIAL_EXPANSE.ordinal()] * (119 + terrace(22 * slow + 11 * drift + 7 * mid, 10)
                    + 2.2 * detail + 0.7 * grain + spires);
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
        h += w[FROSTHAUNTED_FOREST.ordinal()] * (86 + 11 * slow + 7 * mid
                + 8 * smooth(-0.35, 0.48, crest) + 2.4 * detail);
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
        h = strand + smooth(0.0, 220.0, shore) * (h - strand);
        h += w[FROZEN_FJORDS.ordinal()] * wall * (56 + 19 * mid + 15 * ridge + 6 * detail + 2 * grain);
        if (Double.isFinite(h)) {
            out.height = Math.clamp(h, -8.0, 276.0);
            out.weight = Math.clamp(weight, 0.0, 1.0);
        }
        return out;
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
