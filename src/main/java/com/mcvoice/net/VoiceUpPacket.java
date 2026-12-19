package com.mcvoice.net;

import com.mcvoice.McVoice;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** client -> server: one encoded voice packet. */
public final class VoiceUpPacket implements CustomPacketPayload {

    public static final Type<VoiceUpPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(McVoice.MODID, "voice_up"));
    public static final StreamCodec<FriendlyByteBuf, VoiceUpPacket> CODEC =
            CustomPacketPayload.codec(VoiceUpPacket::write, VoiceUpPacket::new);

    public static final int FLAG_RESET = 1;
    /** payload is raw little-endian PCM16 instead of IMA ADPCM */
    public static final int FLAG_PCM16 = 2;
    /** largest payload we accept: 80 ms of 48 kHz PCM16 is 7680 bytes */
    public static final int MAX_PAYLOAD = 16384;

    public final byte flags;
    public final byte[] data;

    public VoiceUpPacket(byte[] data, boolean reset, boolean pcm16) {
        this.data = data;
        this.flags = (byte) ((reset ? FLAG_RESET : 0) | (pcm16 ? FLAG_PCM16 : 0));
    }

    public VoiceUpPacket(FriendlyByteBuf buf) {
        this.flags = buf.readByte();
        this.data = buf.readByteArray(MAX_PAYLOAD);
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeByte(flags);
        buf.writeByteArray(data);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public boolean reset() {
        return (flags & FLAG_RESET) != 0;
    }

    public boolean pcm16() {
        return (flags & FLAG_PCM16) != 0;
    }
}
