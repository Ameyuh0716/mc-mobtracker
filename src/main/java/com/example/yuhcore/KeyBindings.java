package com.example.yuhcore;

import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.InputEvent;
import org.lwjgl.input.Keyboard;

/**
 * 四个按键，统一挂在 key.categories.yuhcore 一个分类下：
 *   开关追踪 / 打开设置 / 设锚点 + 连点模式循环。
 *
 * 默认键位刻意取成「甲方 options.txt 里已经在用的那套」（Insert/Home/End、[ ）：
 * 改 modid 后 Forge 只按已注册的 key 名读 options.txt，旧 key_key.mobtracker.* /
 * key_key.autoclick.* 会整体作废并回落到默认值，所以默认值必须等于现值，升级后手感才不变。
 *
 * 连点这一个键不在这里处理：它由 {@code clicker.Clicker} 在 ClientTick 里做边沿检测，
 * 这样 GUI 打开时也能响应（本模组自己的三个界面除外）。
 *
 * 注意：I18n 键必须是完整字面量，禁止 "key.yuhcore." + name 这类拼接。
 */
public class KeyBindings {
    /** 开关追踪 */
    public static KeyBinding toggleKey =
            new KeyBinding("key.yuhcore.toggle", Keyboard.KEY_INSERT, "key.categories.yuhcore");

    /** 打开设置界面 */
    public static KeyBinding configKey =
            new KeyBinding("key.yuhcore.config", Keyboard.KEY_HOME, "key.categories.yuhcore");

    /** 设当前位置为锚点 */
    public static KeyBinding anchorKey =
            new KeyBinding("key.yuhcore.anchor", Keyboard.KEY_END, "key.categories.yuhcore");

    /**
     * 循环切换点击模式（关 → 左键 → 右键 → 双击 → 长按右键 → 关）。
     *
     * 2.2.0 把原来「自动左键 / 自动右键 / 长按右键 / 切换间隔」四个键合并成这一个：
     * 字段名改了（clickLeftKey → clickModeKey），但 **I18n 键名刻意保留 key.yuhcore.click.left**，
     * 因为 Forge 是按 I18n 键名读写 options.txt 的，改 ID 会让老玩家自定义的键位整体失效。
     */
    public static KeyBinding clickModeKey =
            new KeyBinding("key.yuhcore.click.left", Keyboard.KEY_LBRACKET, "key.categories.yuhcore");

    public static void register() {
        ClientRegistry.registerKeyBinding(toggleKey);
        ClientRegistry.registerKeyBinding(configKey);
        ClientRegistry.registerKeyBinding(anchorKey);
        ClientRegistry.registerKeyBinding(clickModeKey);
    }

    @SubscribeEvent
    public void onKeyInput(InputEvent.KeyInputEvent event) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.world == null || mc.player == null) {
            return;
        }
        // 聊天框 / GUI 打开时按键会先被输入框吃掉；这里再挡一层，
        // 避免打字时误按 Insert 开关追踪、误按 End 改锚点。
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
            // 按 End 就是「在这里重新设锚点」，顺手确保锚点模式是开的
            Config.anchorMode = true;
            AnchorManager.setAnchor(mc.player);
        }

        if (configKey.isPressed()) {
            mc.displayGuiScreen(new GuiConfigScreen(mc.currentScreen));
        }
    }
}
