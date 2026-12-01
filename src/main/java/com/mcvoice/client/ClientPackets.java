package com.mcvoice.client;

import com.mcvoice.net.VoiceDownPacket;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.function.BiConsumer;
import java.util.function.Supplier;

/** Registers the client-bound packet. Only ever loaded on the client. */
public final class ClientPackets {

    private ClientPackets() {
    }

    public static void register(SimpleChannel channel) {
        BiConsumer<VoiceDownPacket, Supplier<NetworkEvent.Context>> handler =
                (msg, ctx) -> ClientVoice.onVoiceDown(msg);
        channel.messageBuilder(VoiceDownPacket.class, 1, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(VoiceDownPacket::write)
                .decoder(VoiceDownPacket::new)
                .consumerNetworkThread(handler)
                .add();
    }
}
