package com.example.mobtracker;

import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.InputEvent;
import org.lwjgl.input.Keyboard;

/**
 * 两个按键：G 开关追踪，O 打开配置 GUI。
 * 也可以在 选项 -> 控制 里改成别的键。
 */
public class KeyBindings {
    public static KeyBinding toggleKey =
            new KeyBinding("key.mobtracker.toggle", Keyboard.KEY_G, "key.categories.mobtracker");

    public static KeyBinding configKey =
            new KeyBinding("key.mobtracker.config", Keyboard.KEY_O, "key.categories.mobtracker");

    public static void register() {
        ClientRegistry.registerKeyBinding(toggleKey);
        ClientRegistry.registerKeyBinding(configKey);
    }

    @SubscribeEvent
    public void onKeyInput(InputEvent.KeyInputEvent event) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.world == null || mc.player == null) {
            return;
        }

        if (toggleKey.isPressed()) {
            EntityTracker.enabled = !EntityTracker.enabled;
            if (!EntityTracker.enabled) {
                EntityTracker.tracked.clear();
            }
        }

        if (configKey.isPressed()) {
            mc.displayGuiScreen(new GuiConfigScreen(mc.currentScreen));
        }
    }
}
