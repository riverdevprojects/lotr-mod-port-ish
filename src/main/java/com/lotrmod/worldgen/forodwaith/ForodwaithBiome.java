package com.lotrmod.worldgen.forodwaith;

import com.lotrmod.LOTRMod;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.biome.Biome;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * The fifteen landscapes of Forodwaith, one biome each, in the order of the
 * concept sheet (four rows of four, the Frosthaunted Forest's slot cut). Every id is {@code lotrmod:forodwaith_}
 * plus the constant's name lowercased, e.g. {@code lotrmod:forodwaith_frozen_tundra},
 * with a matching {@code data/lotrmod/worldgen/biome/<path>.json}.
 *
 * <p>Where each one lies is {@link ForodwaithGeography}'s business, how the
 * ground is shaped {@link ForodwaithTerrain}'s, and what it is finished with
 * {@link ForodwaithSurface}'s and the biome JSON's. The plain
 * {@code lotrmod:forodwaith} biome stays registered as the region's fallback.
 */
public enum ForodwaithBiome {
    //                      row col  sheet name
    FROZEN_TUNDRA          (1, 1, "Frozen Tundra"),
    NORTHERN_TAIGA         (1, 2, "Northern Taiga"),
    FROSTBITTEN_HIGHLANDS  (1, 3, "Frostbitten Highlands"),
    WHITEOUT_PLAINS        (1, 4, "Whiteout Plains"),
    PERMAFROST_BARRENS     (2, 1, "Permafrost Barrens"),
    GLACIAL_EXPANSE        (2, 2, "Glacial Expanse"),
    ICEFANG_MOUNTAINS      (2, 3, "Icefang Mountains"),
    SHATTERED_GLACIER      (2, 4, "Shattered Glacier"),
    FROZEN_FJORDS          (3, 1, "Frozen Fjords"),
    CRYSTAL_ICE_FIELDS     (3, 2, "Crystal Ice Fields"),
    WITHERED_NORTH         (3, 3, "The Withered North"),
    // (3, 4) was the Frosthaunted Forest, cut after playtest; its ground is Northern Taiga now.
    FORGOTTEN_ICEFIELDS    (4, 1, "Forgotten Icefields"),
    PALE_WASTES            (4, 2, "The Pale Wastes"),
    FROSTFIRE_BASIN        (4, 3, "Frostfire Basin"),
    AURORA_FIELDS          (4, 4, "Aurora Fields");

    /** Every Forodwaith biome id starts with this, after the namespace. */
    public static final String PREFIX = "forodwaith_";
    public static final int COUNT = values().length;
    private static final ForodwaithBiome[] VALUES = values();
    private static final Map<String, ForodwaithBiome> BY_PATH = new HashMap<>();

    static {
        for (ForodwaithBiome biome : VALUES) BY_PATH.put(biome.path, biome);
    }

    private final int row;
    private final int column;
    private final String displayName;
    private final String path;

    ForodwaithBiome(int row, int column, String displayName) {
        this.row = row;
        this.column = column;
        this.displayName = displayName;
        this.path = PREFIX + name().toLowerCase(Locale.ROOT);
    }

    /** Row and column of this landscape on the concept sheet, from 1. */
    public int row() {
        return row;
    }

    public int column() {
        return column;
    }

    public String displayName() {
        return displayName;
    }

    /** Path of the biome id, e.g. {@code forodwaith_frozen_tundra}. */
    public String path() {
        return path;
    }

    /** The name without the prefix, e.g. {@code frozen_tundra}, as commands take it. */
    public String shortName() {
        return path.substring(PREFIX.length());
    }

    public ResourceLocation id() {
        return ResourceLocation.fromNamespaceAndPath(LOTRMod.MODID, path);
    }

    public ResourceKey<Biome> key() {
        return ResourceKey.create(Registries.BIOME, id());
    }

    public static ForodwaithBiome byOrdinal(int ordinal) {
        return VALUES[ordinal];
    }

    /** The landscape with this id path, or null if it isn't one of Forodwaith's. */
    public static ForodwaithBiome byPath(String path) {
        return BY_PATH.get(path);
    }

    /** The landscape with this short name ({@link #shortName}) or full path, or null. */
    public static ForodwaithBiome byName(String name) {
        ForodwaithBiome biome = BY_PATH.get(name);
        return biome != null ? biome : BY_PATH.get(PREFIX + name);
    }

    /** The landscape a biome holder is, or null if it isn't one of Forodwaith's. */
    public static ForodwaithBiome of(Holder<Biome> holder) {
        return holder.unwrapKey().map(ForodwaithBiome::of).orElse(null);
    }

    public static ForodwaithBiome of(ResourceKey<Biome> key) {
        ResourceLocation id = key.location();
        return id.getNamespace().equals(LOTRMod.MODID) ? BY_PATH.get(id.getPath()) : null;
    }

    /** Whether the ground here is glacier ice rather than snow over soil and rock. */
    public boolean isIce() {
        return this == GLACIAL_EXPANSE || this == SHATTERED_GLACIER || this == CRYSTAL_ICE_FIELDS;
    }

    /** Whether this is one of the woods. */
    public boolean isWooded() {
        return this == NORTHERN_TAIGA || this == WITHERED_NORTH;
    }

    /**
     * Approximate smallest diameter, in blocks, a patch of this landscape may
     * have; smaller patches are merged into a neighbour by {@link ForodwaithPatches}.
     * See {@link ForodwaithPatches#MIN_DIAMETER} for the table and its reasons.
     */
    public int minDiameter() {
        return ForodwaithPatches.MIN_DIAMETER.get(this);
    }
}
