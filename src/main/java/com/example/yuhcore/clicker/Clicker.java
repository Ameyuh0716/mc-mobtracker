package com.example.yuhcore.clicker;

import com.example.yuhcore.Config;
import com.example.yuhcore.GuiConfigScreen;
import com.example.yuhcore.GuiMobSelector;
import com.example.yuhcore.GuiPresetScreen;
import com.example.yuhcore.KeyBindings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.gui.GuiChat;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.Entity;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * 连点器状态机（原 AutoClick 模组的核心逻辑）。
 *
 * 与旧版的三点差异：
 * 1. 不再有任何聊天栏提示 → 触发键只改状态，状态由 HUD 反映；
 * 2. 不再自己持有 Configuration → 配置全部走 {@link Config}，避免两个 Configuration 互相覆盖；
 * 3. 不再画 HUD → 由 RenderHandler 用单一 y 游标统一绘制（两处绘制必然叠字）。
 *
 * 仍在 ClientTick 里轮询键位边沿（而不是 InputEvent + isPressed），因为这样 GUI 打开时也能响应，
 * 这是用户既有的使用习惯。
 */
public final class Clicker {

    public static final Clicker INSTANCE = new Clicker();

    private static final int IDX_LEFT = 0;
    private static final int IDX_RIGHT = 1;
    private static final int IDX_HOLD = 2;
    private static final int IDX_SPEED = 3;

    private static final String DEFAULT_INTERVALS = "10,20,40,100,200";

    private final boolean[] prevKeys = new boolean[4];

    private boolean autoLeft;
    private boolean autoRight;
    private boolean holdRight;
    private boolean holdApplied;

    private int leftCooldown;
    private int rightCooldown;

    private int intervalIndex = 1;
    private int[] intervals = new int[]{10, 20, 40, 100, 200};
    private boolean showHud = true;

    /** 上一 tick 的维度，用来在切维度时释放长按状态 */
    private int lastDimension = Integer.MIN_VALUE;

    private Method rightClickMethod;

    private Clicker() {
    }

    /* ---------------- 状态查询（HUD 用） ---------------- */

    public boolean isAutoLeft() {
        return autoLeft;
    }

    public boolean isAutoRight() {
        return autoRight;
    }

    public boolean isHoldRight() {
        return holdRight;
    }

    public boolean isHudEnabled() {
        return showHud;
    }

    /** 是否需要在 HUD 上占行 */
    public boolean isAnyActive() {
        return autoLeft || autoRight || holdRight;
    }

    public int getIntervalIndex() {
        return intervalIndex;
    }

    public int getIntervalCount() {
        return intervals.length;
    }

    /* ---------------- 配置 ---------------- */

    public void applyConfig(String csv, int index, boolean hud) {
        List<Integer> parsed = new ArrayList<Integer>();
        if (csv != null) {
            String[] parts = csv.split("[,;\\s]+");
            for (String part : parts) {
                if (part == null || part.isEmpty()) {
                    continue;
                }
                try {
                    int value = Integer.parseInt(part.trim());
                    if (value > 0 && !parsed.contains(value)) {
                        parsed.add(value);
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }
        if (parsed.isEmpty()) {
            for (String part : DEFAULT_INTERVALS.split(",")) {
                parsed.add(Integer.parseInt(part));
            }
        }
        int[] values = new int[parsed.size()];
        for (int i = 0; i < values.length; i++) {
            values[i] = parsed.get(i);
        }
        this.intervals = values;
        int safe = index;
        if (safe < 0) {
            safe = 0;
        }
        if (safe >= values.length) {
            safe = values.length - 1;
        }
        this.intervalIndex = safe;
        this.showHud = hud;
        this.leftCooldown = 0;
        this.rightCooldown = 0;
    }

    public int currentTicks() {
        if (intervals.length == 0) {
            return 20;
        }
        int ticks = intervals[intervalIndex];
        return ticks < 1 ? 1 : ticks;
    }

    public String currentLabel() {
        return label(currentTicks());
    }

    public static String label(int ticks) {
        double seconds = ticks / 20.0D;
        if (seconds == Math.floor(seconds)) {
            return (int) seconds + "s";
        }
        return seconds + "s";
    }

    /* ---------------- Tick ---------------- */

    /**
     * 事件总线入口：ClientProxy 注册的是本类的 INSTANCE，所以订阅方法必须长在实例上。
     * 相位固定 START（与 EntityTracker 的 END 无关，互不干扰）。
     */
    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.START) {
            return;
        }
        tick(Minecraft.getMinecraft());
    }

    public void tick(Minecraft mc) {
        pollKeys(mc);

        if (mc.player == null || mc.world == null || mc.playerController == null) {
            leftCooldown = 0;
            rightCooldown = 0;
            releaseHold(mc);
            lastDimension = Integer.MIN_VALUE;
            return;
        }

        if (mc.player.dimension != lastDimension) {
            lastDimension = mc.player.dimension;
            releaseHold(mc);
        }

        // GUI 打开时不要一直替玩家按住右键（否则关掉界面后右键还黏着）
        if (mc.currentScreen != null) {
            releaseHold(mc);
        }

        boolean blockedByOwnGui = isOwnGui(mc.currentScreen);
        int interval = currentTicks();

        if (autoLeft && !blockedByOwnGui) {
            if (leftCooldown <= 0) {
                doLeftClick(mc);
                leftCooldown = interval - 1;
            } else {
                leftCooldown--;
            }
        } else {
            leftCooldown = 0;
        }

        if (autoRight && !blockedByOwnGui) {
            if (rightCooldown <= 0) {
                doRightClick(mc);
                rightCooldown = interval - 1;
            } else {
                rightCooldown--;
            }
        } else {
            rightCooldown = 0;
        }

        // GUI 打开时不要按住右键：这里不再调用 applyHoldRight，否则同一 tick 又会把右键按下去
        if (mc.currentScreen == null) {
            applyHoldRight(mc);
        }
    }

    private void pollKeys(Minecraft mc) {
        boolean downLeft = isDown(KeyBindings.clickLeftKey);
        boolean downRight = isDown(KeyBindings.clickRightKey);
        boolean downHold = isDown(KeyBindings.clickHoldKey);
        boolean downSpeed = isDown(KeyBindings.clickSpeedKey);
        // 聊天框要挡；本模组自己的界面（含白名单 GuiTextField）也要挡：
        // 否则在输入框里打 [ ] ; 会静默翻转连点器状态，关掉 GUI 后突然开始连点，最难归因。
        boolean typing = isChatScreen(mc.currentScreen) || isOwnGui(mc.currentScreen);

        if (!typing) {
            if (downLeft && !prevKeys[IDX_LEFT]) {
                autoLeft = !autoLeft;
                leftCooldown = 0;
            }
            if (downRight && !prevKeys[IDX_RIGHT]) {
                autoRight = !autoRight;
                rightCooldown = 0;
                if (autoRight && holdRight) {
                    // 互斥保留，但不再发聊天提示
                    holdRight = false;
                    releaseHold(mc);
                }
            }
            if (downHold && !prevKeys[IDX_HOLD]) {
                holdRight = !holdRight;
                if (holdRight && autoRight) {
                    autoRight = false;
                    rightCooldown = 0;
                }
                if (!holdRight) {
                    releaseHold(mc);
                }
            }
            if (downSpeed && !prevKeys[IDX_SPEED]) {
                nextInterval();
            }
        }

        prevKeys[IDX_LEFT] = downLeft;
        prevKeys[IDX_RIGHT] = downRight;
        prevKeys[IDX_HOLD] = downHold;
        prevKeys[IDX_SPEED] = downSpeed;
    }

    private void nextInterval() {
        if (intervals.length <= 0) {
            return;
        }
        intervalIndex = (intervalIndex + 1) % intervals.length;
        leftCooldown = 0;
        rightCooldown = 0;
        // 只落这一项，避免为一个下标重写整份配置
        Config.clickIntervalIndex = intervalIndex;
        Config.saveClickIntervalIndex();
    }

    /* ---------------- 实际点击 ---------------- */

    private void doLeftClick(Minecraft mc) {
        EntityPlayerSP player = mc.player;
        RayTraceResult trace = mc.objectMouseOver;
        if (trace != null) {
            if (trace.typeOfHit == RayTraceResult.Type.ENTITY && trace.entityHit != null) {
                Entity target = trace.entityHit;
                mc.playerController.attackEntity(player, target);
            } else if (trace.typeOfHit == RayTraceResult.Type.BLOCK) {
                BlockPos pos = trace.getBlockPos();
                if (pos != null && !mc.world.isAirBlock(pos)) {
                    mc.playerController.clickBlock(pos, trace.sideHit);
                }
            }
        }
        player.swingArm(EnumHand.MAIN_HAND);
    }

    private void doRightClick(Minecraft mc) {
        try {
            rightClickMethod().invoke(mc);
        } catch (Throwable ignored) {
        }
    }

    private Method rightClickMethod() {
        Method method = rightClickMethod;
        if (method == null) {
            method = resolveRightClick();
            method.setAccessible(true);
            rightClickMethod = method;
        }
        return method;
    }

    /** 生产环境用 srg 名 func_147121_ag，开发环境用 rightClickMouse；两个都试 */
    private static Method resolveRightClick() {
        try {
            return ObfuscationReflectionHelper.findMethod(Minecraft.class, "func_147121_ag", void.class);
        } catch (Throwable ignored) {
            return ObfuscationReflectionHelper.findMethod(Minecraft.class, "rightClickMouse", void.class);
        }
    }

    /**
     * 长按右键：用 KeyBinding 的状态模拟按住。
     * 玩家自己物理按住时不接管，否则「松开后仍保持按下」的经典 bug 就会出现。
     */
    private void applyHoldRight(Minecraft mc) {
        if (mc.gameSettings == null || mc.gameSettings.keyBindUseItem == null) {
            return;
        }
        int code = mc.gameSettings.keyBindUseItem.getKeyCode();
        if (holdRight) {
            if (isPhysicallyDown(code)) {
                holdApplied = false;
                return;
            }
            KeyBinding.setKeyBindState(code, true);
            holdApplied = true;
        } else if (holdApplied) {
            KeyBinding.setKeyBindState(code, false);
            holdApplied = false;
        }
    }

    public void releaseHold(Minecraft mc) {
        if (!holdApplied) {
            return;
        }
        if (mc.gameSettings != null && mc.gameSettings.keyBindUseItem != null) {
            KeyBinding.setKeyBindState(mc.gameSettings.keyBindUseItem.getKeyCode(), false);
        }
        holdApplied = false;
    }

    /** 玩家是否真的按着这个键 */
    private static boolean isPhysicallyDown(int code) {
        if (code < 0) {
            int button = -code - 100;
            return button >= 0 && button <= 7 && Mouse.isButtonDown(button);
        }
        return code != 0 && Keyboard.isKeyDown(code);
    }

    /** 本模组自己的三个界面：点「保存」「切换方案」时不要顺手打到背后的方块/怪 */
    private static boolean isOwnGui(GuiScreen screen) {
        return screen instanceof GuiConfigScreen
                || screen instanceof GuiPresetScreen
                || screen instanceof GuiMobSelector;
    }

    private static boolean isChatScreen(GuiScreen screen) {
        if (screen == null) {
            return false;
        }
        if (screen instanceof GuiChat) {
            return true;
        }
        // 某些客户端（整合包）会把聊天框换成自己的实现，按类名兜一层
        String name = screen.getClass().getName();
        return name.endsWith("GuiChat") || name.contains("ChatScreen") || name.contains("ChatBox");
    }

    private static boolean isDown(KeyBinding key) {
        if (key == null) {
            return false;
        }
        return isPhysicallyDown(key.getKeyCode());
    }
}
