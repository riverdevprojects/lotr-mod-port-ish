package com.lotrmod.worldgen;

import com.lotrmod.worldgen.dale.DaleFeatures;

import com.lotrmod.LOTRMod;
import com.lotrmod.worldgen.feature.AspenFeature;
import com.lotrmod.worldgen.feature.BoulderFeature;
import com.lotrmod.worldgen.feature.ClearOfTreesFilter;
import com.lotrmod.worldgen.feature.CopseFeature;
import com.lotrmod.worldgen.feature.DeadTreeFeature;
import com.lotrmod.worldgen.feature.FallenLogFeature;
import com.lotrmod.worldgen.feature.FirFeature;
import com.lotrmod.worldgen.feature.MallornFeature;
import com.lotrmod.worldgen.feature.MirkOakFeature;
import com.lotrmod.worldgen.feature.PartyTreeFeature;
import com.lotrmod.worldgen.feature.PineFeature;
import com.lotrmod.worldgen.feature.PoplarFeature;
import com.lotrmod.worldgen.feature.RohanMoistureFilter;
import com.lotrmod.worldgen.feature.ShirePineFeature;
import com.lotrmod.worldgen.feature.StoneRuinFeature;
import com.lotrmod.worldgen.feature.ForodwaithIceLandmarkFeature;
import com.lotrmod.worldgen.feature.ForodwaithForestTreeFeature;
import com.lotrmod.worldgen.feature.ForodwaithWitheredThawFeature;
import com.lotrmod.worldgen.feature.ForodwaithRuinFeature;
import com.lotrmod.worldgen.feature.ForodwaithPaleGroundFeature;
import com.lotrmod.worldgen.feature.ForodwaithExposedGroundFeature;
import com.lotrmod.worldgen.feature.ForodwaithIceSpikeFeature;
import com.lotrmod.worldgen.feature.ForodwaithPermafrostDetailFeature;
import com.lotrmod.worldgen.feature.ForodwaithGroundDetailFeature;
import com.lotrmod.worldgen.feature.ForodwaithRockFaceFeature;
import com.lotrmod.worldgen.feature.ForodwaithGnarledTreeFeature;
import com.lotrmod.worldgen.feature.ForodwaithTerracePoolFeature;
import com.lotrmod.worldgen.feature.ForodwaithCrystalFieldFeature;
import com.lotrmod.worldgen.feature.ForodwaithRuinPieceFeature;
import com.lotrmod.worldgen.feature.ForodwaithSpruceFeature;
import com.lotrmod.worldgen.feature.ForodwaithCrevasseFeature;
import com.lotrmod.worldgen.structure.FangornTreePiece;
import com.lotrmod.worldgen.structure.FangornTreeStructure;
import com.lotrmod.worldgen.structure.HobbitHolePiece;
import com.lotrmod.worldgen.structure.HobbitHoleStructure;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;
import net.minecraft.world.level.levelgen.placement.PlacementModifierType;
import net.minecraft.world.level.levelgen.structure.StructureType;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Registration for custom world generation components
 */
public class LOTRWorldGen {
    // Deferred registers for chunk generators, biome sources and density functions
    public static final DeferredRegister<MapCodec<? extends ChunkGenerator>> CHUNK_GENERATORS =
            DeferredRegister.create(Registries.CHUNK_GENERATOR, LOTRMod.MODID);

    public static final DeferredRegister<MapCodec<? extends BiomeSource>> BIOME_SOURCES =
            DeferredRegister.create(Registries.BIOME_SOURCE, LOTRMod.MODID);

    public static final DeferredRegister<MapCodec<? extends DensityFunction>> DENSITY_FUNCTION_TYPES =
            DeferredRegister.create(Registries.DENSITY_FUNCTION_TYPE, LOTRMod.MODID);

    public static final DeferredRegister<Feature<?>> FEATURES =
            DeferredRegister.create(Registries.FEATURE, LOTRMod.MODID);

    public static final DeferredRegister<PlacementModifierType<?>> PLACEMENT_MODIFIERS =
            DeferredRegister.create(Registries.PLACEMENT_MODIFIER_TYPE, LOTRMod.MODID);

    public static final DeferredRegister<StructureType<?>> STRUCTURE_TYPES =
            DeferredRegister.create(Registries.STRUCTURE_TYPE, LOTRMod.MODID);

    public static final DeferredRegister<StructurePieceType> STRUCTURE_PIECES =
            DeferredRegister.create(Registries.STRUCTURE_PIECE, LOTRMod.MODID);

    // Register our custom chunk generator
    public static final DeferredHolder<MapCodec<? extends ChunkGenerator>, MapCodec<MiddleEarthChunkGenerator>> MIDDLEEARTH_CHUNK_GENERATOR =
            CHUNK_GENERATORS.register("middleearth", () -> MiddleEarthChunkGenerator.CODEC);

    // Register our custom biome source
    public static final DeferredHolder<MapCodec<? extends BiomeSource>, MapCodec<MiddleEarthBiomeSource>> MIDDLEEARTH_BIOME_SOURCE =
            BIOME_SOURCES.register("middleearth", () -> MiddleEarthBiomeSource.CODEC);

    // The map-driven climate values the noise settings build terrain from
    public static final DeferredHolder<MapCodec<? extends DensityFunction>, MapCodec<ClimateDensityFunction>> CLIMATE =
            DENSITY_FUNCTION_TYPES.register("climate", () -> ClimateDensityFunction.DATA_CODEC);

    // Reshapes the terrain for the mountain ranges and the rivers
    public static final DeferredHolder<MapCodec<? extends DensityFunction>, MapCodec<TerrainBlendDensityFunction>> TERRAIN_BLEND =
            DENSITY_FUNCTION_TYPES.register("terrain_blend", () -> TerrainBlendDensityFunction.DATA_CODEC);

    // Keeps cave entrances from breaking out through Rohan's plains
    public static final DeferredHolder<MapCodec<? extends DensityFunction>, MapCodec<CaveEntranceDensityFunction>> CAVE_ENTRANCES =
            DENSITY_FUNCTION_TYPES.register("cave_entrances", () -> CaveEntranceDensityFunction.DATA_CODEC);
    public static final DeferredHolder<MapCodec<? extends DensityFunction>, MapCodec<TopSlideDensityFunction>> TOP_SLIDE =
            DENSITY_FUNCTION_TYPES.register("top_slide", () -> TopSlideDensityFunction.DATA_CODEC);

    // The Shire's trees and Eriador's boulders, ported from the original mod's generators
    public static final DeferredHolder<Feature<?>, AspenFeature> ASPEN =
            FEATURES.register("aspen", () -> new AspenFeature(AspenFeature.Config.CODEC));
    public static final DeferredHolder<Feature<?>, ShirePineFeature> SHIRE_PINE =
            FEATURES.register("shire_pine", () -> new ShirePineFeature(NoneFeatureConfiguration.CODEC));
    public static final DeferredHolder<Feature<?>, BoulderFeature> BOULDER =
            FEATURES.register("boulder", () -> new BoulderFeature(BoulderFeature.Config.CODEC));
    // Lindon's great birches
    public static final DeferredHolder<Feature<?>, PartyTreeFeature> PARTY_TREE =
            FEATURES.register("party_tree", () -> new PartyTreeFeature(PartyTreeFeature.Config.CODEC));
    // Vanilla 26.3's poplar, for Lindon's woods
    public static final DeferredHolder<Feature<?>, PoplarFeature> POPLAR =
            FEATURES.register("poplar", () -> new PoplarFeature(PoplarFeature.Config.CODEC));

    // Fangorn's fallen logs and stumps
    public static final DeferredHolder<Feature<?>, FallenLogFeature> FALLEN_LOG =
            FEATURES.register("fallen_log", () -> new FallenLogFeature(FallenLogFeature.Config.CODEC));

    // Mirkwood's mirk oaks and pines, ported from the original mod's generators
    public static final DeferredHolder<Feature<?>, MirkOakFeature> MIRK_OAK =
            FEATURES.register("mirk_oak", () -> new MirkOakFeature(MirkOakFeature.Config.CODEC));
    public static final DeferredHolder<Feature<?>, PineFeature> PINE =
            FEATURES.register("pine", () -> new PineFeature(PineFeature.Config.CODEC));

    // The Dead Lands' dead oaks and stone ruins, ported from the original mod's Brown Lands
    public static final DeferredHolder<Feature<?>, DeadTreeFeature> DEAD_TREE =
            FEATURES.register("dead_tree", () -> new DeadTreeFeature(DeadTreeFeature.Config.CODEC));
    public static final DeferredHolder<Feature<?>, StoneRuinFeature> STONE_RUIN =
            FEATURES.register("stone_ruin", () -> new StoneRuinFeature(StoneRuinFeature.Config.CODEC));

    public static final DeferredHolder<Feature<?>, ForodwaithIceLandmarkFeature> FORODWAITH_ICE_LANDMARK =
            FEATURES.register("forodwaith_ice_landmark", () -> new ForodwaithIceLandmarkFeature(ForodwaithIceLandmarkFeature.Config.CODEC));

    // The Glacial Expanse's big ground ice spikes
    public static final DeferredHolder<Feature<?>, ForodwaithIceSpikeFeature> FORODWAITH_ICE_SPIKE =
            FEATURES.register("forodwaith_ice_spike", () -> new ForodwaithIceSpikeFeature(NoneFeatureConfiguration.CODEC));

    // The Permafrost Barrens' patterned ground, frozen thaw ponds and frost-heaved stones
    public static final DeferredHolder<Feature<?>, ForodwaithPermafrostDetailFeature> FORODWAITH_PERMAFROST_DETAIL =
            FEATURES.register("forodwaith_permafrost_detail", () -> new ForodwaithPermafrostDetailFeature(NoneFeatureConfiguration.CODEC));

    // Forodwaith's haunted wood: the Withered North's burnt trees (the Frosthaunted
    // Forest's pale ones were cut), and the thaw that bares the Withered North's soil
    public static final DeferredHolder<Feature<?>, ForodwaithForestTreeFeature> FORODWAITH_FOREST_TREE =
            FEATURES.register("forodwaith_forest_tree", () -> new ForodwaithForestTreeFeature(ForodwaithForestTreeFeature.Config.CODEC));
    public static final DeferredHolder<Feature<?>, ForodwaithWitheredThawFeature> FORODWAITH_WITHERED_THAW =
            FEATURES.register("forodwaith_withered_thaw", () -> new ForodwaithWitheredThawFeature(NoneFeatureConfiguration.CODEC));

    // The old realm's ruins: the Forgotten Icefields' arcaded hall and the Pale Wastes' rubble,
    // and the thaw and dead scrub that leave the Pale Wastes' ash-gray ground bare
    public static final DeferredHolder<Feature<?>, ForodwaithRuinFeature> FORODWAITH_RUIN =
            FEATURES.register("forodwaith_ruin", () -> new ForodwaithRuinFeature(ForodwaithRuinFeature.Config.CODEC));
    public static final DeferredHolder<Feature<?>, ForodwaithPaleGroundFeature> FORODWAITH_PALE_GROUND =
            FEATURES.register("forodwaith_pale_ground", () -> new ForodwaithPaleGroundFeature(NoneFeatureConfiguration.CODEC));

    // The bare islands of the Frozen Tundra and the dark shelves and cracks of the Permafrost Barrens
    public static final DeferredHolder<Feature<?>, ForodwaithExposedGroundFeature> FORODWAITH_EXPOSED_GROUND =
            FEATURES.register("forodwaith_exposed_ground", () -> new ForodwaithExposedGroundFeature(NoneFeatureConfiguration.CODEC));

    // December 2026 detail pass: walking-scale detail for every Forodwaith biome
    public static final DeferredHolder<Feature<?>, ForodwaithGroundDetailFeature> FORODWAITH_GROUND_DETAIL =
            FEATURES.register("forodwaith_ground_detail", () -> new ForodwaithGroundDetailFeature(ForodwaithGroundDetailFeature.Config.CODEC));
    public static final DeferredHolder<Feature<?>, ForodwaithRockFaceFeature> FORODWAITH_ROCK_FACES =
            FEATURES.register("forodwaith_rock_faces", () -> new ForodwaithRockFaceFeature(NoneFeatureConfiguration.CODEC));
    public static final DeferredHolder<Feature<?>, ForodwaithGnarledTreeFeature> FORODWAITH_GNARLED_TREE =
            FEATURES.register("forodwaith_gnarled_tree", () -> new ForodwaithGnarledTreeFeature(NoneFeatureConfiguration.CODEC));
    public static final DeferredHolder<Feature<?>, ForodwaithTerracePoolFeature> FORODWAITH_TERRACE_POOLS =
            FEATURES.register("forodwaith_terrace_pools", () -> new ForodwaithTerracePoolFeature(ForodwaithTerracePoolFeature.Config.CODEC));
    public static final DeferredHolder<Feature<?>, ForodwaithCrystalFieldFeature> FORODWAITH_CRYSTAL_FIELD =
            FEATURES.register("forodwaith_crystal_field", () -> new ForodwaithCrystalFieldFeature(NoneFeatureConfiguration.CODEC));
    public static final DeferredHolder<Feature<?>, ForodwaithRuinPieceFeature> FORODWAITH_RUIN_PIECE =
            FEATURES.register("forodwaith_ruin_piece", () -> new ForodwaithRuinPieceFeature(ForodwaithRuinPieceFeature.Config.CODEC));
    public static final DeferredHolder<Feature<?>, ForodwaithSpruceFeature> FORODWAITH_SPRUCE =
            FEATURES.register("forodwaith_spruce", () -> new ForodwaithSpruceFeature(NoneFeatureConfiguration.CODEC));
    public static final DeferredHolder<Feature<?>, ForodwaithCrevasseFeature> FORODWAITH_CREVASSES =
            FEATURES.register("forodwaith_crevasses", () -> new ForodwaithCrevasseFeature(NoneFeatureConfiguration.CODEC));

    // Lothlórien's golden mallorns, from the towering old growth to saplings
    public static final DeferredHolder<Feature<?>, MallornFeature> MALLORN =
            FEATURES.register("mallorn", () -> new MallornFeature(MallornFeature.Config.CODEC));

    // Arnor's firs, ported from the original mod's Iron Hills, and the copses its trees stand in
    public static final DeferredHolder<Feature<?>, FirFeature> FIR =
            FEATURES.register("fir", () -> new FirFeature(FirFeature.Config.CODEC));
    public static final DeferredHolder<Feature<?>, CopseFeature> COPSE =
            FEATURES.register("copse", () -> new CopseFeature(CopseFeature.Config.CODEC));
    // Dale's town, roads and gate, its fields, its orchards, and the trees Smaug burnt
    public static final DeferredHolder<Feature<?>, DaleFeatures.Landmarks> DALE_LANDMARKS =
            FEATURES.register("dale_landmarks", () -> new DaleFeatures.Landmarks(NoneFeatureConfiguration.CODEC));
    public static final DeferredHolder<Feature<?>, DaleFeatures.Fields> DALE_FIELDS =
            FEATURES.register("dale_fields", () -> new DaleFeatures.Fields(NoneFeatureConfiguration.CODEC));
    public static final DeferredHolder<Feature<?>, DaleFeatures.Orchards> DALE_ORCHARDS =
            FEATURES.register("dale_orchards", () -> new DaleFeatures.Orchards(NoneFeatureConfiguration.CODEC));
    public static final DeferredHolder<Feature<?>, DaleFeatures.CharredTree> CHARRED_TREE =
            FEATURES.register("charred_tree", () -> new DaleFeatures.CharredTree(NoneFeatureConfiguration.CODEC, false));
    public static final DeferredHolder<Feature<?>, DaleFeatures.CharredTree> CHARRED_STUMP =
            FEATURES.register("charred_stump", () -> new DaleFeatures.CharredTree(NoneFeatureConfiguration.CODEC, true));

    // Keeps Rohan's scrub to its swales, by how wet the ground is
    public static final DeferredHolder<PlacementModifierType<?>, PlacementModifierType<RohanMoistureFilter>> ROHAN_MOISTURE =
            PLACEMENT_MODIFIERS.register("rohan_moisture", () -> () -> RohanMoistureFilter.CODEC);

    // Keeps Arnor's trees from growing into one another
    public static final DeferredHolder<PlacementModifierType<?>, PlacementModifierType<ClearOfTreesFilter>> CLEAR_OF_TREES =
            PLACEMENT_MODIFIERS.register("clear_of_trees", () -> () -> ClearOfTreesFilter.CODEC);

    // Fangorn's giant trees, grown as structures so their crowns come out whole
    public static final DeferredHolder<StructureType<?>, StructureType<FangornTreeStructure>> FANGORN_TREE =
            STRUCTURE_TYPES.register("fangorn_tree", () -> () -> FangornTreeStructure.CODEC);
    public static final DeferredHolder<StructurePieceType, StructurePieceType> FANGORN_TREE_PIECE =
            STRUCTURE_PIECES.register("fangorn_tree",
                    () -> (StructurePieceType.ContextlessType) FangornTreePiece::new);

    // The Shire's hobbit holes, ported from the original mod's
    public static final DeferredHolder<StructureType<?>, StructureType<HobbitHoleStructure>> HOBBIT_HOLE =
            STRUCTURE_TYPES.register("hobbit_hole", () -> () -> HobbitHoleStructure.CODEC);
    public static final DeferredHolder<StructurePieceType, StructurePieceType> HOBBIT_HOLE_PIECE =
            STRUCTURE_PIECES.register("hobbit_hole",
                    () -> (StructurePieceType.ContextlessType) HobbitHolePiece::new);

    public static void register(IEventBus modEventBus) {
        CHUNK_GENERATORS.register(modEventBus);
        BIOME_SOURCES.register(modEventBus);
        DENSITY_FUNCTION_TYPES.register(modEventBus);
        FEATURES.register(modEventBus);
        PLACEMENT_MODIFIERS.register(modEventBus);
        STRUCTURE_TYPES.register(modEventBus);
        STRUCTURE_PIECES.register(modEventBus);

        LOTRMod.LOGGER.info("Registered LOTR world generation components");
    }
}
