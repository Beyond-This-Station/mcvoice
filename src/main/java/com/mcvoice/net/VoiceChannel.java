package com.mcvoice.net;

import com.mcvoice.McVoice;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * The custom payloads used by the mod. Voice travels over the normal Minecraft
 * connection (no extra ports, no port forwarding); the server relays each packet to the
 * players close enough to hear it.
 */
public final class VoiceChannel {

    public static final ResourceLocation NAME = ResourceLocation.fromNamespaceAndPath(McVoice.MODID, "voice");

    private VoiceChannel() {
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        // optional: other clients / servers without mcvoice may still connect
        PayloadRegistrar registrar = event.registrar(McVoice.PROTOCOL).optional();

        registrar.playToServer(VoiceUpPacket.TYPE, VoiceUpPacket.CODEC,
                (msg, ctx) -> {
                    if (ctx.player() instanceof ServerPlayer sender) {
                        com.mcvoice.server.ServerRelay.onVoiceUp(msg, sender);
                    }
                });

        // Both payload types must be registered on both sides (the dedicated server needs the
        // codec to send client-bound packets). The client class is only touched on the client.
        registrar.playToClient(VoiceDownPacket.TYPE, VoiceDownPacket.CODEC,
                (msg, ctx) -> {
                    if (FMLEnvironment.dist == Dist.CLIENT) {
                        com.mcvoice.client.ClientVoice.onVoiceDown(msg);
                    }
                });

        McVoice.LOG.info("[Voice] channel {} registered (protocol {})", NAME, McVoice.PROTOCOL);
    }
}
