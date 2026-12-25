package com.lotrmod.worldgen.feature;

import com.lotrmod.worldgen.forodwaith.ForodwaithBiome;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.FeatureConfiguration;

/**
 * Sparse, terrain-following ice landmarks. Geometry is planned and checked
 * in full before the first block is written.
 */
public final class ForodwaithIceLandmarkFeature extends Feature<ForodwaithIceLandmarkFeature.Config> {
    private static final int RADIUS = 6;
    private static final int WIDTH = RADIUS * 2 + 1;

    private static int maxLocalRelief(Kind kind) {
        return switch (kind) {
            case GLACIAL_SPIRES -> 13;
            case ICE_ARCH, CRYSTAL_CLUSTER -> 7;
        };
    }

    public enum Kind implements StringRepresentable {
        GLACIAL_SPIRES("glacial_spires", ForodwaithBiome.GLACIAL_EXPANSE),
        ICE_ARCH("ice_arch", ForodwaithBiome.SHATTERED_GLACIER),
        CRYSTAL_CLUSTER("crystal_cluster", ForodwaithBiome.CRYSTAL_ICE_FIELDS);

        public static final Codec<Kind> CODEC = StringRepresentable.fromEnum(Kind::values);
        private final String name;
        private final ForodwaithBiome biome;

        Kind(String name, ForodwaithBiome biome) {
            this.name = name;
            this.biome = biome;
        }

        @Override
        public String getSerializedName() {
            return name;
        }
    }

    /**
     * {@code kind}: glacial_spires (default), ice_arch or crystal_cluster.
     * {@code one_in}: probability denominator per placement attempt; 1 disables the rarity gate.
     */
    public record Config(Kind kind, int oneIn) implements FeatureConfiguration {
        public static final Codec<Config> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Kind.CODEC.optionalFieldOf("kind", Kind.GLACIAL_SPIRES).forGetter(Config::kind),
                Codec.intRange(1, 4096).optionalFieldOf("one_in", 8).forGetter(Config::oneIn)
        ).apply(instance, Config::new));
    }

    public ForodwaithIceLandmarkFeature(Codec<Config> codec) {
        super(codec);
    }

    // Absolute Y coordinates; floor is the first replaceable block above support.
    // Only the arch may raise bottom above floor. An empty column has top < bottom.
    private static final class Column {
        final int dx, dz, floor;
        int bottom, top;
        int tone; // read only by CRYSTAL_CLUSTER

        Column(int dx, int dz, int floor) {
            this.dx = dx;
            this.dz = dz;
            this.floor = floor;
            this.bottom = floor;
            this.top = floor - 1;
        }
    }

    @Override
    public boolean place(FeaturePlaceContext<Config> context) {
        WorldGenLevel level = context.level();
        RandomSource random = context.random();
        Config config = context.config();
        if (random.nextInt(config.oneIn()) != 0) return false;

        ResourceKey<Biome> biome = config.kind().biome.key();
        BlockPos origin = context.origin();
        if (!level.getBiome(level.getHeightmapPos(Heightmap.Types.WORLD_SURFACE, origin)).is(biome)) {
            return false;
        }

        // Keep a one-block margin inside the population chunk, even at maximum extent.
        ChunkPos chunk = new ChunkPos(origin);
        int cx = chunk.getMinBlockX() + 7 + random.nextInt(2);
        int cz = chunk.getMinBlockZ() + 7 + random.nextInt(2);
        Column[] columns = new Column[WIDTH * WIDTH];
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int low = Integer.MAX_VALUE;
        int high = Integer.MIN_VALUE;
        int index = 0;

        for (int dx = -RADIUS; dx <= RADIUS; dx++) {
            for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                int x = cx + dx;
                int z = cz + dz;
                if ((x >> 4) != chunk.x || (z >> 4) != chunk.z) return false;

                // WORLD_SURFACE includes fluids: never silently anchor on a submerged floor.
                int y = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
                if (y <= level.getMinBuildHeight()) return false;
                if (level.getBlockState(pos.set(x, y, z)).is(Blocks.SNOW)) y--;
                if (y <= level.getMinBuildHeight()
                        || !support(level, pos.set(x, y, z))
                        || !support(level, pos.set(x, y - 1, z))) return false;

                int floor = y + 1;
                low = Math.min(low, floor);
                high = Math.max(high, floor);
                if (high - low > maxLocalRelief(config.kind())) return false;
                columns[index++] = new Column(dx, dz, floor);
            }
        }

        if (config.kind() == Kind.ICE_ARCH) {
            arch(columns, high, random);
        } else if (config.kind() == Kind.CRYSTAL_CLUSTER) {
            crystals(columns, random);
        } else {
            spires(columns, false, random); // GLACIAL_SPIRES only; same call as before
        }

        // Check actual spire footprints, and preserve the opening between the arch buttresses.
        int ceiling = high + 2;
        for (Column c : columns) ceiling = Math.max(ceiling, c.top + 1);
        if (ceiling >= level.getMaxBuildHeight()) return false;

        for (Column c : columns) {
            if (c.top < c.bottom && config.kind() != Kind.ICE_ARCH) continue;
            for (int y = c.floor - 1; y <= ceiling; y++) {
                pos.set(cx + c.dx, y, cz + c.dz);
                if (!level.getBiome(pos).is(biome)) return false;
                if (y < c.floor) continue;
                BlockState state = level.getBlockState(pos);
                if (!(state.isAir() || state.is(Blocks.SNOW)) || !state.getFluidState().isEmpty()) {
                    return false;
                }
                if (y >= c.bottom && y <= c.top && !level.ensureCanWrite(pos)) return false;
            }
        }

        boolean placed = false;
        int band = random.nextInt(7);
        for (Column c : columns) {
            if (c.top < c.bottom) continue;
            for (int y = c.bottom; y <= c.top; y++) {
                int layer = y - low + Math.floorDiv(c.dx + c.dz, 4) + band;
                Block block = switch (config.kind()) {
                    case GLACIAL_SPIRES -> layer % 7 == 0 ? Blocks.BLUE_ICE : Blocks.PACKED_ICE;
                    case ICE_ARCH -> y == c.top || layer % 5 == 0 ? Blocks.PACKED_ICE : Blocks.BLUE_ICE;
                    case CRYSTAL_CLUSTER -> crystalBlock(c, y);
                };
                pos.set(cx + c.dx, y, cz + c.dz);
                placed |= level.setBlock(pos, block.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        }
        return placed;
    }

    private static boolean support(WorldGenLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        return state.getFluidState().isEmpty() && state.isCollisionShapeFullBlock(level, pos)
                && (state.is(Blocks.PACKED_ICE) || state.is(Blocks.BLUE_ICE) || state.is(Blocks.ICE)
                || state.is(Blocks.SNOW_BLOCK) || state.is(Blocks.CALCITE) || state.is(BlockTags.BASE_STONE_OVERWORLD)
                || state.is(BlockTags.DIRT) || state.is(Blocks.GRAVEL));
    }

    private static void spires(Column[] columns, boolean crystal, RandomSource random) {
        int height = crystal ? 11 + random.nextInt(6) : 16 + random.nextInt(8);
        int neighbors = crystal ? 6 + random.nextInt(4) : 2 + random.nextInt(3);
        double angle = random.nextDouble() * Math.PI * 2.0;
        for (int i = 0; i <= neighbors; i++) {
            double distance = i == 0 ? 0.0 : 2.8 + random.nextDouble() * 1.7;
            int px = (int) Math.round(Math.cos(angle) * distance);
            int pz = (int) Math.round(Math.sin(angle) * distance);
            int h = i == 0 ? height : 4 + random.nextInt(height - 6);
            double radius = i == 0 ? (crystal ? 2.7 : 4.0)
                    : (crystal ? 1.4 : 1.8) + random.nextDouble() * 0.8;
            double leanX = Math.cos(angle) * 0.22;
            double leanZ = Math.sin(angle) * 0.22;

            // Skewed, faceted contours; overlapping peaks merge without internal cavities.
            for (Column c : columns) {
                int x = c.dx - px;
                int z = c.dz - pz;
                int a = Math.max(Math.abs(x), Math.abs(z));
                int b = Math.min(Math.abs(x), Math.abs(z));
                double t = (a + 0.45 * b + leanX * x + leanZ * z) / radius;
                if (t >= 1.0) continue;
                double profile = crystal ? 1.0 - 0.4 * t - 0.6 * t * t : 1.0 - t;
                int rise = Math.max(1, (int) Math.round(h * profile));
                c.top = Math.max(c.top, c.floor + rise - 1);
            }
            angle += 2.4 + random.nextDouble() * 0.35;
        }
    }

    // Crystal column tones: prism faces, widened base shoulders and fallen slabs.
    private static final int BODY = 0, LIT = 1, SHADE = 2, SKIRT = 3, SKIRT_LIT = 4, SLAB = 5, SLAB_ICE = 6;
    private static final int CRYSTAL_MAX_RISE = 14;
    private static final int CRYSTAL_REACH_SQ = 38; // round footprint, radius ~6.2, never square-clipped

    private static Block crystalBlock(Column c, int y) {
        return switch (c.tone) {
            // Flat pale caps on every prism, so each inclined top reads as one facet.
            case BODY, LIT, SHADE -> y == c.top ? Blocks.PACKED_ICE
                    : c.tone == SHADE ? Blocks.BLUE_ICE
                    : c.tone == LIT && y > c.floor ? Blocks.ICE
                    : Blocks.PACKED_ICE;
            case SKIRT_LIT -> y == c.top ? Blocks.ICE : Blocks.PACKED_ICE;
            case SLAB_ICE -> Blocks.ICE;
            default -> Blocks.PACKED_ICE;
        };
    }

    private static int floorAt(Column[] columns, double x, double z) {
        int ix = Math.max(-RADIUS, Math.min(RADIUS, (int) Math.round(x)));
        int iz = Math.max(-RADIUS, Math.min(RADIUS, (int) Math.round(z)));
        return columns[(ix + RADIUS) * WIDTH + iz + RADIUS].floor;
    }

    /**
     * A broad geode-like cluster of short, angular prisms: chamfered footprints at
     * mixed orientations, inclined flat tops measured from each prism's own base,
     * low eroded shoulders that widen the foot, and a few fallen slabs around it.
     */
    private static void crystals(Column[] columns, RandomSource random) {
        // One light side per cluster (around south-east) keeps the cyan faces coherent.
        double sun = 0.8 + (random.nextDouble() - 0.5);
        double lx = Math.cos(sun);
        double lz = Math.sin(sun);
        int prisms = 5 + random.nextInt(4);
        double angle = random.nextDouble() * Math.PI * 2.0;

        for (int i = 0; i < prisms; i++) {
            double px, pz, hu, hv;
            int h;
            if (i == 0) {
                px = random.nextInt(3) - 1;
                pz = random.nextInt(3) - 1;
                hu = 1.8 + random.nextDouble() * 0.8;
                hv = 1.2 + random.nextDouble() * 0.6;
                h = 7 + random.nextInt(4);
            } else {
                double distance = 1.8 + random.nextDouble() * 1.6;
                px = Math.cos(angle) * distance;
                pz = Math.sin(angle) * distance;
                hu = 0.9 + random.nextDouble() * 0.8;
                hv = 0.6 + random.nextDouble() * 0.6;
                h = 3 + random.nextInt(5);
                angle += 1.9 + random.nextDouble() * 1.3;
            }
            double theta = random.nextDouble() * Math.PI;
            double cos = Math.cos(theta);
            double sin = Math.sin(theta);
            double tiltU = (0.6 + random.nextDouble() * 0.7) * (random.nextBoolean() ? 1 : -1);
            double tiltV = (random.nextDouble() - 0.5) * 0.8;
            double cut = 0.5 + random.nextDouble() * 0.6;
            int ref = floorAt(columns, px, pz);

            for (Column c : columns) {
                if (c.dx * c.dx + c.dz * c.dz > CRYSTAL_REACH_SQ) continue;
                double x = c.dx - px;
                double z = c.dz - pz;
                double u = x * cos + z * sin;
                double v = z * cos - x * sin;
                double au = Math.abs(u);
                double av = Math.abs(v);
                double r = Math.sqrt(x * x + z * z);
                double dot = x * lx + z * lz;

                if (au <= hu && av <= hv && au + av <= hu + hv - cut) {
                    int rise = Math.max(2, (int) Math.round(h + tiltU * u + tiltV * v));
                    int top = Math.min(ref + rise - 1, c.floor + CRYSTAL_MAX_RISE - 1);
                    if (top <= c.floor || top <= c.top) continue;
                    boolean rim = au + 1.0 > hu || av + 1.0 > hv || au + av + 1.0 > hu + hv - cut;
                    c.top = top;
                    c.tone = !rim ? BODY : dot > 0.3 * r ? LIT : dot < -0.3 * r ? SHADE : BODY;
                } else if (au <= hu + 1.2 && av <= hv + 1.2 && au + av <= hu + hv + 1.4 - cut) {
                    if (random.nextInt(5) == 0) continue;
                    int step = Math.min(3, h / 3 + (int) Math.round(tiltU * u * 0.3)) - random.nextInt(2);
                    int top = c.floor + Math.max(1, step) - 1;
                    if (top <= c.top) continue;
                    c.top = top;
                    c.tone = dot > 0.3 * r ? SKIRT_LIT : SKIRT;
                }
            }
        }

        // Broken slabs on open ground; tall ones step down at the far end.
        int slabs = 2 + random.nextInt(3);
        for (int i = 0; i < slabs; i++) {
            double a = random.nextDouble() * Math.PI * 2.0;
            double distance = 3.8 + random.nextDouble() * 2.0;
            int sx = (int) Math.round(Math.cos(a) * distance);
            int sz = (int) Math.round(Math.sin(a) * distance);
            boolean alongX = random.nextBoolean();
            int length = 2 + random.nextInt(2);
            int height = random.nextInt(4) == 0 ? 2 : 1;
            int tone = random.nextInt(3) == 0 ? SLAB_ICE : SLAB;
            for (int k = 0; k < length; k++) {
                int x = sx + (alongX ? k : 0);
                int z = sz + (alongX ? 0 : k);
                if (Math.abs(x) > RADIUS || Math.abs(z) > RADIUS || x * x + z * z > CRYSTAL_REACH_SQ) continue;
                Column c = columns[(x + RADIUS) * WIDTH + z + RADIUS];
                if (c.top >= c.bottom) continue;
                c.top = c.floor + (k == length - 1 ? 1 : height) - 1;
                c.tone = tone;
            }
        }
    }

    private static void arch(Column[] columns, int high, RandomSource random) {
        boolean alongX = random.nextBoolean();
        int bend = random.nextBoolean() ? 1 : -1;
        int crown = high + 7 + random.nextInt(4);
        int notch = random.nextInt(3) - 1;

        for (Column c : columns) {
            int u = alongX ? c.dx : c.dz;
            int v = alongX ? c.dz : c.dx;
            int span = Math.abs(u);
            int depth = Math.abs(v - bend * Math.floorDiv(u + 2, 5));

            if (span >= 4) {
                // Both broad feet follow the surveyed contour down to solid ground.
                if (depth > 3 || (depth == 3 && random.nextInt(3) == 0)) continue;
                int drop = 2 * (span - 4) + depth;
                c.top = Math.max(c.floor, crown - 1 - drop + random.nextInt(3));
            } else {
                // Erode the rim and crest, never the continuous load-bearing inner span.
                if (depth > 2 || (depth == 2 && random.nextInt(3) == 0)) continue;
                c.bottom = crown - span * span / 3;
                int thickness = 4 - depth + random.nextInt(2);
                if (Math.abs(u - notch) <= 1) thickness -= u == notch ? 2 : 1;
                c.top = c.bottom + Math.max(2, thickness) - 1;
            }
        }
    }
}
