package com.lotrmod.worldgen.forodwaith;

import com.lotrmod.worldgen.Region;
import com.lotrmod.worldgen.RegionMapLoader;

import java.util.EnumMap;
import java.util.Map;

/** Deterministic candidate columns for biome verification and camera scouting, not spawn positions. */
public final class ForodwaithAnchors {
    private static final int STEP = 48;
    private static final int[][] OFFSETS = {{-48,0},{48,0},{0,-48},{0,48},{-34,-34},{-34,34},{34,-34},{34,34}};
    private static Map<ForodwaithBiome, Anchor> cache;

    private ForodwaithAnchors() {}

    public record Anchor(int x, int z, int compatibleNeighbors, double blendShare) {}

    static synchronized void invalidate() {
        cache = null;
    }

    /** Runs only when requested by tooling. Verify actual y and final registered biome in-game. */
    public static synchronized Map<ForodwaithBiome, Anchor> find() {
        if (cache != null) return cache;
        int[] extent = ForodwaithGeography.extent();
        if (extent == null || !RegionMapLoader.isLoaded()) return Map.of();
        EnumMap<ForodwaithBiome, Anchor> best = new EnumMap<>(ForodwaithBiome.class);
        var sample = new ForodwaithGeography.Sample();
        double[] weights = new double[ForodwaithBiome.COUNT];
        for (int z=extent[1]; z<=extent[3]; z+=STEP) for (int x=extent[0]; x<=extent[2]; x+=STEP) {
            if (RegionMapLoader.getRegion(x,z) != Region.FORODWAITH) continue;
            ForodwaithGeography.sample(x,z,sample);
            var biome = ForodwaithGeography.classify(sample,weights);
            var old = best.get(biome);
            double share = biome == ForodwaithBiome.FROSTFIRE_BASIN ? sample.basin : weights[biome.ordinal()];
            if (old != null && old.compatibleNeighbors == OFFSETS.length && old.blendShare >= share) continue;
            int neighbors = 0;
            for (int[] step : OFFSETS) {
                int nx=x+step[0],nz=z+step[1];
                if (RegionMapLoader.getRegion(nx,nz) == Region.FORODWAITH && ForodwaithGeography.biome(nx,nz) == biome) neighbors++;
            }
            if (old == null || neighbors>old.compatibleNeighbors || (neighbors==old.compatibleNeighbors && share>old.blendShare)) {
                best.put(biome,new Anchor(x,z,neighbors,share));
            }
        }
        cache = Map.copyOf(best);
        return cache;
    }
}
