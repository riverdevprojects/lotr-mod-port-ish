package com.lotrmod.worldgen;

import com.lotrmod.LOTRMod;
import com.lotrmod.worldgen.dale.DaleEra;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.biome.Biome;
import com.lotrmod.worldgen.forodwaith.ForodwaithBiome;
import com.lotrmod.worldgen.forodwaith.ForodwaithGeography;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.levelgen.synth.PerlinSimplexNoise;

import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Assigns biomes straight from the region map: one region is one biome.
 *
 * <p>Ocean is decided first, by the landmask rather than the region map, on the
 * same coastline the terrain is built around
 * ({@link MiddleEarthClimate#coastDistance}), so the ocean biome follows the
 * sea.
 *
 * <p>Rivers come next, from the river map: a river's channel takes its
 * region's biome ({@code lotrmod:anduin_river}, {@code lotrmod:celduin}).
 *
 * <p>Otherwise a region's colour on the map is the whole answer, with one
 * exception: the Shire and the land around it are split into rings by
 * {@link ShireZones}. The Shire's outskirts are {@code lotrmod:shire_outskirts},
 * and the band of Eriador and Arnor around it is
 * {@code lotrmod:shire_woodlands}.
 *
 * <p>Lindon is split too, as the original mod had it: open fields
 * ({@code lotrmod:lindon}) broken by broad woods ({@code lotrmod:lindon_woodlands})
 * wherever {@link #LINDON_WOODS} rises high enough.
 *
 * <p>So is Gondor, into five landscapes laid out by {@link GondorTerrain#zone}:
 * open plains ({@code lotrmod:gondor}), tall forest ({@code lotrmod:gondor_forest}),
 * shrubland ({@code lotrmod:gondor_shrubland}), hills of white marble
 * ({@code lotrmod:gondor_marble_hills}) and wetlands ({@code lotrmod:gondor_wetlands}).
 *
 * <p>And Rivendell, into the five landscapes of its valley, laid out by
 * {@link RivendellTerrain#zone}: meadow along the river ({@code lotrmod:rivendell}),
 * old birch wood ({@code lotrmod:rivendell_birch_forest}), terraces of maple and
 * beech ({@code lotrmod:rivendell_maple_forest}), jagged peaks
 * ({@code lotrmod:rivendell_peaks}) and cherry groves on their slopes
 * ({@code lotrmod:rivendell_cherry_grove}).
 *
 * <p>And Lothlórien, into three landscapes laid out by
 * {@link LothlorienTerrain#zone}: golden fields ({@code lotrmod:lothlorien}),
 * the golden wood ({@code lotrmod:lothlorien_forest}) and its old growth of
 * towering mallorns ({@code lotrmod:lothlorien_old_growth}).
 *
 * <p>And Arnor, into three landscapes laid out by {@link ArnorTerrain#zone}:
 * open fields ({@code lotrmod:arnor}), rolling hills ({@code lotrmod:arnor_hills})
 * and ground split by rifts ({@code lotrmod:arnor_split_ground}).
 *
 * <p>And Dale, into the landscapes laid out by {@link DaleTerrain#zone}, whose
 * biomes depend on which era Dale is in ({@link #daleBiome}).
 */
public class MiddleEarthBiomeSource extends BiomeSource {
    public static final MapCodec<MiddleEarthBiomeSource> CODEC = RecordCodecBuilder.mapCodec(
            instance -> instance.group(
                    Biome.CODEC.fieldOf("ocean_biome").forGetter((MiddleEarthBiomeSource s) -> s.oceanBiome),
                    Biome.CODEC.fieldOf("fallback_biome").forGetter((MiddleEarthBiomeSource s) -> s.fallbackBiome),
                    Biome.CODEC.listOf().fieldOf("possible_biomes").forGetter((MiddleEarthBiomeSource s) -> s.regionBiomes),
                    DaleEra.CODEC.optionalFieldOf("dale_era").forGetter((MiddleEarthBiomeSource s) -> s.daleEra)
            ).apply(instance, MiddleEarthBiomeSource::new)
    );

    private final Holder<Biome> oceanBiome;
    private final Holder<Biome> fallbackBiome;
    private final List<Holder<Biome>> regionBiomes;
    /**
     * The era Dale is held in, for the template dimensions {@code /dale transform}
     * copies from; empty for the live world, whose Dale is in {@link DaleEra#live()}.
     */
    private final Optional<DaleEra> daleEra;

    /** Region to biome holder, resolved once from the dimension JSON. */
    private final Map<Region, Holder<Biome>> byRegion;
    private final Map<ForodwaithBiome, Holder<Biome>> forodwaith = new EnumMap<>(ForodwaithBiome.class);

    /** The Shire's rings, or null if the dimension JSON doesn't list them. */
    private final Holder<Biome> shireOutskirts;
    private final Holder<Biome> shireWoodlands;
    /** Lindon's woods, or null if the dimension JSON doesn't list them. */
    private final Holder<Biome> lindonWoodlands;
    /** Gondor's landscapes other than its plains, each null if the dimension JSON doesn't list it. */
    private final Map<GondorTerrain.Zone, Holder<Biome>> gondorZones = new EnumMap<>(GondorTerrain.Zone.class);
    /** Lothlórien's landscapes other than its fields, each null if the dimension JSON doesn't list it. */
    private final Map<LothlorienTerrain.Zone, Holder<Biome>> lothlorienZones = new EnumMap<>(LothlorienTerrain.Zone.class);
    /** Arnor's landscapes other than its fields, each null if the dimension JSON doesn't list it. */
    private final Map<ArnorTerrain.Zone, Holder<Biome>> arnorZones = new EnumMap<>(ArnorTerrain.Zone.class);
    /** Rivendell's landscapes other than its meadow, each null if the dimension JSON doesn't list it. */
    private final Map<RivendellTerrain.Zone, Holder<Biome>> rivendellZones = new EnumMap<>(RivendellTerrain.Zone.class);
    /** Dale's landscapes in each era, each null if the dimension JSON doesn't list it; see {@link #daleBiome}. */
    private final Holder<Biome> daleMeadows, daleWoods, daleTown, erebor, longLake;
    private final Holder<Biome> desolation, daleWitheredLands, daleBurntWoods, daleRuins, ereborDesolation;

    /** Feature size of the region-boundary warp, as a noise input scale. */
    private static final double WARP_SCALE = 1.0 / 40.0;
    /** How far, in blocks, the warp can shift a region lookup. */
    private static final double WARP_BLOCKS = 18.0;

    private final PerlinSimplexNoise regionWarp =
            new PerlinSimplexNoise(RandomSource.create(24680L), List.of(0, 1, 2));

    /** Where Lindon is wooded: above {@link #LINDON_WOODS_THRESHOLD}, on features about this many blocks across. */
    private static final double LINDON_WOODS_SCALE = 1.0 / 600.0;
    private static final double LINDON_WOODS_THRESHOLD = 0.15;
    private static final PerlinSimplexNoise LINDON_WOODS =
            new PerlinSimplexNoise(RandomSource.create(44045L), List.of(0, 1, 2));

    public MiddleEarthBiomeSource(Holder<Biome> oceanBiome, Holder<Biome> fallbackBiome, List<Holder<Biome>> regionBiomes,
            Optional<DaleEra> daleEra) {
        this.oceanBiome = oceanBiome;
        this.fallbackBiome = fallbackBiome;
        this.regionBiomes = regionBiomes;
        this.daleEra = daleEra;

        // Holders arrive from the codec already registry-bound, so they are safe
        // to hand back for chunk save and network sync. Match them to regions by
        // biome path, which Region derives from its own enum name.
        this.byRegion = new EnumMap<>(Region.class);
        for (Holder<Biome> holder : regionBiomes) {
            holder.unwrapKey().ifPresent(key -> {
                ResourceLocation id = key.location();
                if (!id.getNamespace().equals(LOTRMod.MODID)) return;
                for (Region region : Region.values()) {
                    if (region.getBiomeName().equals(id.getPath())) {
                        byRegion.put(region, holder);
                        break;
                    }
                }
            });
        }

        for (ForodwaithBiome landscape : ForodwaithBiome.values()) {
            Holder<Biome> biome = findBiome(regionBiomes, landscape.path());
            if (biome != null) forodwaith.put(landscape, biome);
        }

        this.shireOutskirts = findBiome(regionBiomes, "shire_outskirts");
        this.shireWoodlands = findBiome(regionBiomes, "shire_woodlands");
        this.lindonWoodlands = findBiome(regionBiomes, "lindon_woodlands");
        for (GondorTerrain.Zone zone : GondorTerrain.Zone.values()) {
            if (zone == GondorTerrain.Zone.PLAINS) continue;
            Holder<Biome> biome = findBiome(regionBiomes, "gondor_" + zone.name().toLowerCase(Locale.ROOT));
            if (biome != null) gondorZones.put(zone, biome);
        }
        for (LothlorienTerrain.Zone zone : LothlorienTerrain.Zone.values()) {
            if (zone == LothlorienTerrain.Zone.PLAINS) continue;
            Holder<Biome> biome = findBiome(regionBiomes, "lothlorien_" + zone.name().toLowerCase(Locale.ROOT));
            if (biome != null) lothlorienZones.put(zone, biome);
        }
        for (ArnorTerrain.Zone zone : ArnorTerrain.Zone.values()) {
            if (zone == ArnorTerrain.Zone.FIELDS) continue;
            Holder<Biome> biome = findBiome(regionBiomes, "arnor_" + zone.name().toLowerCase(Locale.ROOT));
            if (biome != null) arnorZones.put(zone, biome);
        }
        for (RivendellTerrain.Zone zone : RivendellTerrain.Zone.values()) {
            if (zone == RivendellTerrain.Zone.PLAINS) continue;
            Holder<Biome> biome = findBiome(regionBiomes, "rivendell_" + zone.name().toLowerCase(Locale.ROOT));
            if (biome != null) rivendellZones.put(zone, biome);
        }

        this.daleMeadows = findBiome(regionBiomes, "dale_meadows");
        this.daleWoods = findBiome(regionBiomes, "dale_woods");
        this.daleTown = findBiome(regionBiomes, "dale_town");
        this.erebor = findBiome(regionBiomes, "erebor");
        this.longLake = findBiome(regionBiomes, "long_lake");
        this.desolation = findBiome(regionBiomes, "desolation_of_smaug");
        this.daleWitheredLands = findBiome(regionBiomes, "dale_withered_lands");
        this.daleBurntWoods = findBiome(regionBiomes, "dale_burnt_woods");
        this.daleRuins = findBiome(regionBiomes, "dale_ruins");
        this.ereborDesolation = findBiome(regionBiomes, "erebor_desolation");

        LOTRMod.LOGGER.info("MiddleEarthBiomeSource: resolved {} of {} region biomes",
                byRegion.size(), Region.biomeRegions().length);
    }

    private static Holder<Biome> findBiome(List<Holder<Biome>> biomes, String path) {
        for (Holder<Biome> holder : biomes) {
            if (holder.is(ResourceLocation.fromNamespaceAndPath(LOTRMod.MODID, path))) return holder;
        }
        return null;
    }

    @Override
    protected Stream<Holder<Biome>> collectPossibleBiomes() {
        return Stream.concat(regionBiomes.stream(), Stream.of(oceanBiome, fallbackBiome));
    }

    @Override
    protected MapCodec<? extends BiomeSource> codec() {
        return CODEC;
    }

    @Override
    public Holder<Biome> getNoiseBiome(int x, int y, int z, Climate.Sampler sampler) {
        // Biome coords are quart-resolution: one step is 4 blocks.
        int worldX = x << 2;
        int worldZ = z << 2;

        if (isOcean(worldX, worldZ)) return oceanBiome;

        Holder<Biome> river = riverBiome(worldX, worldZ);
        if (river != null) return river;

        Region region = getRegion(worldX, worldZ);
        Holder<Biome> ring = switch (ShireZones.zone(worldX, worldZ, region)) {
            case OUTSKIRTS -> shireOutskirts;
            case WOODLANDS -> shireWoodlands;
            default -> null;
        };
        if (ring != null) return ring;

        if (region == Region.LINDON && lindonWoodlands != null && isLindonWoods(worldX, worldZ)) {
            return lindonWoodlands;
        }

        if (region == Region.GONDOR) {
            Holder<Biome> landscape = gondorZones.get(GondorTerrain.zone(worldX, worldZ));
            if (landscape != null) return landscape;
        }

        if (region == Region.LOTHLORIEN) {
            Holder<Biome> landscape = lothlorienZones.get(LothlorienTerrain.zone(worldX, worldZ));
            if (landscape != null) return landscape;
        }

        if (region == Region.ARNOR) {
            Holder<Biome> landscape = arnorZones.get(ArnorTerrain.zone(worldX, worldZ));
            if (landscape != null) return landscape;
        }

        if (region == Region.RIVENDELL) {
            Holder<Biome> landscape = rivendellZones.get(RivendellTerrain.zone(worldX, worldZ));
            if (landscape != null) return landscape;
        }

        if (region == Region.DALE) {
            Holder<Biome> landscape = daleBiome(worldX, worldZ);
            if (landscape != null) return landscape;
        }

        if (region == Region.FORODWAITH && ForodwaithGeography.isReady()) {
            Holder<Biome> landscape = forodwaith.get(ForodwaithGeography.biome(worldX, worldZ));
            if (landscape != null) return landscape;
        }

        Holder<Biome> biome = byRegion.get(region);
        return biome != null ? biome : fallbackBiome;
    }

    /** The column last looked up on this thread; biomes are asked for a column at a time. */
    private final ThreadLocal<RiverColumn> lastRiverColumn = ThreadLocal.withInitial(RiverColumn::new);

    private static final class RiverColumn {
        long column = Long.MIN_VALUE;
        Holder<Biome> biome;
    }

    /** The river's biome if this is in a river channel from the river map, else null. */
    private Holder<Biome> riverBiome(int worldX, int worldZ) {
        long column = ((long) worldX << 32) | (worldZ & 0xFFFFFFFFL);
        RiverColumn last = lastRiverColumn.get();
        if (last.column != column) {
            last.column = column;
            RiverMap.Sample river = RiverMap.sample(worldX, worldZ);
            last.biome = river != null && RiverTerrain.inChannel(river) ? byRegion.get(river.river()) : null;
        }
        return last.biome;
    }

    /** The era this dimension's Dale is in. */
    public DaleEra daleEra() {
        return daleEra.orElseGet(DaleEra::live);
    }

    /**
     * Dale's biome here, for the landscape {@link DaleTerrain#zone} says it is
     * and the era Dale is in: green fields, meadows, woods and town under the
     * Mountain in Girion's day; in the Desolation, near the Mountain, burnt
     * ground, charred woods and the ruins of the town, and further out,
     * fields and meadows gone wild, the woods still standing. The river and
     * the Long Lake are the same in both.
     */
    private Holder<Biome> daleBiome(int x, int z) {
        DaleTerrain.Zone zone = DaleTerrain.zone(x, z);
        if (daleEra() == DaleEra.FLOURISHING) {
            return switch (zone) {
                case FIELDS -> byRegion.get(Region.DALE);
                case MEADOWS -> daleMeadows;
                case WOODS -> daleWoods;
                case MOUNTAIN -> erebor;
                case TOWN -> daleTown;
                case RIVER -> byRegion.get(Region.CELDUIN);
                case LAKE -> longLake;
            };
        }
        boolean scorched = DaleTerrain.scorched(x, z);
        return switch (zone) {
            case FIELDS, MEADOWS -> scorched ? desolation : daleWitheredLands;
            case WOODS -> scorched ? daleBurntWoods : daleWoods;
            case MOUNTAIN -> ereborDesolation;
            case TOWN -> daleRuins;
            case RIVER -> byRegion.get(Region.CELDUIN);
            case LAKE -> longLake;
        };
    }

    /** Whether this column of Lindon lies in its woods rather than its fields. */
    private static boolean isLindonWoods(int worldX, int worldZ) {
        return LINDON_WOODS.getValue(worldX * LINDON_WOODS_SCALE, worldZ * LINDON_WOODS_SCALE, false)
                > LINDON_WOODS_THRESHOLD;
    }

    /** Whether the landmask marks this column as ocean. */
    private boolean isOcean(int worldX, int worldZ) {
        return LandmaskLoader.isLoaded()
                && MiddleEarthClimate.coastDistance(worldX, worldZ) < 0;
    }

    /**
     * The region at a world position. Falls back to Eriador only if the region
     * map failed to load, which also shows up as {@code Region map: false} on
     * the debug screen.
     *
     * <p>The lookup is domain-warped: the region map is one pixel per 16
     * blocks, so sampled straight it draws every region boundary as a
     * staircase of 16x16 squares. Shifting the sample point by a smooth noise
     * offset bends those edges into organic lines. This is the one region
     * lookup for both biomes and surface blocks, so the two always agree.
     */
    public Region getRegion(int worldX, int worldZ) {
        if (!RegionMapLoader.isLoaded()) return Region.ERIADOR;
        int wx = (int) Math.round(regionWarp.getValue(worldX * WARP_SCALE, worldZ * WARP_SCALE, false) * WARP_BLOCKS);
        int wz = (int) Math.round(regionWarp.getValue((worldX + 7919) * WARP_SCALE, (worldZ - 7919) * WARP_SCALE, false) * WARP_BLOCKS);
        return RegionMapLoader.getRegion(worldX + wx, worldZ + wz);
    }
}
