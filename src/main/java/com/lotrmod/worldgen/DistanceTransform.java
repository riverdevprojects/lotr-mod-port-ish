package com.lotrmod.worldgen;

/**
 * Exact Euclidean distance transform on a grid, after Felzenszwalb and
 * Huttenlocher: one 1-D pass down each column, then one along each row. The
 * same transform {@link LandmaskLoader} builds its shore distance with, here
 * for any boolean grid.
 *
 * <p>Pure Java, no game state, so it can be checked in plain unit tests.
 */
public final class DistanceTransform {
    private DistanceTransform() {}

    /** Stand-in for "infinitely far" before the transform; finite so the parabola maths stays finite. */
    private static final double INF = 1e20;

    /**
     * Distance from every cell to the nearest cell marked in {@code source},
     * times {@code cellSize}, and no more than {@code max} (which is also the
     * answer everywhere if nothing is marked).
     */
    public static float[] distance(boolean[] source, int width, int height, double cellSize, double max) {
        double[] squared = squared(source, width, height);
        float[] out = new float[squared.length];
        for (int i = 0; i < squared.length; i++) {
            out[i] = (float) Math.min(max, Math.sqrt(squared[i]) * cellSize);
        }
        return out;
    }

    /** Squared distance, in cells, from every cell to the nearest marked one. */
    public static double[] squared(boolean[] source, int width, int height) {
        if (source.length != width * height) {
            throw new IllegalArgumentException("grid is " + source.length + " cells, not " + width + "x" + height);
        }
        int n = Math.max(width, height);
        double[] f = new double[n];
        double[] d = new double[n];
        int[] v = new int[n];
        double[] z = new double[n + 1];

        double[] grid = new double[width * height];
        for (int i = 0; i < grid.length; i++) grid[i] = source[i] ? 0.0 : INF;

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) f[y] = grid[y * width + x];
            transform(f, height, d, v, z);
            for (int y = 0; y < height; y++) grid[y * width + x] = d[y];
        }
        for (int y = 0; y < height; y++) {
            int row = y * width;
            System.arraycopy(grid, row, f, 0, width);
            transform(f, width, d, v, z);
            System.arraycopy(d, 0, grid, row, width);
        }
        return grid;
    }

    /** 1-D squared distance transform of {@code f[0..n)} into {@code d}: the lower envelope of parabolas. */
    private static void transform(double[] f, int n, double[] d, int[] v, double[] z) {
        int k = 0;
        v[0] = 0;
        z[0] = Double.NEGATIVE_INFINITY;
        z[1] = Double.POSITIVE_INFINITY;
        for (int q = 1; q < n; q++) {
            double s = intersect(f, q, v[k]);
            while (s <= z[k]) {
                k--;
                s = intersect(f, q, v[k]);
            }
            k++;
            v[k] = q;
            z[k] = s;
            z[k + 1] = Double.POSITIVE_INFINITY;
        }
        k = 0;
        for (int q = 0; q < n; q++) {
            while (z[k + 1] < q) k++;
            double dq = q - v[k];
            d[q] = dq * dq + f[v[k]];
        }
    }

    private static double intersect(double[] f, int q, int p) {
        return ((f[q] + (double) q * q) - (f[p] + (double) p * p)) / (2.0 * q - 2.0 * p);
    }
}
