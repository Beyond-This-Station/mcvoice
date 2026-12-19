package com.mcvoice;

import com.mcvoice.net.VoiceChannel;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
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
    public static final String PROTOCOL = "3";
    public static final Logger LOG = LogManager.getLogger("VoiceChat");

    public McVoice(IEventBus modBus) {
        // payloads are registered as optional, so a client without the mod can still join a
        // server that has it (it just cannot send or receive voice)
        modBus.addListener(McVoice::registerPayloads);
    }

    private static void registerPayloads(RegisterPayloadHandlersEvent event) {
        VoiceChannel.register(event);
    }
}
