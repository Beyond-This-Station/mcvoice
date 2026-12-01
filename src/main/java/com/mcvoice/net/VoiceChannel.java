package com.mcvoice.net;

import com.mcvoice.McVoice;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

/**
 * The single custom channel used by the mod. Voice travels over the normal Minecraft
 * connection (no extra ports, no port forwarding); the server relays each packet to the
 * players close enough to hear it.
 */
public final class VoiceChannel {

    public static final ResourceLocation NAME = new ResourceLocation(McVoice.MODID, "voice");
    private static SimpleChannel channel;

    private VoiceChannel() {
    }

    public static SimpleChannel get() {
        return channel;
    }

    public static void register() {
        SimpleChannel ch = NetworkRegistry.newSimpleChannel(NAME,
                () -> McVoice.PROTOCOL,
                version -> version.equals(McVoice.PROTOCOL) || version.isEmpty(),
                version -> version.equals(McVoice.PROTOCOL) || version.isEmpty());

        ch.messageBuilder(VoiceUpPacket.class, 0, NetworkDirection.PLAY_TO_SERVER)
                .encoder(VoiceUpPacket::write)
                .decoder(VoiceUpPacket::new)
                .consumerMainThread((msg, ctx) -> com.mcvoice.server.ServerRelay.onVoiceUp(msg, ctx.get().getSender()))
                .add();

        // client-only packet: registered from a client-only class so dedicated servers never touch it
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> com.mcvoice.client.ClientPackets.register(ch));

        channel = ch;
        McVoice.LOG.info("[Voice] channel {} registered (protocol {})", NAME, McVoice.PROTOCOL);
    }

    /** true when the other side of the given connection also runs the mod. */
    public static boolean remoteHasMod(net.minecraft.network.Connection connection) {
        SimpleChannel ch = channel;
        if (ch == null || connection == null) return false;
        try {
            return ch.isRemotePresent(connection);
        } catch (Exception e) {
            return false;
        }
    }
}
