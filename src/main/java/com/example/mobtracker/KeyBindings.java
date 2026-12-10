package com.example.mobtracker;

import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.InputEvent;
import org.lwjgl.input.Keyboard;

/**
 * 四个按键：G 开关追踪，O 打开配置 GUI，H 设锚点，J 强制回锚点。
 * 也可以在 选项 -> 控制 里改成别的键。
 */
public class KeyBindings {
    public static KeyBinding toggleKey =
            new KeyBinding("key.mobtracker.toggle", Keyboard.KEY_G, "key.categories.mobtracker");

    public static KeyBinding configKey =
            new KeyBinding("key.mobtracker.config", Keyboard.KEY_O, "key.categories.mobtracker");

    public static KeyBinding anchorKey =
            new KeyBinding("key.mobtracker.anchor", Keyboard.KEY_H, "key.categories.mobtracker");

    public static KeyBinding recallKey =
            new KeyBinding("key.mobtracker.recall", Keyboard.KEY_J, "key.categories.mobtracker");

    /** 直接打开怪物方案界面，换一套要刷的怪不必先进配置 */
    public static KeyBinding presetKey =
            new KeyBinding("key.mobtracker.presets", Keyboard.KEY_P, "key.categories.mobtracker");

    public static void register() {
        ClientRegistry.registerKeyBinding(toggleKey);
        ClientRegistry.registerKeyBinding(configKey);
        ClientRegistry.registerKeyBinding(anchorKey);
        ClientRegistry.registerKeyBinding(recallKey);
        ClientRegistry.registerKeyBinding(presetKey);
    }

    @SubscribeEvent
    public void onKeyInput(InputEvent.KeyInputEvent event) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.world == null || mc.player == null) {
            return;
        }
        // 聊天框 / GUI 打开时按键会先被输入框吃掉；这里再挡一层，
        // 避免打字时误按 H/J 改锚点或把角色拽回家。
        if (mc.currentScreen != null) {
            return;
        }

        if (toggleKey.isPressed()) {
            EntityTracker.enabled = !EntityTracker.enabled;
            if (EntityTracker.enabled) {
                // 锚点模式：第一次开启时把当前位置（通常就是刷新点）记为锚点
                if (Config.anchorMode && !AnchorManager.hasAnchor) {
                    AnchorManager.setAnchor(mc.player);
                }
            } else {
                EntityTracker.tracked.clear();
                AnchorManager.resetOnDisable();
            }
        }

        if (anchorKey.isPressed() && EntityTracker.enabled) {
            // 按 H 就是“在这里重新设锚点”，顺手确保锚点模式是开的
            Config.anchorMode = true;
            AnchorManager.setAnchor(mc.player);
        }

        if (recallKey.isPressed() && EntityTracker.enabled) {
            AnchorManager.forceReturn("手动回锚点");
        }

        if (configKey.isPressed()) {
            mc.displayGuiScreen(new GuiConfigScreen(mc.currentScreen));
        }

        if (presetKey.isPressed()) {
            mc.displayGuiScreen(new GuiPresetScreen(mc.currentScreen));
        }
    }
}
