package com.mcvoice.net;

import net.minecraft.network.FriendlyByteBuf;

/** server -> client: a voice packet relayed from another player, with the speaker position. */
public final class VoiceDownPacket {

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
        this.data = buf.readByteArray(2048);
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeVarInt(speakerId);
        buf.writeFloat(x);
        buf.writeFloat(y);
        buf.writeFloat(z);
        buf.writeByte(flags);
        buf.writeByteArray(data);
    }

    public boolean reset() {
        return (flags & VoiceUpPacket.FLAG_RESET) != 0;
    }
}
