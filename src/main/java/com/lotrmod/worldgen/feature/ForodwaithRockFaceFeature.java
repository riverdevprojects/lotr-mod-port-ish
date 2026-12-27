package com.lotrmod.worldgen.feature;

import com.lotrmod.worldgen.forodwaith.ForodwaithBiome;
import com.mojang.serialization.Codec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;

/**
 * {@code lotrmod:forodwaith_rock_faces}: natural rock faces for Forodwaith's slopes
 * (December 2026 detail pass). Runs first of all features ({@code raw_generation}), once
 * per chunk, with no placement modifiers.
 *
 * <p>Why: vanilla's {@code minecraft:steep} surface condition only sees rises of four or
 * more over two blocks facing south or west, so a 45-degree slope or a face looking the other
 * way got the flat-ground top block over the surface rule's dirt, and every one-block step
 * of a cliff showed a top block and a dirt block in turn: the regular checkerboard of single
 * blocks on the Icefang Mountains', Frozen Fjords' and Withered North's faces.
 *
 * <p>What: for every column of the current chunk whose surface lies in a rocky Forodwaith
 * biome and stands two or more blocks above its lowest cardinal neighbour (so the column
 * shows a face), every natural block from the top down to just above that neighbour is
 * re-laid as the biome's rock: gently tilted strata (a band pattern per biome, warped by a
 * slow wave and a little value noise, so the lines wander as bedding does), and on the
 * Icefang Mountains and Frozen Fjords coherent columns of packed ice with blue-ice cores,
 * one to three blocks wide, running down the face from the ledge and ending raggedly part
 * way down, like frozen falls and icicle curtains. On the Frostbitten Highlands low ledges
 * keep broken snow on their tops. The freeze later lays its snow on every ledge top, so the
 * faces read gray with white ledges.
 *
 * <p>Everything is a function of world x/y/z and the seed, slopes are read from the
 * world-generation heightmaps (the terrain before features; neighbours across a chunk
 * border are read, never written), and only blocks inside the current chunk are replaced,
 * natural ground for natural rock, so it is seamless across chunk borders and the same
 * whichever chunk generates first. Work is bounded: 256 columns, at most 64 blocks each.
 * The Whiteout Plains (kept white) and the ice biomes are left alone.
 *
 * <pre>{"type": "lotrmod:forodwaith_rock_faces", "config": {}}</pre>
 */
public final class ForodwaithRockFaceFeature extends Feature<NoneFeatureConfiguration> {
    private static final long SALT = 0x1F83D9ABFB41BD6BL;
    private static final int MAX_FACE = 64;

    private record Face(BlockState[] strata, boolean ice, double veinChance, boolean brokenSnow) {}

    private static BlockState b(Block block) {
        return block.defaultBlockState();
    }

    private static final BlockState STONE = b(Blocks.STONE), ANDESITE = b(Blocks.ANDESITE), TUFF = b(Blocks.TUFF),
            CALCITE = b(Blocks.CALCITE), DEEPSLATE = b(Blocks.DEEPSLATE), COBBLED_DEEPSLATE = b(Blocks.COBBLED_DEEPSLATE),
            BASALT = b(Blocks.SMOOTH_BASALT);

    private static final Face ICEFANG = new Face(new BlockState[]{STONE, STONE, STONE, ANDESITE, ANDESITE, STONE,
            STONE, TUFF, STONE, STONE, CALCITE}, true, 0.70, false);
    private static final Face FJORDS = new Face(new BlockState[]{STONE, STONE, ANDESITE, STONE, DEEPSLATE, STONE,
            STONE, ANDESITE, ANDESITE, STONE, CALCITE}, true, 0.74, false);
    private static final Face HIGHLANDS = new Face(new BlockState[]{STONE, ANDESITE, STONE, STONE, ANDESITE,
            ANDESITE, STONE, TUFF, STONE}, false, 0, true);
    private static final Face WITHERED = new Face(new BlockState[]{TUFF, TUFF, STONE, TUFF, DEEPSLATE, TUFF,
            ANDESITE}, false, 0, false);
    private static final Face FORGOTTEN = new Face(new BlockState[]{STONE, STONE, ANDESITE, STONE, STONE, CALCITE,
            ANDESITE}, false, 0, false);
    private static final Face AURORA = new Face(new BlockState[]{STONE, ANDESITE, STONE, STONE, TUFF, ANDESITE},
            false, 0, false);
    private static final Face TAIGA = new Face(new BlockState[]{STONE, STONE, ANDESITE, STONE, TUFF}, false, 0, false);
    private static final Face TUNDRA = new Face(new BlockState[]{STONE, ANDESITE, STONE, STONE}, false, 0, false);
    private static final Face BARRENS = new Face(new BlockState[]{DEEPSLATE, COBBLED_DEEPSLATE, DEEPSLATE, TUFF,
            DEEPSLATE, STONE}, false, 0, false);
    private static final Face PALE = new Face(new BlockState[]{ANDESITE, ANDESITE, TUFF, STONE, ANDESITE, DEEPSLATE},
            false, 0, false);
    /** Strata unused: Frostfire faces take {@link ForodwaithTerracePoolFeature#sinter} instead (see place). */
    private static final Face FROSTFIRE = new Face(new BlockState[]{TUFF, BASALT, CALCITE, TUFF, TUFF, CALCITE},
            false, 0, false);

    private static Face face(ForodwaithBiome biome) {
        if (biome == null) return null;
        return switch (biome) {
            case ICEFANG_MOUNTAINS -> ICEFANG;
            case FROZEN_FJORDS -> FJORDS;
            case FROSTBITTEN_HIGHLANDS -> HIGHLANDS;
            case WITHERED_NORTH -> WITHERED;
            case FORGOTTEN_ICEFIELDS -> FORGOTTEN;
            case AURORA_FIELDS -> AURORA;
            case NORTHERN_TAIGA -> TAIGA;
            case FROZEN_TUNDRA -> TUNDRA;
            case PERMAFROST_BARRENS -> BARRENS;
            case PALE_WASTES -> PALE;
            case FROSTFIRE_BASIN -> FROSTFIRE;
            default -> null; // Whiteout Plains and the ice landscapes keep their own surfaces
        };
    }

    public ForodwaithRockFaceFeature(Codec<NoneFeatureConfiguration> codec) {
        super(codec);
    }

    @Override
    public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> context) {
        WorldGenLevel level = context.level();
        ChunkPos chunk = new ChunkPos(context.origin());
        long seed = level.getSeed() ^ SALT;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        boolean changed = false;

        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                int x = chunk.getMinBlockX() + dx;
                int z = chunk.getMinBlockZ() + dz;
                int y = height(level, x, z);
                if (y - 2 <= level.getMinBuildHeight() || y + 1 >= level.getMaxBuildHeight()) continue;
                Face face = face(ForodwaithBiome.of(level.getBiome(pos.set(x, y + 1, z))));
                if (face == null) continue;

                int low = Integer.MAX_VALUE;
                for (Direction d : Direction.Plane.HORIZONTAL) {
                    low = Math.min(low, height(level, x + d.getStepX(), z + d.getStepZ()));
                }
                int drop = y - low;
                if (drop < 2) continue;

                boolean vein = face.ice() && vein(seed, x, z, face.veinChance());
                boolean core = vein;
                if (vein) {
                    for (Direction d : Direction.Plane.HORIZONTAL) {
                        core &= vein(seed, x + d.getStepX(), z + d.getStepZ(), face.veinChance());
                    }
                }
                // A curtain runs down from the ledge and ends raggedly part way down the face
                int veinEnd = y - (int) Math.round(drop * (0.45 + 0.55 * ForodwaithDetail.value(seed + 2, x, z, 2.5)));
                boolean snowLedge = face.brokenSnow() && drop <= 3
                        && ForodwaithDetail.value(seed + 5, x, z, 5) > 0.5;

                int bottom = Math.max(low + 1, y - MAX_FACE);
                for (int yy = y; yy >= bottom; yy--) {
                    pos.set(x, yy, z);
                    BlockState there = level.getBlockState(pos);
                    if (!reskinnable(there)) continue;
                    BlockState out;
                    if (yy == y && snowLedge) {
                        out = b(Blocks.SNOW_BLOCK);
                    } else if (vein && yy > veinEnd) {
                        out = core ? b(Blocks.BLUE_ICE) : b(Blocks.PACKED_ICE);
                    } else if (face == FROSTFIRE) {
                        // Level mineral bands (calcite, white, yellow, orange terracotta), the same rings
                        // the basin's ground detail lays on its smaller steps
                        out = ForodwaithTerracePoolFeature.sinter(level.getSeed(), x, yy, z);
                    } else {
                        out = stratum(face, seed, x, yy, z);
                    }
                    if (out != there) {
                        level.setBlock(pos, out, Block.UPDATE_CLIENTS);
                        changed = true;
                    }
                }
            }
        }
        return changed;
    }

    /** Solid ground height from the terrain as generated, before any feature. */
    private static int height(WorldGenLevel level, int x, int z) {
        return level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z) - 1;
    }

    private static boolean vein(long seed, int x, int z, double chance) {
        return ForodwaithDetail.value(seed + 1, x, z, 4.5) > chance
                && ForodwaithDetail.value(seed + 3, x, z, 19) > 0.42;
    }

    private static BlockState stratum(Face face, long seed, int x, int y, int z) {
        double tilt = 0.07 * x - 0.05 * z + 2.2 * Math.sin(x * 0.043 + z * 0.029)
                + 1.4 * (ForodwaithDetail.value(seed + 4, x, z, 6) - 0.5);
        BlockState[] strata = face.strata();
        return strata[Math.floorMod(Mth.floor(y + tilt), strata.length)];
    }

    /** Natural surface and subsurface the faces may be re-laid over; ores, fluids and anything placed are left. */
    private static boolean reskinnable(BlockState s) {
        return s.is(Blocks.SNOW_BLOCK) || s.is(Blocks.DIRT) || s.is(Blocks.COARSE_DIRT) || s.is(Blocks.PODZOL)
                || s.is(Blocks.GRASS_BLOCK) || s.is(Blocks.GRAVEL) || s.is(Blocks.PACKED_ICE) || s.is(Blocks.BLUE_ICE)
                || s.is(Blocks.STONE) || s.is(Blocks.ANDESITE) || s.is(Blocks.DIORITE) || s.is(Blocks.GRANITE)
                || s.is(Blocks.TUFF) || s.is(Blocks.CALCITE) || s.is(Blocks.DEEPSLATE) || s.is(Blocks.COBBLED_DEEPSLATE)
                || s.is(Blocks.LIGHT_GRAY_TERRACOTTA) || s.is(Blocks.SMOOTH_BASALT) || s.is(Blocks.CRACKED_STONE_BRICKS);
    }
}
