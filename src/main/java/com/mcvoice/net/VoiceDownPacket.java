package com.mcvoice.net;

import com.mcvoice.McVoice;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** server -> client: a voice packet relayed from another player, with the speaker position. */
public final class VoiceDownPacket implements CustomPacketPayload {

    public static final Type<VoiceDownPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(McVoice.MODID, "voice_down"));
    public static final StreamCodec<FriendlyByteBuf, VoiceDownPacket> CODEC =
            CustomPacketPayload.codec(VoiceDownPacket::write, VoiceDownPacket::new);

    public final int speakerId;
    public final float x;
    public final float y;
    public final float z;
    public final byte flags;
    public final byte[] data;

    public VoiceDownPacket(int speakerId, float x, float y, float z, byte flags, byte[] data) {
        this.speakerId = speakerId;
        this.x = x;
        this.y = y;
        this.z = z;
        this.flags = flags;
        this.data = data;
    }

    public VoiceDownPacket(FriendlyByteBuf buf) {
        this.speakerId = buf.readVarInt();
        this.x = buf.readFloat();
        this.y = buf.readFloat();
        this.z = buf.readFloat();
        this.flags = buf.readByte();
        this.data = buf.readByteArray(VoiceUpPacket.MAX_PAYLOAD);
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeVarInt(speakerId);
        buf.writeFloat(x);
        buf.writeFloat(y);
        buf.writeFloat(z);
        buf.writeByte(flags);
        buf.writeByteArray(data);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public boolean reset() {
        return (flags & VoiceUpPacket.FLAG_RESET) != 0;
    }

    public boolean pcm16() {
        return (flags & VoiceUpPacket.FLAG_PCM16) != 0;
    }
}
