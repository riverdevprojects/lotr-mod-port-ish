package com.lotrmod.worldgen.forodwaith;

import com.lotrmod.worldgen.LandmaskLoader;
import com.lotrmod.worldgen.Region;
import com.lotrmod.worldgen.RegionMapLoader;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.TreeMap;

/**
 * The drowned glacial valleys of Forodwaith. Layout is in world blocks, from
 * the actual coastline, independently of the order in which terrain is read.
 * Each system has one validated sea entrance. Tributaries start on an existing
 * centre line; there is no separate noise threshold that can make inland lakes.
 *
 * <p>Rebuild after both maps load, once Geography has published its extent.
 * Only the extent is needed from Geography; never call its landscape sampler
 * here, since that sampler in turn reads {@link #zone}.
 */
public final class ForodwaithFjords {
    private ForodwaithFjords() {}

    private static final int PIXEL = RegionMapLoader.BLOCKS_PER_PIXEL;
    private static final long SEED = 0x4F91B32AD6E8075CL;

    // Independent ceilings on discovery, validation, tracing and final size.
    private static final int MAX_PROBES = 1_200_000;
    private static final int MAX_COAST_PROBES = 4096;
    private static final int MAX_TRACES = 192;
    private static final int MAX_SYSTEMS = 64;
    private static final int MAX_SEA_STEPS = 80;

    private static final double STEP = 40.0;
    private static final double ENTRANCE = 240.0;
    private static final double OFFSHORE = 56.0;
    private static final double APRON = 92.0;
    private static final double TWO_PI = Math.PI * 2.0;

    // A sparse acceleration structure only. Its cells do not place or shape
    // the valleys. Every segment is indexed out to its entire blending apron.
    private static final int BIN_SHIFT = 8;
    private static final Index EMPTY = new Index(0, 0, 0, new long[0], new Segment[0][]);
    private static volatile Index index = EMPTY;
    private static final ThreadLocal<Valley> SCRATCH = ThreadLocal.withInitial(Valley::new);

    /**
     * Reusable column sample. All weights are continuous and in [0,1]. Depth
     * is in blocks, not a weight. A caller owns its instance and may reuse it
     * for successive columns. Every field is overwritten, including on a miss.
     */
    public static final class Valley {
        /** Geography's full fjord share, including the cliff shoulders. */
        public double zone;
        /** Strength of excavation; one across the navigable interior. */
        public double cut;
        /** Target bed depth below sea level, before applying cut. */
        public double depth;
        /** Above-water cliff envelope, outside the excavated floor. */
        public double wall;
        /** Intermittent narrow ice-shelf envelope along the inner banks. */
        public double shelf;

        private Valley clear() {
            zone = cut = depth = wall = shelf = 0.0;
            return this;
        }
    }

    /** Number of accepted sea-connected systems, not segments or tributaries. */
    public static int count() {
        Index current = index;
        return current.available() ? current.count : 0;
    }

    /** Landscape weight used by ForodwaithGeography, including both banks. */
    public static double zone(int x, int z) {
        return sample(x, z, SCRATCH.get()).zone;
    }

    /**
     * Samples the union of the tapered valleys, not just the nearest vertex or
     * the nearest unweighted centre line. At a confluence the wider/deeper cut
     * survives, and the tributary cannot leave a dam across its parent.
     *
     * <p>Terrain integration: first form the ordinary height H, including any
     * cliff relief scaled by wall. Set bed = seaLevel - depth, then use
     * H + cut * (min(H, bed) - H). For positive-solid density D instead, use
     * D + cut * (min(D, (bed - y) * verticalScale) - D), with verticalScale
     * matching the surrounding density gradient. Apply this after the ordinary
     * terrain blend, before filling water to sea level. Do not multiply cut by
     * zone a second time or threshold either weight. The full-strength inner
     * strip stays submerged even through high relief; the smooth outer ramp
     * retains the cliff and joins its unmodified shoulder without a height step.
     * Shelf is a separate, optional surface treatment, not a solid floor mask.
     */
    public static Valley sample(int x, int z, Valley out) {
        out.clear();
        Index current = index;
        if (!current.available()) return out;
        int slot = Arrays.binarySearch(current.keys, key(x, z));
        if (slot < 0) return out;

        Region region = RegionMapLoader.getRegion(x, z);
        if (region != Region.FORODWAITH && region != Region.OCEAN) return out;
        double shore = LandmaskLoader.getShoreDistance(x, z);
        if (!Double.isFinite(shore) || shore <= -72.0) return out;
        // In particular, never carve dry land painted as another region, even
        // if its colour disagrees with the interpolated landmask at the coast.
        if (region != Region.FORODWAITH && shore > 0.0) return out;

        boolean water = shore <= 0.0;
        double inset = -APRON;
        for (Segment segment : current.bins[slot]) {
            if (water && !segment.mouth) continue;
            if (x < segment.minX || x > segment.maxX || z < segment.minZ || z > segment.maxZ) continue;
            inset = Math.max(inset, segment.inset(x, z));
        }
        if (inset <= -APRON) return out;

        // Positive inset is inside the nominal water line. Only the entrance
        // segment reaches the sea. Fade it into the real seabed rather than
        // terminating the excavation at the zero crossing of the landmask.
        double seaBlend = smooth(-72.0, -12.0, shore);
        double landBlend = smooth(0.0, 76.0, shore);
        out.zone = smooth(-APRON, -30.0, inset) * seaBlend;
        out.cut = smooth(-27.0, 0.0, inset) * seaBlend;
        out.depth = smooth(-27.0, -3.0, inset) * (12.0 + 36.0 * smooth(0.0, 43.0, inset));
        out.wall = landBlend * smooth(-APRON, -38.0, inset) * (1.0 - smooth(-34.0, -2.0, inset));

        // A broken fringe only. Even the narrowest arm retains a clear centre.
        // Evaluate after union so there is no shelf across a branch junction.
        if (inset > -5.0 && inset < 15.0 && landBlend > 0.0) {
            double exposure = 0.55 * Math.sin(x * 0.0121 + z * 0.0073 + 1.7)
                    + 0.30 * Math.sin(z * 0.0263 - x * 0.0041)
                    + 0.15 * Math.sin(x * 0.0477 + z * 0.0329 + 3.1);
            out.shelf = landBlend * smooth(-5.0, 1.0, inset) * (1.0 - smooth(4.0, 15.0, inset))
                    * smooth(-0.08, 0.32, exposure);
        }
        return out;
    }

    /** Builds privately and publishes one complete, read-only lookup index. */
    public static synchronized void rebuild() {
        Index built = EMPTY;
        try {
            if (!mapsReady()) return;
            int width = RegionMapLoader.getWorldWidth();
            int height = RegionMapLoader.getWorldHeight();
            int[] extent = ForodwaithGeography.extent();
            if (extent == null || extent.length != 4 || extent[2] <= extent[0] || extent[3] <= extent[1]) return;
            if (extent[0] < -width / 2 - PIXEL || extent[2] > width / 2 + PIXEL
                    || extent[1] < -height / 2 - PIXEL || extent[3] > height / 2 + PIXEL) return;
            Index candidate = new Builder(width, height).build(extent);
            if (mapsReady() && width == RegionMapLoader.getWorldWidth()
                    && height == RegionMapLoader.getWorldHeight()) built = candidate;
        } catch (IndexOutOfBoundsException badMap) {
            // A partially replaced map/index must not leave the previous layout live.
            built = EMPTY;
        } finally {
            index = built;
        }
    }

    private static boolean mapsReady() {
        if (!RegionMapLoader.isLoaded() || !LandmaskLoader.isLoaded()
                || PIXEL != LandmaskLoader.BLOCKS_PER_PIXEL) return false;
        int w = RegionMapLoader.getImageWidth();
        int h = RegionMapLoader.getImageHeight();
        return w > 0 && h > 0 && w <= Integer.MAX_VALUE / PIXEL && h <= Integer.MAX_VALUE / PIXEL
                && (long) w * h <= Integer.MAX_VALUE
                && RegionMapLoader.getWorldWidth() == LandmaskLoader.getWorldWidth()
                && RegionMapLoader.getWorldHeight() == LandmaskLoader.getWorldHeight();
    }

    private record Index(int width, int height, int count, long[] keys, Segment[][] bins) {
        boolean available() {
            return count != 0 && RegionMapLoader.isLoaded() && LandmaskLoader.isLoaded()
                    && width == RegionMapLoader.getWorldWidth() && height == RegionMapLoader.getWorldHeight()
                    && width == LandmaskLoader.getWorldWidth() && height == LandmaskLoader.getWorldHeight();
        }
    }

    private record Point(double x, double z, double radius) {}
    private record Direction(double x, double z) {}
    private record Mouth(double x, double z, Direction inward, double spacing, double score, long seed) {}

    /** A capsule with a linearly varying radius and round ends. */
    private static final class Segment {
        final double x, z, ux, uz, length, radius, slope, shift;
        final int minX, minZ, maxX, maxZ;
        final boolean mouth;

        Segment(Point a, Point b, boolean mouth) {
            x = a.x;
            z = a.z;
            double dx = b.x - x, dz = b.z - z;
            length = Math.hypot(dx, dz);
            ux = dx / length;
            uz = dz / length;
            radius = a.radius;
            slope = (b.radius - radius) / length;
            // All generated radius changes are smaller than the step length.
            shift = slope / Math.sqrt(1.0 - slope * slope);
            double reach = Math.max(radius, b.radius) + APRON;
            minX = (int) Math.floor(Math.min(x, b.x) - reach);
            minZ = (int) Math.floor(Math.min(z, b.z) - reach);
            maxX = (int) Math.ceil(Math.max(x, b.x) + reach);
            maxZ = (int) Math.ceil(Math.max(z, b.z) + reach);
            this.mouth = mouth;
        }

        // Maximise radius(s) - distance(point, centre(s)) over the segment.
        // Accounting for taper here avoids a width discontinuity at a joint.
        double inset(double px, double pz) {
            double dx = px - x, dz = pz - z;
            double along = dx * ux + dz * uz;
            double across = Math.abs(dx * uz - dz * ux);
            double s = Math.clamp(along + across * shift, 0.0, length);
            double end = along - s;
            return radius + slope * s - Math.sqrt(across * across + end * end);
        }
    }

private static final class Builder {
        private final int width, height;
        private final TreeMap<Long, List<Segment>> bins = new TreeMap<>();
        private int traces;

        Builder(int width, int height) {
            this.width = width;
            this.height = height;
        }

        Index build(int[] extent) {
            int left = Math.max(-width / 2, extent[0]);
            int top = Math.max(-height / 2, extent[1]);
            int right = Math.min(width - width / 2, extent[2] + 1);
            int bottom = Math.min(height - height / 2, extent[3] + 1);
            if (right <= left || bottom <= top) return EMPTY;
            int stride = PIXEL;
            while ((((long) right - left + stride - 1) / stride)
                    * (((long) bottom - top + stride - 1) / stride) > MAX_PROBES) stride *= 2;

            // Reservoir sampling gives the entire coastline a chance under the cap.
            SplittableRandom random = new SplittableRandom(SEED);
            int[] xs = new int[MAX_COAST_PROBES], zs = new int[MAX_COAST_PROBES];
            int seen = 0;
            for (int z = top; z < bottom; z += stride) {
                for (int x = left; x < right; x += stride) {
                    double d = shore(x, z);
                    if (!(d > 0.0 && d <= stride * 1.5)) continue;
                    if (RegionMapLoader.getRegion(x, z) != Region.FORODWAITH) continue;
                    int slot = seen < MAX_COAST_PROBES ? seen : random.nextInt(seen + 1);
                    seen++;
                    if (slot < MAX_COAST_PROBES) { xs[slot] = x; zs[slot] = z; }
                }
            }
            List<Mouth> candidates = new ArrayList<>();
            for (int i = 0; i < Math.min(seen, MAX_COAST_PROBES); i++) {
                Mouth m = mouth(xs[i], zs[i], stride, random.nextLong());
                if (m != null) candidates.add(m);
            }
            candidates.sort(Comparator.comparingDouble(Mouth::score).reversed().thenComparingLong(Mouth::seed));
            List<Mouth> accepted = new ArrayList<>();
            next: for (Mouth m : candidates) {
                if (accepted.size() >= MAX_SYSTEMS || traces >= MAX_TRACES) break;
                for (Mouth other : accepted) {
                    if (Math.hypot(m.x - other.x, m.z - other.z) < Math.max(m.spacing, other.spacing)) continue next;
                }
                if (grow(m)) accepted.add(m);
            }
            if (accepted.isEmpty()) return EMPTY;
            long[] keys = new long[bins.size()];
            Segment[][] values = new Segment[bins.size()][];
            int i = 0;
            for (Map.Entry<Long, List<Segment>> entry : bins.entrySet()) {
                keys[i] = entry.getKey();
                values[i++] = entry.getValue().toArray(new Segment[0]);
            }
            return new Index(width, height, accepted.size(), keys, values);
        }

        private double shore(double x, double z) {
            int ix = (int) Math.round(x), iz = (int) Math.round(z);
            if (ix < -width / 2 || ix >= width - width / 2
                    || iz < -height / 2 || iz >= height - height / 2) return Double.NaN;
            return LandmaskLoader.getShoreDistance(ix, iz);
        }

        private Mouth mouth(int x, int z, int stride, long seed) {
            double h = Math.max(32.0, stride * 0.75);
            double dx = shore(x + h, z) - shore(x - h, z);
            double dz = shore(x, z + h) - shore(x, z - h);
            double norm = Math.hypot(dx, dz);
            if (!Double.isFinite(norm) || norm < 1.0) return null;
            dx /= norm;
            dz /= norm;
            double lo = 0.0, hi = Math.max(64.0, stride * 2.5);
            if (!(shore(x - dx * hi, z - dz * hi) <= 0.0)) return null;
            for (int i = 0; i < 20; i++) {
                double mid = (lo + hi) * 0.5;
                double d = shore(x - dx * mid, z - dz * mid);
                if (!Double.isFinite(d)) return null;
                if (d > 0.0) lo = mid; else hi = mid;
            }
            double cx = x - dx * hi, cz = z - dz * hi;
            Point inland = new Point(cx + dx * ENTRANCE, cz + dz * ENTRANCE, 0.0);
            double clearance = shore(inland.x, inland.z);
            if (!Double.isFinite(clearance) || clearance < 120.0) return null;

            // Require a sustained open-water run, not just a wet coastal pixel.
            for (int i = 1; i <= MAX_SEA_STEPS; i++) {
                double distance = OFFSHORE + i * (double) PIXEL;
                Point sea = new Point(cx - dx * distance, cz - dz * distance, 0.0);
                double d = shore(sea.x, sea.z);
                if (!Double.isFinite(d) || d > 0.0) return null;
                if (distance < 480.0 || d > -144.0) continue;
                if (!valid(sea, inland, true)) return null;
                SplittableRandom rng = new SplittableRandom(seed);
                return new Mouth(cx, cz, new Direction(dx, dz), rng.nextDouble(720.0, 1300.0),
                        clearance + rng.nextDouble(180.0), seed);
            }
            return null;
        }

        // Walk every crossed block cell without rounding the stored geometry.
        private boolean valid(Point a, Point b, boolean entrance) {
            int x = (int) Math.round(a.x), z = (int) Math.round(a.z);
            int ex = (int) Math.round(b.x), ez = (int) Math.round(b.z);
            int sx = Integer.compare(ex, x), sz = Integer.compare(ez, z);
            boolean dry = !entrance;
            int remaining = Math.abs(ex - x) + Math.abs(ez - z);
            for (; remaining >= 0; remaining--) {
                double d = shore(x, z);
                if (!Double.isFinite(d)) return false;
                Region r = RegionMapLoader.getRegion(x, z);
                if (entrance && Math.hypot(b.x - x, b.z - z) >= ENTRANCE + OFFSHORE - 1.0
                        && (d > 0.0 || r != Region.OCEAN)) return false;
                if (d > 0.0) {
                    if (r != Region.FORODWAITH) return false;
                    if (!entrance && d < Math.max(a.radius, b.radius) + 28.0) return false;
                    dry = true;
                } else if (dry || (r != Region.OCEAN && r != Region.FORODWAITH)) return false;
                if (x == ex && z == ez) return dry;
                double tx = x == ex ? Double.POSITIVE_INFINITY : (x + sx * 0.5 - a.x) / (b.x - a.x);
                double tz = z == ez ? Double.POSITIVE_INFINITY : (z + sz * 0.5 - a.z) / (b.z - a.z);
                if (tx < tz || (tx == tz && sx > 0)) x += sx; else z += sz;
            }
            return false;
        }

        private boolean grow(Mouth m) {
            SplittableRandom rng = new SplittableRandom(m.seed);
            double dx = m.inward.x, dz = m.inward.z;
            double radius = rng.nextDouble(64.0, 94.0);
            Point sea = new Point(m.x - dx * OFFSHORE, m.z - dz * OFFSHORE, radius);
            Point start = new Point(m.x + dx * ENTRANCE, m.z + dz * ENTRANCE, radius * 0.84);
            if (!valid(sea, start, true)) return false;
            List<Point> trunk = trace(start, Math.atan2(dz, dx), rng.nextInt(28, 62),
                    rng.nextDouble(18.0, 27.0), rng);
            if (trunk.size() < 13) return false;
            add(new Segment(sea, start, true));
            store(trunk);

            int arms = rng.nextInt(1, 4);
            double side = rng.nextBoolean() ? 1.0 : -1.0;
            for (int i = 0; i < arms && traces < MAX_TRACES; i++) {
                int k = rng.nextInt(3, trunk.size() - 4);
                Point p = trunk.get(k), prev = trunk.get(k - 1);
                double bearing = Math.atan2(p.z - prev.z, p.x - prev.x);
                Point root = new Point(p.x, p.z, p.radius * rng.nextDouble(0.55, 0.78));
                List<Point> arm = trace(root, bearing + side * rng.nextDouble(0.48, 1.05),
                        rng.nextInt(9, 27), Math.min(root.radius * 0.7, 13.0), rng);
                if (arm.size() >= 6) store(arm);
                side = -side;
            }
            return true;
        }

        private List<Point> trace(Point start, double heading, int steps, double tip, SplittableRandom rng) {
            traces++;
            List<Point> path = new ArrayList<>();
            path.add(start);
            double phase = rng.nextDouble(TWO_PI), bend = 0.0;
            Point p = start;
            for (int i = 1; i <= steps; i++) {
                bend = 0.85 * bend + rng.nextDouble(-0.09, 0.09);
                double angle = heading + 0.28 * Math.sin(phase + i * 0.19) + bend;
                double radius = start.radius + (tip - start.radius) * i / steps;
                Point q = new Point(p.x + STEP * Math.cos(angle), p.z + STEP * Math.sin(angle), radius);
                if (!valid(p, q, false)) break;
                path.add(q);
                p = q;
            }
            return path;
        }

        private void store(List<Point> path) {
            for (int i = 1; i < path.size(); i++) add(new Segment(path.get(i - 1), path.get(i), false));
        }

        private void add(Segment s) {
            for (int bx = s.minX >> BIN_SHIFT; bx <= (s.maxX >> BIN_SHIFT); bx++) {
                for (int bz = s.minZ >> BIN_SHIFT; bz <= (s.maxZ >> BIN_SHIFT); bz++) {
                    bins.computeIfAbsent(key(bx << BIN_SHIFT, bz << BIN_SHIFT), k -> new ArrayList<>()).add(s);
                }
            }
        }
    }

    private static long key(int x, int z) {
        return ((long) (x >> BIN_SHIFT) << 32) | ((z >> BIN_SHIFT) & 0xffffffffL);
    }

    private static double smooth(double low, double high, double value) {
        double t = Math.clamp((value - low) / (high - low), 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }
}
