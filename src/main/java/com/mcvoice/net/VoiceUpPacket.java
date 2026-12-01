package com.mcvoice.net;

import net.minecraft.network.FriendlyByteBuf;

/** client -> server: one encoded voice packet. */
public final class VoiceUpPacket {

    public static final int FLAG_RESET = 1;

    public final byte flags;
    public final byte[] data;

    public VoiceUpPacket(byte[] data, boolean reset) {
        this.data = data;
        this.flags = (byte) (reset ? FLAG_RESET : 0);
    }

    public VoiceUpPacket(FriendlyByteBuf buf) {
        this.flags = buf.readByte();
        this.data = buf.readByteArray(2048);
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeByte(flags);
        buf.writeByteArray(data);
    }

    public boolean reset() {
        return (flags & FLAG_RESET) != 0;
    }
}
