package com.mcvoice;

import com.mcvoice.net.VoiceChannel;
import net.minecraftforge.fml.IExtensionPoint;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.network.NetworkConstants;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Proximity voice chat.
 * <p>
 * The microphone is captured on a background thread, compressed to 16 kHz IMA-ADPCM and sent
 * over the normal Minecraft connection. The server relays each packet to every player within
 * {@code mcvoice-server.json -> maxRange}; each client then plays the voice with a volume and a
 * stereo position derived from the real in-world distance to that player.
 */
@Mod(McVoice.MODID)
public final class McVoice {

    public static final String MODID = "mcvoice";
    public static final String VERSION = "1.0.0";
    public static final String PROTOCOL = "1";
    public static final Logger LOG = LogManager.getLogger("VoiceChat");

    public McVoice() {
        var modBus = FMLJavaModLoadingContext.get().getModEventBus();
        modBus.addListener(McVoice::commonSetup);

        // works on both sides, never blocks a connection because of a missing mod
        ModLoadingContext.get().registerExtensionPoint(IExtensionPoint.DisplayTest.class,
                () -> new IExtensionPoint.DisplayTest(() -> NetworkConstants.IGNORESERVERONLY, (a, b) -> true));
    }

    private static void commonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(VoiceChannel::register);
    }
}
