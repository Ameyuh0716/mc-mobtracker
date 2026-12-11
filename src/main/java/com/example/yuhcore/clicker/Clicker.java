package com.example.yuhcore.clicker;

import com.example.yuhcore.Config;
import com.example.yuhcore.GuiConfigScreen;
import com.example.yuhcore.GuiMobSelector;
import com.example.yuhcore.GuiPresetScreen;
import com.example.yuhcore.KeyBindings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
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
import java.util.Locale;

/**
 * 连点器状态机（原 AutoClick 模组的核心逻辑）。
 *
 * 2.2.0 起从「三个独立布尔 + 档位下标」改成「单个模式整数 + 单个秒数间隔」：
 * <ul>
 *   <li>模式：0=关 1=左键 2=右键 3=双击（左键 → 隔 1 tick → 右键）4=长按右键；</li>
 *   <li>间隔：配置里是一位小数的秒数，这里换算成 tick（0.1s = 2 tick，保证不丢精度）；</li>
 *   <li>一个键循环切模式，不再有单独的开关键。</li>
 * </ul>
 *
 * 仍在 ClientTick 里轮询键位边沿（而不是 InputEvent + isPressed），因为这样 GUI 打开时也能响应，
 * 这是用户既有的使用习惯；但只要有任何界面打开就整体不响应，避免在输入框里打字时翻转状态。
 */
public final class Clicker {

    public static final Clicker INSTANCE = new Clicker();

    /* ---------------- 模式常量（数值直接落进配置，顺序即 HUD 文案顺序，不要重排） ---------------- */

    public static final int MODE_OFF = 0;
    public static final int MODE_LEFT = 1;
    public static final int MODE_RIGHT = 2;
    public static final int MODE_DOUBLE = 3;
    public static final int MODE_HOLD = 4;
    public static final int MODE_COUNT = 5;

    /**
     * 双击模式的组周期下限：右键与下一次左键之间至少空 2 tick。
     * 否则 0.1s 档会变成「左、右、左、右」每 tick 一个包，20 发包/秒且没有任何额外收益。
     */
    private static final int DOUBLE_MIN_INTERVAL = 3;

    private boolean prevModeKey;

    /** 当前模式，见 MODE_* 常量 */
    private int mode = MODE_OFF;
    private boolean holdApplied;

    private int leftCooldown;
    private int rightCooldown;
    /** 双击子状态：>0 表示下一 tick 要补发右键（组周期仍由 leftCooldown 管） */
    private int secondClickDelay;

    /** 间隔（tick），2..6000；由配置里的秒数换算而来 */
    private int intervalTicks = 20;
    private boolean showHud = true;

    /** 上一 tick 的维度，用来在切维度时释放长按状态 */
    private int lastDimension = Integer.MIN_VALUE;

    private Method rightClickMethod;

    private Clicker() {
    }

    /* ---------------- 状态查询（HUD 用） ---------------- */

    public int getMode() {
        return mode;
    }

    public boolean isHudEnabled() {
        return showHud;
    }

    /** 是否需要在 HUD 上占行 */
    public boolean isAnyActive() {
        return mode != MODE_OFF;
    }

    public int getIntervalTicks() {
        return intervalTicks;
    }

    /* ---------------- 配置 ---------------- */

    /**
     * 把配置推给状态机。秒数先夹到 0.1~300.0、再换算成 tick（0.1s 恰好 2 tick，不丢精度）。
     * 任何一次改配置都清空冷却，避免用旧节奏点出下一发。
     */
    public void applyConfig(double seconds, int newMode, boolean hud) {
        this.intervalTicks = clampTicks((int) Math.round(clampSeconds(seconds) * 20.0D));
        this.mode = clampMode(newMode);
        this.showHud = hud;
        this.leftCooldown = 0;
        this.rightCooldown = 0;
        this.secondClickDelay = 0;
    }

    /** 0.1~300.0，一位小数；NaN 视为非法（GUI 的空串/半截输入最后会走到这里） */
    public static double clampSeconds(double seconds) {
        return Config.clampSeconds(seconds);
    }

    /** tick 硬下限 2（0.1s）、上限 6000（300s）：0s 会被夹到 0.1s，不做每 tick 连发 */
    public static int clampTicks(int ticks) {
        if (ticks < 2) {
            return 2;
        }
        return ticks > 6000 ? 6000 : ticks;
    }

    private static int clampMode(int value) {
        return value < 0 || value >= MODE_COUNT ? MODE_OFF : value;
    }

    /** 双击模式的组周期额外抬到 3 tick，给右键留出至少 2 tick 的空隙 */
    private int effectiveInterval() {
        if (mode == MODE_DOUBLE && intervalTicks < DOUBLE_MIN_INTERVAL) {
            return DOUBLE_MIN_INTERVAL;
        }
        return intervalTicks;
    }

    public String currentLabel() {
        return label(intervalTicks);
    }

    /** 一位小数秒；用 Locale.ROOT，否则德语区会把小数点写成逗号 */
    public static String label(int ticks) {
        return String.format(Locale.ROOT, "%.1fs", ticks / 20.0D);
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
            secondClickDelay = 0;
            releaseHold(mc);
            lastDimension = Integer.MIN_VALUE;
            return;
        }

        if (mc.player.dimension != lastDimension) {
            lastDimension = mc.player.dimension;
            releaseHold(mc);
        }

        // 任何界面打开时都不要替玩家按住右键（否则关掉界面后右键还黏着）
        if (mc.currentScreen != null) {
            releaseHold(mc);
        }

        boolean blockedByOwnGui = isOwnGui(mc.currentScreen);
        int interval = effectiveInterval();

        switch (mode) {
            case MODE_LEFT:
                if (blockedByOwnGui) {
                    leftCooldown = 0;
                    break;
                }
                if (leftCooldown <= 0) {
                    doLeftClick(mc);
                    leftCooldown = interval - 1;
                } else {
                    leftCooldown--;
                }
                break;
            case MODE_RIGHT:
                if (blockedByOwnGui) {
                    rightCooldown = 0;
                    break;
                }
                if (rightCooldown <= 0) {
                    doRightClick(mc);
                    rightCooldown = interval - 1;
                } else {
                    rightCooldown--;
                }
                break;
            case MODE_DOUBLE:
                // 组内两发：本 tick 左键、下一 tick 右键；每 tick 最多一个动作，不做补帧爆发
                if (blockedByOwnGui) {
                    leftCooldown = 0;
                    secondClickDelay = 0;
                    break;
                }
                if (leftCooldown > 0) {
                    leftCooldown--;
                }
                if (secondClickDelay > 0) {
                    secondClickDelay--;
                    if (secondClickDelay == 0) {
                        doRightClick(mc);
                    }
                }
                if (leftCooldown <= 0) {
                    doLeftClick(mc);
                    // 本 tick 已经点过，从下一 tick 才开始递减，组周期才正好等于 interval
                    leftCooldown = interval;
                    secondClickDelay = 1;
                }
                break;
            case MODE_HOLD:
                leftCooldown = 0;
                rightCooldown = 0;
                secondClickDelay = 0;
                break;
            default:
                leftCooldown = 0;
                rightCooldown = 0;
                secondClickDelay = 0;
                break;
        }

        // GUI 打开时不要按住右键：这里不再调用 applyHoldRight，否则同一 tick 又会把右键按下去
        if (mc.currentScreen == null) {
            applyHoldRight(mc);
        }
    }

    private void pollKeys(Minecraft mc) {
        boolean downMode = isDown(KeyBindings.clickModeKey);
        // 任何界面打开都算「在打字」：设置界面的输入框里打 '[' 绝不能顺手翻转连点状态。
        // 旧实现是 isChatScreen || isOwnGui 的白名单枚举，这次加了输入框，必须换成反向判断。
        boolean typing = mc.currentScreen != null;

        if (!typing && downMode && !prevModeKey) {
            mode = (mode + 1) % MODE_COUNT;
            leftCooldown = 0;
            rightCooldown = 0;
            secondClickDelay = 0;
            if (mode != MODE_HOLD) {
                // 从长按模式切走时立刻松手，不然右键会一直黏着
                releaseHold(mc);
            }
            // 只落这一项，避免为一个整数重写整份配置
            Config.clickMode = mode;
            Config.saveClickMode();
        }

        prevModeKey = downMode;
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
     * 长按右键：用 KeyBinding 的状态模拟按住（只在 MODE_HOLD 下生效）。
     * 玩家自己物理按住时不接管，否则「松开后仍保持按下」的经典 bug 就会出现。
     */
    private void applyHoldRight(Minecraft mc) {
        if (mc.gameSettings == null || mc.gameSettings.keyBindUseItem == null) {
            return;
        }
        int code = mc.gameSettings.keyBindUseItem.getKeyCode();
        if (mode == MODE_HOLD) {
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

    private static boolean isDown(KeyBinding key) {
        if (key == null) {
            return false;
        }
        return isPhysicallyDown(key.getKeyCode());
    }
}
