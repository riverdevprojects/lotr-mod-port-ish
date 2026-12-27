package com.lotrmod.worldgen.feature;

import com.lotrmod.worldgen.forodwaith.ForodwaithBiome;
import com.mojang.serialization.Codec;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.Mth;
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
 * {@code lotrmod:forodwaith_crystal_field}: dense clusters of ice crystals for the Crystal
 * Ice Fields (December 2026 detail pass), between the older broad prism clusters.
 *
 * <p>Each cluster, about eleven blocks across, fans out from a heart: three to six tall
 * shards 5 to 13 blocks high, the biggest on a 2x2 foot that narrows to one block, each
 * leaning outward and kinking as it rises (every kink bridged face to face); round them
 * six to fourteen small sprouts one to three high. Shards are packed ice with a blue-ice
 * streak up one side and clear-ice panes, every tip clear ice with a light-blue glass
 * highlight under it; about one cluster in three has a glowing shard, a sea lantern
 * set into its foot behind clear ice. The tops are never a block snow can settle on, so
 * the crystals look the same whichever chunk froze first.
 *
 * <p>Each shard is planned and checked on its own (Crystal Ice Fields in every column,
 * natural ground under its foot, every block free) and placed whole or not at all, so
 * a cluster may be thinner but never holds a cut-off shard. Every block lies within
 * {@value #REACH} blocks of a centre inside the current chunk. Work per chunk is a single
 * cluster of at most twenty small objects.
 *
 * <pre>{"type": "lotrmod:forodwaith_crystal_field", "config": {}}</pre>
 */
public final class ForodwaithCrystalFieldFeature extends Feature<NoneFeatureConfiguration> {
    private static final int REACH = 8;

    public ForodwaithCrystalFieldFeature(Codec<NoneFeatureConfiguration> codec) {
        super(codec);
    }

    @Override
    public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> context) {
        WorldGenLevel level = context.level();
        RandomSource r = context.random();
        ChunkPos chunk = new ChunkPos(context.origin());
        int cx = chunk.getMinBlockX() + 5 + r.nextInt(6);
        int cz = chunk.getMinBlockZ() + 5 + r.nextInt(6);
        ResourceKey<Biome> biome = ForodwaithBiome.CRYSTAL_ICE_FIELDS.key();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        if (!level.getBiome(pos.set(cx, ForodwaithDetail.top(level, cx, cz) + 1, cz)).is(biome)) return false;
        if (ForodwaithDetail.hasStructure(level, chunk.x, chunk.z)) return false;

        boolean placed = false;
        boolean glow = r.nextInt(3) == 0;
        int tall = 3 + r.nextInt(4);
        double a = r.nextDouble() * Math.PI * 2.0;
        for (int i = 0; i < tall; i++) {
            a += Math.PI * 2.0 / tall + (r.nextDouble() - 0.5) * 0.8;
            double d = i == 0 ? 0.0 : 1.2 + r.nextDouble() * 2.2;
            int bx = cx + (int) Math.round(Math.cos(a) * d);
            int bz = cz + (int) Math.round(Math.sin(a) * d);
            int h = i == 0 ? 9 + r.nextInt(5) : 5 + r.nextInt(6);
            boolean thick = i == 0 || (h >= 8 && r.nextBoolean());
            // Lean outward from the heart, a little more the further out
            double lean = i == 0 ? 0.08 : 0.14 + r.nextDouble() * 0.16;
            Shard s = new Shard(level, biome, cx, cz);
            if (s.build(bx, bz, h, thick, Math.cos(a) * lean, Math.sin(a) * lean, glow && i == 0, r)) {
                placed |= s.write();
            }
        }
        int sprouts = 6 + r.nextInt(9);
        for (int i = 0; i < sprouts; i++) {
            double sa = r.nextDouble() * Math.PI * 2.0;
            double d = 2.0 + r.nextDouble() * 3.8;
            int bx = cx + (int) Math.round(Math.cos(sa) * d);
            int bz = cz + (int) Math.round(Math.sin(sa) * d);
            Shard s = new Shard(level, biome, cx, cz);
            double lean = r.nextDouble() * 0.2;
            if (s.build(bx, bz, 1 + r.nextInt(3), false, Math.cos(sa) * lean, Math.sin(sa) * lean, false, r)) {
                placed |= s.write();
            }
        }
        return placed;
    }

    /** One shard, planned block by block and written only if every block fits. */
    private static final class Shard {
        final WorldGenLevel level;
        final ResourceKey<Biome> biome;
        final int cx, cz;
        final Long2ObjectLinkedOpenHashMap<BlockState> blocks = new Long2ObjectLinkedOpenHashMap<>();
        final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        Shard(WorldGenLevel level, ResourceKey<Biome> biome, int cx, int cz) {
            this.level = level;
            this.biome = biome;
            this.cx = cx;
            this.cz = cz;
        }

        boolean build(int bx, int bz, int h, boolean thick, double leanX, double leanZ, boolean glow, RandomSource r) {
            int g = ForodwaithDetail.top(level, bx, bz);
            if (!ground(bx, g, bz)) return false;
            int foot = thick ? 2 : 1;
            // Every foot column on natural ground within a block of the shard's own, filled up to it
            for (int i = 0; i < foot; i++) {
                for (int j = 0; j < foot; j++) {
                    int x = bx + i, z = bz + j;
                    int gg = ForodwaithDetail.top(level, x, z);
                    if (Math.abs(gg - g) > 1 || !ground(x, gg, z)) return false;
                    for (int y = gg + 1; y <= g; y++) {
                        if (!add(x, y, z, Blocks.PACKED_ICE.defaultBlockState())) return false;
                    }
                }
            }
            boolean highlight = h >= 3 || r.nextInt(3) == 0;
            int thickTo = thick ? Math.max(2, (int) (h * 0.45)) : 0;
            double fx = bx + (thick ? 1.0 : 0.5), fz = bz + (thick ? 1.0 : 0.5);
            int px = Integer.MIN_VALUE, pz = 0;
            for (int dy = 0; dy < h; dy++) {
                int y = g + 1 + dy;
                boolean tip = dy == h - 1;
                boolean underTip = dy == h - 2 && highlight;
                if (dy < thickTo) {
                    int x0 = Mth.floor(fx - 0.5), z0 = Mth.floor(fz - 0.5);
                    for (int i = 0; i < 2; i++) {
                        for (int j = 0; j < 2; j++) {
                            BlockState s = glow && dy == 0 && i == 0 && j == 0 ? Blocks.SEA_LANTERN.defaultBlockState()
                                    : glow && dy <= 1 ? Blocks.ICE.defaultBlockState()
                                    // No blue ice on the foot's top course: snow could settle on it
                                    : body(x0 + i, y, z0 + j, i == 0 && j == 1 && dy < thickTo - 1);
                            if (!add(x0 + i, y, z0 + j, s)) return false;
                        }
                    }
                    px = Mth.floor(fx);
                    pz = Mth.floor(fz);
                } else {
                    int nx = Mth.floor(fx), nz = Mth.floor(fz);
                    if (px != Integer.MIN_VALUE && (nx != px || nz != pz)) {
                        // A kink: carry the last column up a block and bridge a diagonal step
                        if (!add(px, y, pz, body(px, y, pz, false))) return false;
                        if (nx != px && nz != pz && !add(nx, y, pz, body(nx, y, pz, false))) return false;
                    }
                    BlockState s = tip ? Blocks.ICE.defaultBlockState()
                            : underTip ? Blocks.LIGHT_BLUE_STAINED_GLASS.defaultBlockState()
                            : body(nx, y, nz, true);
                    if (!add(nx, y, nz, s)) return false;
                    px = nx;
                    pz = nz;
                }
                fx += leanX;
                fz += leanZ;
            }
            return true;
        }

        /** The shard's body: packed ice, a blue-ice streak up one side, here and there a clear pane. */
        private BlockState body(int x, int y, int z, boolean streak) {
            double u = ForodwaithDetail.unit(ForodwaithDetail.hash(0x7F4A7C159E3779B9L, x, y, z));
            if (streak && Math.floorMod(y, 3) != 0) return Blocks.BLUE_ICE.defaultBlockState();
            return (u < 0.18 ? Blocks.ICE : Blocks.PACKED_ICE).defaultBlockState();
        }

        private boolean ground(int x, int g, int z) {
            BlockState s = level.getBlockState(pos.set(x, g, z));
            if (!ForodwaithDetail.natural(s) && !s.is(Blocks.ICE)) return false;
            return level.getBlockState(pos.set(x, g + 1, z)).getFluidState().isEmpty();
        }

        boolean add(int x, int y, int z, BlockState state) {
            long key = BlockPos.asLong(x, y, z);
            if (Math.abs(x - cx) > REACH || Math.abs(z - cz) > REACH) return false;
            if (y <= level.getMinBuildHeight() || y >= level.getMaxBuildHeight()) return false;
            pos.set(x, y, z);
            if (!blocks.containsKey(key)) {
                if (!ForodwaithDetail.free(level.getBlockState(pos)) || !level.ensureCanWrite(pos)) return false;
                if (!level.getBiome(pos).is(biome)) return false;
            }
            blocks.put(key, state);
            return true;
        }

        boolean write() {
            BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
            for (Long2ObjectMap.Entry<BlockState> e : blocks.long2ObjectEntrySet()) {
                long key = e.getLongKey();
                at.set(BlockPos.getX(key), BlockPos.getY(key), BlockPos.getZ(key));
                level.setBlock(at, e.getValue(), Block.UPDATE_CLIENTS);
            }
            return !blocks.isEmpty();
        }
    }
}
