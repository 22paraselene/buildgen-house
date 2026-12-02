package com.buildgen;

import com.buildgen.command.BuildGenCommand;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(BuildGen.MODID)
public final class BuildGen {
    public static final String MODID = "buildgen";
    private static final Logger LOGGER = LoggerFactory.getLogger(BuildGen.class);

    public BuildGen() {
        NeoForge.EVENT_BUS.addListener(BuildGen::onRegisterCommands);
        LOGGER.info("BuildGen loaded");
    }

    private static void onRegisterCommands(RegisterCommandsEvent event) {
        BuildGenCommand.register(event.getDispatcher());
    }
}