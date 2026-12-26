package com.lotrmod.command;

import com.lotrmod.LOTRMod;
import com.lotrmod.worldgen.forodwaith.ForodwaithBiome;
import com.lotrmod.worldgen.forodwaith.ForodwaithPatchReport;
import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * {@code /forodwaith patches}: the minimum-biome-size check
 * ({@link ForodwaithPatchReport}). Samples all of Forodwaith through the
 * Middle-earth dimension's real biome source on an eight-block grid, and
 * reports each landscape's smallest connected patch before minimum sizes are
 * enforced and after, with a PASS/FAIL line. Runs off the server thread (it
 * takes some seconds), then posts the lines to the caller and the log.
 *
 * <p>Needs permission level 2, the same as {@code /middleearth}.
 */
public final class ForodwaithCommand {
    private ForodwaithCommand() {}

    private static final AtomicBoolean RUNNING = new AtomicBoolean();

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("forodwaith")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("patches").executes(ctx -> patches(ctx.getSource()))));
    }

    private static int patches(CommandSourceStack source) {
        MinecraftServer server = source.getServer();
        ServerLevel level = server.getLevel(MiddleEarthCommand.MIDDLE_EARTH);
        if (level == null) {
            source.sendFailure(Component.literal("The Middle-earth dimension is not loaded"));
            return 0;
        }
        if (!RUNNING.compareAndSet(false, true)) {
            source.sendFailure(Component.literal("A Forodwaith patch report is already running"));
            return 0;
        }
        BiomeSource biomes = level.getChunkSource().getGenerator().getBiomeSource();
        Climate.Sampler climate = level.getChunkSource().randomState().sampler();
        ForodwaithPatchReport.Sampler after = (x, z) ->
                ForodwaithBiome.of(biomes.getNoiseBiome(x >> 2, 16, z >> 2, climate));

        source.sendSuccess(() -> Component.literal("Sampling Forodwaith, this takes a few seconds..."), false);
        Thread worker = new Thread(() -> {
            List<String> lines;
            try {
                lines = ForodwaithPatchReport.report(ForodwaithPatchReport::before, after);
            } catch (RuntimeException e) {
                LOTRMod.LOGGER.error("Forodwaith patch report failed", e);
                lines = List.of("Forodwaith patch report failed: " + e);
            } finally {
                RUNNING.set(false);
            }
            List<String> result = lines;
            server.execute(() -> {
                for (String line : result) {
                    LOTRMod.LOGGER.info(line);
                    source.sendSuccess(() -> Component.literal(line), false);
                }
            });
        }, "Forodwaith patch report");
        worker.setDaemon(true);
        worker.start();
        return 1;
    }
}
