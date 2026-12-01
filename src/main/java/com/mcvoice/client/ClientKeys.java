package com.mcvoice.client;

import com.mcvoice.McVoice;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.settings.KeyConflictContext;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

/** Key bindings (they show up in Options -> Controls -> Voice Chat). */
@Mod.EventBusSubscriber(modid = McVoice.MODID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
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
