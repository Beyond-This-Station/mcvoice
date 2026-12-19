package com.mcvoice.client;

import com.mcvoice.McVoice;
import com.mcvoice.VoiceConfig;
import com.mcvoice.audio.AudioCapture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.LayeredDraw;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;

import java.util.List;

/** Bottom-left "who is talking" list plus a small microphone indicator. */
@EventBusSubscriber(modid = McVoice.MODID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class VoiceHud implements LayeredDraw.Layer {

    @SubscribeEvent
    public static void register(RegisterGuiLayersEvent event) {
        event.registerAboveAll(ResourceLocation.fromNamespaceAndPath(McVoice.MODID, "mcvoice_speakers"), new VoiceHud());
    }

    @Override
    public void render(GuiGraphics graphics, net.minecraft.client.DeltaTracker deltaTracker) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.options.hideGui) return;
        VoiceConfig cfg = VoiceConfig.get();
        if (!cfg.showHud) return;
        int screenWidth = graphics.guiWidth();
        int screenHeight = graphics.guiHeight();

        List<ClientVoice.Speaker> speakers = ClientVoice.audibleSpeakers();
        int visible = 0;
        for (ClientVoice.Speaker sp : speakers) {
            if (cfg.hudRadius > 0 && sp.distance > cfg.hudRadius) continue;
            visible++;
        }

        int x = 6;
        int lineHeight = 12;
        int y = screenHeight - 62 - Math.min(visible, 8) * lineHeight;

        // ---- microphone indicator
        AudioCapture cap = ClientVoice.capture();
        boolean transmitting = cap != null && cap.isTransmitting();
        if (transmitting && !cfg.muted && cfg.enabled) {
            String label = ClientVoice.isPhoneInput() ? "手机麦克风 说话中" : "麦克风 说话中";
            int color = 0xFF6BFFA0;
            graphics.fill(x - 2, y - 1, x + 86, y + 10, 0x60101010);
            graphics.fill(x, y + 2, x + 4, y + 8, color);
            graphics.drawString(mc.font, label, x + 7, y + 1, color, false);
            y -= lineHeight;
        }

        // ---- speakers
        int drawn = 0;
        for (ClientVoice.Speaker sp : speakers) {
            if (drawn >= 8) break;
            if (cfg.hudRadius > 0 && sp.distance > cfg.hudRadius) continue;
            String name = ClientVoice.speakerName(sp.id);
            float gain = Math.max(0f, Math.min(1f, sp.gain));
            int color = gain > 0.6f ? 0xFF55FF55 : (gain > 0.25f ? 0xFFFFFF55 : 0xFFFF7777);

            graphics.fill(x - 2, y - 1, x + 100, y + 10, 0x60101010);
            int barEnd = x + 3 + (int) (34 * gain);
            graphics.fill(x, y + 2, barEnd, y + 8, color);
            graphics.fill(barEnd, y + 2, x + 37, y + 8, 0x40FFFFFF);
            graphics.drawString(mc.font, name, x + 42, y + 1, 0xFFFFFFFF, false);
            graphics.drawString(mc.font, String.format("%.0fm", sp.distance), x + 80, y + 1, color, false);
            y += lineHeight;
            drawn++;
        }
    }
}
