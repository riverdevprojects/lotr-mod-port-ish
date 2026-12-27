package com.lotrmod.client;

import com.lotrmod.LOTRMod;
import com.lotrmod.command.MiddleEarthCommand;
import com.lotrmod.worldgen.forodwaith.ForodwaithBiome;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** Local steam above mineral-lined Frostfire spring water, with no world or server writes. */
@EventBusSubscriber(modid = LOTRMod.MODID, value = Dist.CLIENT)
public final class FrostfireSteam {
    private static final RandomSource RANDOM = RandomSource.create();
    private static final int RANGE = 11;
    private FrostfireSteam() {}

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft client = Minecraft.getInstance();
        var level = client.level;
        // Every few ticks (was every 9): the terraced pools' steam should read from across the basin
        if (level == null || client.isPaused() || !level.dimension().equals(MiddleEarthCommand.MIDDLE_EARTH)
                || level.getGameTime() % 3 != 0) return;
        BlockPos eye = client.gameRenderer.getMainCamera().getBlockPosition();
        if (!level.getBiome(eye).is(ForodwaithBiome.FROSTFIRE_BASIN.key())) return;
        int emitted = 0;
        for (int attempt = 0; attempt < 40 && emitted < 4; attempt++) {
            int dx = RANDOM.nextInt(2 * RANGE + 1) - RANGE;
            int dz = RANDOM.nextInt(2 * RANGE + 1) - RANGE;
            if (dx * dx + dz * dz > RANGE * RANGE) continue;
            BlockPos nearEye = eye.offset(dx, 0, dz);
            if (!level.hasChunkAt(nearEye)) continue;
            int x = nearEye.getX(), z = nearEye.getZ();
            int y = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
            if (y < 65 || y > 130 || Math.abs(eye.getY() - y) > 17) continue;
            BlockPos surface = new BlockPos(x, y, z);
            if (!level.getBiome(surface).is(ForodwaithBiome.FROSTFIRE_BASIN.key())
                    || !level.getBlockState(surface).is(Blocks.WATER)
                    || !level.getFluidState(surface).isSource() || !level.isEmptyBlock(surface.above())) continue;
            BlockPos floor = surface.below();
            int depth = 1;
            while (depth < 3 && level.getFluidState(floor).is(FluidTags.WATER)) {
                floor = floor.below();
                depth++;
            }
            BlockState stone = level.getBlockState(floor);
            if (!stone.is(Blocks.TUFF) && !stone.is(Blocks.SMOOTH_BASALT) && !stone.is(Blocks.CALCITE)) continue;
            double px = x + 0.2 + 0.6 * RANDOM.nextDouble();
            double pz = z + 0.2 + 0.6 * RANDOM.nextDouble();
            level.addParticle(ParticleTypes.CAMPFIRE_COSY_SMOKE, px, y + 0.94, pz,
                    (RANDOM.nextDouble() - 0.5) * 0.016, 0.033 + RANDOM.nextDouble() * 0.013,
                    (RANDOM.nextDouble() - 0.5) * 0.016);
            // Over a vent's deep water (three deep over smooth basalt), now and then a tall plume
            if (depth >= 3 && stone.is(Blocks.SMOOTH_BASALT) && RANDOM.nextInt(3) == 0) {
                level.addParticle(ParticleTypes.CAMPFIRE_SIGNAL_SMOKE, px, y + 0.94, pz,
                        (RANDOM.nextDouble() - 0.5) * 0.01, 0.06 + RANDOM.nextDouble() * 0.02,
                        (RANDOM.nextDouble() - 0.5) * 0.01);
            }
            emitted++;
        }
    }
}
