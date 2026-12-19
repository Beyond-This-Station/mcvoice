package com.mcvoice.client;

import com.mcvoice.McVoice;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import org.lwjgl.glfw.GLFW;

/** Key bindings (they show up in Options -> Controls -> Voice Chat). */
@EventBusSubscriber(modid = McVoice.MODID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class ClientKeys {

    public static final KeyMapping PTT = new KeyMapping("key.mcvoice.ptt", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_V, "key.categories.mcvoice");

    public static final KeyMapping MUTE = new KeyMapping("key.mcvoice.mute", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_M, "key.categories.mcvoice");

    public static final KeyMapping SETTINGS = new KeyMapping("key.mcvoice.settings", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_B, "key.categories.mcvoice");

    private ClientKeys() {
    }

    @SubscribeEvent
    public static void register(RegisterKeyMappingsEvent event) {
        event.register(PTT);
        event.register(MUTE);
        event.register(SETTINGS);
    }
}
