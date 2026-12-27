package com.lotrmod.worldgen.feature;

import com.lotrmod.worldgen.forodwaith.ForodwaithBiome;
import com.mojang.serialization.Codec;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;

/**
 * {@code lotrmod:forodwaith_crevasses}: the Shattered Glacier's breakage, at the scale a
 * player walks past (December 2026 detail pass). It doesn't raise anything; it cuts into the
 * ice that is already there.
 *
 * <ul>
 *   <li><b>Crevasses</b> (three chunks in five): a jagged, zig-zagging cleft 10 to 15 long,
 *       up to three wide and six to ten deep in its middle, closing to a crack at each end.
 *       Its walls are re-skinned in blue ice with packed ice and clear ice, under an
 *       unbroken lip of the surface's snow. One wall keeps a broken shelf two or three
 *       blocks above the floor, the floor is packed snow with a fallen block or two
 *       wedged in it, and two crevasses in three are spanned by a snow bridge: a natural
 *       ice arch, thicker at its springing than at its crown, with an icicle under it.</li>
 *   <li><b>Broken shelves</b>: where the glacier steps down three or more blocks, the lip is
 *       broken back a block or two in places, with the broken pieces lying at the foot
 *       of the step.</li>
 * </ul>
 *
 * <p><b>Safety.</b> Everything stays inside the current chunk. A cut is only made through
 * snow and glacier ice of this biome with open sky above it and no taller work (an ice arch's
 * leg) beside it, and a crevasse is dropped whole if any column under it is unsuitable
 * or the ground under it rises or falls more than three blocks. It runs before the freeze,
 * which then lays snow on its floor and its lips. Placement {@code []}: once per chunk.
 */
public final class ForodwaithCrevasseFeature extends Feature<NoneFeatureConfiguration> {
    private static final int NONE = Integer.MIN_VALUE;
    private static final int OVERHEAD = 20;

    public ForodwaithCrevasseFeature(Codec<NoneFeatureConfiguration> codec) {
        super(codec);
    }

    @Override
    public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> context) {
        WorldGenLevel level = context.level();
        RandomSource r = context.random();
        ChunkPos chunk = new ChunkPos(context.origin());
        if (ForodwaithDetail.hasStructure(level, chunk.x, chunk.z)) return false;
        Cut cut = new Cut(level, chunk, r);
        boolean any = false;
        if (r.nextInt(5) < 3) any = cut.crevasse();
        any |= cut.lips();
        return any;
    }

    private static final class Cut {
        final WorldGenLevel level;
        final RandomSource r;
        final int minX, minZ;
        final long seed;
        final ResourceKey<Biome> biome = ForodwaithBiome.SHATTERED_GLACIER.key();
        final int[] tops = new int[256];
        final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        Cut(WorldGenLevel level, ChunkPos chunk, RandomSource r) {
            this.level = level;
            this.r = r;
            this.minX = chunk.getMinBlockX();
            this.minZ = chunk.getMinBlockZ();
            this.seed = ForodwaithDetail.hash(level.getSeed() ^ 0x5851F42D4C957F2DL, chunk.x, chunk.z);
            for (int i = 0; i < 256; i++) tops[i] = survey(minX + (i >> 4), minZ + (i & 15));
        }

        private int survey(int x, int z) {
            int g = ForodwaithDetail.top(level, x, z);
            if (g <= level.getMinBuildHeight() + 14 || g + OVERHEAD >= level.getMaxBuildHeight()) return NONE;
            BlockState s = level.getBlockState(pos.set(x, g, z));
            if (!(s.is(Blocks.SNOW_BLOCK) || s.is(Blocks.PACKED_ICE) || s.is(Blocks.BLUE_ICE))) return NONE;
            if (!level.getBiome(pos.set(x, g + 1, z)).is(biome)) return NONE;
            for (int y = g + 1; y <= g + OVERHEAD; y++) {
                if (!ForodwaithDetail.free(level.getBlockState(pos.set(x, y, z)))) return NONE;
            }
            return g;
        }

        int top(int lx, int lz) {
            if (lx < 0 || lx > 15 || lz < 0 || lz > 15) return NONE;
            return tops[lx << 4 | lz];
        }

        /** No column within two blocks stands more than four above {@code g}: nothing tall (an arch's leg) is beside it. */
        boolean clearOfTall(int lx, int lz, int g) {
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    int t = top(lx + dx, lz + dz);
                    if (t != NONE && t > g + 4) return false;
                    if (t == NONE && lx + dx >= 0 && lx + dx <= 15 && lz + dz >= 0 && lz + dz <= 15) {
                        // An unsuitable column inside the chunk: only a problem if something stands on it
                        int raw = ForodwaithDetail.top(level, minX + lx + dx, minZ + lz + dz);
                        if (raw > g + 4) return false;
                    }
                }
            }
            return true;
        }

        double roll(int x, int y, int z, int salt) {
            return ForodwaithDetail.unit(ForodwaithDetail.hash(seed + salt * 0x9E3779B97F4A7C15L, x, y, z));
        }

        void set(int x, int y, int z, BlockState state) {
            pos.set(x, y, z);
            if (level.ensureCanWrite(pos)) level.setBlock(pos, state, Block.UPDATE_CLIENTS);
        }

        BlockState wallSkin(int x, int y, int z, boolean nearLip) {
            double q = roll(x, y, z, 1);
            if (nearLip) return (q < 0.6 ? Blocks.PACKED_ICE : Blocks.BLUE_ICE).defaultBlockState();
            return (q < 0.62 ? Blocks.BLUE_ICE : q < 0.88 ? Blocks.PACKED_ICE : Blocks.ICE).defaultBlockState();
        }

        // ── crevasse ────────────────────────────────────────────────────

        boolean crevasse() {
            double angle = r.nextDouble() * Math.PI;
            double ax = Math.cos(angle), az = Math.sin(angle);
            double cx = minX + 5.0 + r.nextDouble() * 6.0, cz = minZ + 5.0 + r.nextDouble() * 6.0;
            double length = 5.0 + r.nextDouble() * 2.5;
            int deepest = 6 + r.nextInt(5);
            double ph1 = r.nextDouble() * Math.PI * 2.0, ph2 = r.nextDouble() * Math.PI * 2.0;
            boolean bridge = r.nextInt(3) > 0;
            double bridgeT = (r.nextDouble() - 0.5) * length;
            int ledgeSide = r.nextBoolean() ? 1 : -1;

            int ref = top((int) cx - minX, (int) cz - minZ);
            if (ref == NONE) return false;
            int[] depth = new int[256];
            int[] keep = new int[256];
            int cells = 0;
            for (int lx = 1; lx <= 14; lx++) {
                for (int lz = 1; lz <= 14; lz++) {
                    double dx = minX + lx + 0.5 - cx, dz = minZ + lz + 0.5 - cz;
                    double t = dx * ax + dz * az, s = -dx * az + dz * ax;
                    if (Math.abs(t) > length) continue;
                    double f = 1.0 - (t / length) * (t / length);
                    double s0 = 0.7 * Math.sin(t * 0.65 + ph1) + 0.35 * Math.sin(t * 1.7 + ph2);
                    double hw = 0.35 + 1.15 * f;
                    double off = s - s0;
                    if (Math.abs(off) > hw) continue;
                    int g = top(lx, lz);
                    if (g == NONE || Math.abs(g - ref) > 3 || !clearOfTall(lx, lz, g)) return false;
                    int x = minX + lx, z = minZ + lz;
                    int d = (int) Math.round(2 + (deepest - 2) * Math.sqrt(f)) - (roll(x, 0, z, 2) < 0.3 ? 1 : 0);
                    // The broken shelf down one wall
                    if (hw > 0.9 && off * ledgeSide > hw - 0.9) d = Math.max(2, d - 2 - (roll(x, 1, z, 3) < 0.5 ? 1 : 0));
                    d = Math.max(1, d);
                    int k = 0;
                    if (bridge && Math.abs(t - bridgeT) < 1.1) {
                        k = Math.abs(off) > hw * 0.45 ? 2 : 1;
                        if (d - k < 2) k = 0;
                    }
                    // Everything cut and the floor under it must be glacier snow and ice
                    for (int y = g - d; y <= g; y++) {
                        BlockState s2 = level.getBlockState(pos.set(x, y, z));
                        if (!ForodwaithDetail.natural(s2) || !s2.getFluidState().isEmpty()) return false;
                    }
                    depth[lx << 4 | lz] = d;
                    keep[lx << 4 | lz] = k;
                    cells++;
                }
            }
            if (cells < 8) return false;

            // Cut, floor and bridge
            for (int i = 0; i < 256; i++) {
                int d = depth[i];
                if (d == 0) continue;
                int x = minX + (i >> 4), z = minZ + (i & 15), g = tops[i], k = keep[i];
                for (int y = g - d + 1; y <= g - k; y++) set(x, y, z, Blocks.AIR.defaultBlockState());
                if (k == 0 && level.getBlockState(pos.set(x, g + 1, z)).is(Blocks.SNOW)) {
                    set(x, g + 1, z, Blocks.AIR.defaultBlockState());
                }
                if (k == 2) set(x, g - 1, z, Blocks.PACKED_ICE.defaultBlockState());
                if (k > 0 && d - k >= 4 && roll(x, 4, z, 4) < 0.4) set(x, g - k, z, Blocks.ICE.defaultBlockState());
                set(x, g - d, z, (roll(x, 5, z, 5) < 0.65 ? Blocks.SNOW_BLOCK : Blocks.PACKED_ICE).defaultBlockState());
            }
            // Walls: the faces left standing beside the cut, and the faces of the shelf
            int[][] sides = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            for (int i = 0; i < 256; i++) {
                int d = depth[i];
                if (d == 0) continue;
                int lx = i >> 4, lz = i & 15, g = tops[i];
                int floorY = g - d + 1;
                for (int[] side : sides) {
                    int jx = lx + side[0], jz = lz + side[1];
                    int j = jx << 4 | jz;
                    int x = minX + jx, z = minZ + jz;
                    int tj = top(jx, jz);
                    if (tj == NONE) continue;
                    if (depth[j] == 0) {
                        for (int y = floorY; y < tj; y++) {
                            BlockState s = level.getBlockState(pos.set(x, y, z));
                            if (!ForodwaithDetail.natural(s)) continue;
                            set(x, y, z, wallSkin(x, y, z, y >= tj - 1));
                        }
                    } else {
                        int shelfFloor = tj - depth[j];
                        for (int y = floorY; y < shelfFloor; y++) {
                            BlockState s = level.getBlockState(pos.set(x, y, z));
                            if (!ForodwaithDetail.natural(s)) continue;
                            set(x, y, z, wallSkin(x, y, z, false));
                        }
                    }
                }
            }
            // A fallen block or two wedged on the floor
            int chocks = 1 + r.nextInt(2);
            for (int n = 0, tries = 0; n < chocks && tries < 12; tries++) {
                int i = r.nextInt(256);
                if (depth[i] < 4 || keep[i] > 0) continue;
                int x = minX + (i >> 4), z = minZ + (i & 15);
                set(x, tops[i] - depth[i] + 1, z, (r.nextBoolean() ? Blocks.BLUE_ICE : Blocks.PACKED_ICE).defaultBlockState());
                n++;
            }
            // Columns cut or skinned are done with
            for (int i = 0; i < 256; i++) {
                if (depth[i] == 0) continue;
                tops[i] = NONE;
                int lx = i >> 4, lz = i & 15;
                for (int[] side : sides) {
                    int jx = lx + side[0], jz = lz + side[1];
                    if (jx >= 0 && jx <= 15 && jz >= 0 && jz <= 15) tops[jx << 4 | jz] = NONE;
                }
            }
            return true;
        }

        // ── broken shelf lips ───────────────────────────────────────────

        boolean lips() {
            boolean any = false;
            for (int lx = 0; lx < 16; lx++) {
                for (int lz = 0; lz < 16; lz++) {
                    int g = tops[lx << 4 | lz];
                    if (g == NONE) continue;
                    int low = Integer.MAX_VALUE, lowX = 0, lowZ = 0;
                    int[][] sides = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
                    for (int[] side : sides) {
                        int t = top(lx + side[0], lz + side[1]);
                        if (t != NONE && t < low) {
                            low = t;
                            lowX = lx + side[0];
                            lowZ = lz + side[1];
                        }
                    }
                    if (low == Integer.MAX_VALUE || g - low < 3) continue;
                    int x = minX + lx, z = minZ + lz;
                    double n = ForodwaithDetail.value(seed + 7, x, z, 3.0);
                    if (n < 0.58) continue;
                    // A solid step, not a thin arch, with nothing tall beside it
                    boolean solid = true;
                    for (int y = g - 3; y < g; y++) {
                        if (!ForodwaithDetail.natural(level.getBlockState(pos.set(x, y, z)))) solid = false;
                    }
                    if (!solid || !clearOfTall(lx, lz, g)) continue;
                    int bite = n > 0.72 && g - 1 - low >= 3 ? 2 : 1;
                    if (level.getBlockState(pos.set(x, g + 1, z)).is(Blocks.SNOW)) set(x, g + 1, z, Blocks.AIR.defaultBlockState());
                    for (int y = g - bite + 1; y <= g; y++) set(x, y, z, Blocks.AIR.defaultBlockState());
                    tops[lx << 4 | lz] = NONE;
                    any = true;
                    // The broken piece at the foot of the step
                    if (roll(x, 0, z, 8) < 0.45) {
                        int fx = minX + lowX, fz = minZ + lowZ;
                        BlockState above = level.getBlockState(pos.set(fx, low + 1, fz));
                        if (ForodwaithDetail.free(above) && tops[lowX << 4 | lowZ] != NONE) {
                            double q = roll(fx, low, fz, 9);
                            set(fx, low + 1, fz, (q < 0.45 ? Blocks.PACKED_ICE : q < 0.75 ? Blocks.SNOW_BLOCK
                                    : Blocks.BLUE_ICE).defaultBlockState());
                            tops[lowX << 4 | lowZ] = NONE;
                        }
                    }
                }
            }
            return any;
        }
    }
}
