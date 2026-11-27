package com.example.mobtracker;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.MovementInput;
import net.minecraft.util.MovementInputFromOptions;
import net.minecraft.util.math.MathHelper;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

/**
 * 自动跟随调度：
 * 1. 优先用 Baritone 官方 follow(Predicate) —— 成熟 A* 寻路、自动跳跃、避障
 * 2. 没有 Baritone 时降级到内置简易跟随（直线 + 卡住侧移）
 *
 * 两种方式的切换都做了状态机管理，避免每 tick 重复调用 follow/cancel。
 */
public class AutoFollow {
    private static MovementInput originalInput = null;
    private static FollowInput followInput = null;
    private static EntityPlayerSP lastPlayer = null;

    /** 上一次是否已经在进行跟随，用于检测开启/关闭的边沿 */
    private static boolean wasFollowing = false;
    /** 当前用的是 Baritone(true) 还是内置跟随(false)，供 HUD 显示 */
    public static boolean usingBaritone = false;
    /** 当前是否真的在跟随，供 HUD 显示 */
    public static boolean following = false;
    /** 当前是否在用内置游泳跟随（目标是水下生物） */
    public static boolean swimming = false;
    /** Baritone follow 是否已经发起过，避免模式切换时漏发或重复重置 */
    private static boolean baritoneStarted = false;
    /**
     * 当前是否处于“自由视角”跟随：角色照常朝目标移动，但不接管玩家镜头。
     * 每 tick 由 shouldFreeLook() 刷新，渲染帧与移动输入都读它，避免重复反射。
     */
    public static boolean freeLookActive = false;

    /**
     * 决定是否自由视角。
     * mode=1 强制自由；mode=2 强制跟随；mode=0 跟随 Baritone 的 freelook 设置
     * （没装 Baritone 时 isFreelook() 返回 false，即保持旧的锁定视角行为）。
     */
    private static boolean shouldFreeLook() {
        if (Config.followFreeLook == 1) {
            return true;
        }
        if (Config.followFreeLook == 2) {
            return false;
        }
        return BaritoneBridge.isFreelook();
    }

    // ---- 逐帧平滑视角：tick 只有 20Hz，直接改 yaw 会看起来一顿一顿 ----
    private static float targetYaw;
    private static float targetPitch;
    private static boolean hasTargetRotation = false;
    private static long lastRenderNanos = 0L;

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.START) {
            return;
        }

        Minecraft mc = Minecraft.getMinecraft();
        EntityPlayerSP player = mc.player;

        // 跟随是“粘性”的：只要用户没主动关（G 键）且玩家还活着，就一直保持。
        // 刻意不检查这些瞬时状态，它们都会误把 Baritone 掐断：
        //   - mc.currentScreen / 窗口焦点：Baritone 本来就支持后台寻路（聊天框、失焦继续追）
        //   - EntityTracker.tracked.isEmpty()：小半径下目标会短暂出扫描范围，但 Baritone
        //     的 follow 谓词会自己在世界里找匹配实体，不依赖这个列表；用它判断会一卡一停
        boolean wantFollow = EntityTracker.enabled && Config.autoFollow
                && player != null && !player.isDead;

        if (!wantFollow) {
            stopAll();
            return;
        }

        // 每 tick 刷新一次自由视角状态（mode=0 时会读 Baritone 的 freelook 设置）
        freeLookActive = shouldFreeLook();

        // ---- 水下场景改用内置游泳跟随 ----
        // Baritone 1.12.2 的寻路不会主动下潜（okIfWater 只管建造，assumeWalkOnWater 是水面行走），
        // 而且玩家自己潜入水中时它也直接停摆。这两种情况都交给内置跟随：按深度 Shift 下潜 / Space 上浮。
        EntityLivingBase nearest = EntityTracker.tracked.isEmpty()
                ? null : EntityTracker.tracked.get(0);
        boolean waterTarget = EntityTracker.isAquatic(nearest);
        // player.inWater 是处理完水的浮力后更新的，入水当 tick 就会为真
        boolean needSwim = waterTarget || player.isInWater();

        // ---- 优先使用 Baritone（仅限玩家与目标都不在水里） ----
        boolean wantBaritone = BaritoneBridge.isAvailable() && !needSwim;
        if (wantBaritone) {
            if (!usingBaritone && wasFollowing) {
                // 从内置游泳切回 Baritone：先撤掉输入注入并复位内置状态
                restore(player);
                lastPlayer = null;
                followInput = null;
                hasTargetRotation = false;
                lastRenderNanos = 0L;
            }
            usingBaritone = true;
            swimming = false;
            following = true;
            // 只在"开始跟随"时调用一次 follow，避免反复重置寻路
            if (!baritoneStarted) {
                BaritoneBridge.follow(BaritoneBridge.buildFilter());
                baritoneStarted = true;
            }
            wasFollowing = true;
            return;
        }

        // ---- 内置跟随（玩家/目标在水里，或没有 Baritone 时的降级） ----
        if (usingBaritone && wasFollowing) {
            BaritoneBridge.cancel(); // 从 Baritone 切过来时先取消
            baritoneStarted = false;
            // Baritone 取消后它的输入注入可能残留，先换回一份干净的原版输入。
            // 否则 followBuiltIn 会把 Baritone 的输入对象当成 originalInput 存下来，
            // 之后 restore 把它放回去，玩家就一直停在原地。
            MovementInputFromOptions clean = new MovementInputFromOptions(mc.gameSettings);
            player.movementInput = clean;
            originalInput = clean;
            lastPlayer = player;
            followInput = null;
        }
        usingBaritone = false;
        swimming = needSwim;
        wasFollowing = true;
        // 内置跟随依赖 tracked 列表选目标，列表空时只停步、不取消跟随状态
        followBuiltIn(player, mc);
    }

    /**
     * 逐帧平滑视角。
     * ClientTick 只有 20Hz，在那里直接写 rotationYaw 会天然一顿一顿；
     * 这里按真实帧间隔做指数插值，帧率越高越顺滑，效果接近 Baritone 的镜头控制。
     */
    @SubscribeEvent
    public void onRenderTick(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.START) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        EntityPlayerSP player = mc.player;
        if (player == null || player.isDead || !following || usingBaritone || !hasTargetRotation) {
            lastRenderNanos = 0L;
            return;
        }

        // 自由视角：镜头完全交给玩家，这里一帧都不写 yaw/pitch/head。
        // 移动仍然照常（FollowInput 会把目标方向投影到玩家当前朝向），所以追怪不受影响。
        // 注意必须重置 lastRenderNanos，否则从自由视角切回时第一帧 dt 会是巨大的累计值。
        if (freeLookActive) {
            lastRenderNanos = 0L;
            return;
        }

        long now = System.nanoTime();
        float dt = lastRenderNanos == 0L
                ? 1.0F / 60.0F
                : (now - lastRenderNanos) / 1000000000.0F;
        lastRenderNanos = now;
        dt = MathHelper.clamp(dt, 0.001F, 0.1F);

        // 跟随速度配置现在控制“ responsiveness”，数值越大越快贴近目标朝向
        float responsiveness = MathHelper.clamp((float) Config.followRotationSpeed * 0.8F, 2.0F, 14.0F);
        float yawAlpha = 1.0F - (float) Math.exp(-dt * responsiveness);
        float yawDiff = MathHelper.wrapDegrees(targetYaw - player.rotationYaw);
        player.rotationYaw = MathHelper.wrapDegrees(player.rotationYaw
                + MathHelper.clamp(yawDiff * yawAlpha, -8.0F, 8.0F));

        // 俯仰用更慢的插值，水上/水下会自然看向目标，不会突然抬头低头
        float pitchAlpha = 1.0F - (float) Math.exp(-dt * responsiveness * 0.65F);
        float pitchDiff = targetPitch - player.rotationPitch;
        player.rotationPitch = MathHelper.clamp(player.rotationPitch
                + MathHelper.clamp(pitchDiff * pitchAlpha, -5.0F, 5.0F), -85.0F, 85.0F);

        float headDiff = MathHelper.wrapDegrees(player.rotationYaw - player.rotationYawHead);
        float headAlpha = 1.0F - (float) Math.exp(-dt * responsiveness * 0.7F);
        player.rotationYawHead = MathHelper.wrapDegrees(player.rotationYawHead
                + MathHelper.clamp(headDiff * headAlpha, -6.0F, 6.0F));
    }

    /** 停止一切跟随：Baritone + 内置输入注入 */
    private static void stopAll() {
        if (wasFollowing) {
            BaritoneBridge.cancel();
            baritoneStarted = false;
            wasFollowing = false;
        }
        following = false;
        swimming = false;
        freeLookActive = false;
        hasTargetRotation = false;
        lastRenderNanos = 0L;
        Minecraft mc = Minecraft.getMinecraft();
        restore(mc.player);
    }

    // ---------------- 内置简易跟随（无 Baritone 时的回退） ----------------

    private static void followBuiltIn(EntityPlayerSP player, Minecraft mc) {
        if (player != lastPlayer) {
            restore(lastPlayer);
            originalInput = player.movementInput;
            lastPlayer = player;
            followInput = null;
        }

        if (EntityTracker.tracked.isEmpty()) {
            following = false;
            hasTargetRotation = false;
            restore(player);
            return;
        }
        EntityLivingBase target = EntityTracker.tracked.get(0);
        if (target == null || target.isDead) {
            following = false;
            hasTargetRotation = false;
            restore(player);
            return;
        }

        if (!(player.movementInput instanceof FollowInput)) {
            if (originalInput == null) {
                originalInput = player.movementInput;
            }
            if (followInput == null) {
                followInput = new FollowInput(mc.gameSettings);
            }
            player.movementInput = followInput;
        }

        double dx = target.posX - player.posX;
        double dz = target.posZ - player.posZ;
        double dy = target.posY - player.posY;
        double horizontal = Math.sqrt(dx * dx + dz * dz);

        // 只记录目标朝向，真正转动放到 RenderTick 里逐帧插值。
        // 20Hz 的 ClientTick 直接写 yaw 会天然“一顿一顿”，再怎么调系数也像掉帧。
        targetYaw = (float) (Math.atan2(dz, dx) * 180.0D / Math.PI) - 90.0F;
        targetPitch = (float) (-Math.atan2(dy, Math.max(0.5D, horizontal)) * 180.0D / Math.PI);
        targetPitch = MathHelper.clamp(targetPitch, -30.0F, 30.0F);
        hasTargetRotation = true;

        followInput.target = target;
        followInput.player = player;
        followInput.stopDistance = (float) Config.followStopDistance;
        followInput.autoJump = Config.autoJump;
        following = true;
    }

    /** 关闭跟随时把玩家原本的输入对象放回去 */
    private static void restore(EntityPlayerSP player) {
        if (player != null && player.movementInput instanceof FollowInput) {
            // 模式切换时 originalInput 可能已被清掉，用一份新的原版输入兜底，
            // 避免玩家输入对象永久卡在 FollowInput 上
            player.movementInput = originalInput != null ? originalInput
                    : new MovementInputFromOptions(Minecraft.getMinecraft().gameSettings);
            originalInput = null;
        }
        followInput = null;
    }

    /**
     * 自定义移动输入：先跑原版逻辑，再覆盖成自动跟随。仅在 Baritone 不可用时启用。
     */
    public static class FollowInput extends MovementInputFromOptions {
        private EntityLivingBase target;
        private EntityPlayerSP player;
        private float stopDistance = 1.8F;
        private boolean autoJump = true;
        private int stuckTicks;
        private double lastX;
        private double lastZ;
        private int strafeDir = 1;
        /** 水中上浮 / 下潜的锁存状态，带迟滞，避免临界深度反复跳变 */
        private boolean swimUp;
        private boolean swimDown;

        public FollowInput(GameSettings settings) {
            super(settings);
        }

        @Override
        public void updatePlayerMoveState() {
            super.updatePlayerMoveState();

            if (target == null || player == null || target.isDead || player.isDead) {
                return;
            }

            float dist = player.getDistance(target);
            if (dist <= stopDistance) {
                // 接近目标时平滑收油，不要突然从全速切到 0
                moveForward += (0.0F - moveForward) * 0.35F;
                moveStrafe += (0.0F - moveStrafe) * 0.35F;
                return;
            }

            // 卡住检测（和视角模式无关，先算出来供侧移使用）
            if (lastX == 0.0D && lastZ == 0.0D) {
                lastX = player.posX;
                lastZ = player.posZ;
            }
            double movedSq = (player.posX - lastX) * (player.posX - lastX)
                    + (player.posZ - lastZ) * (player.posZ - lastZ);
            lastX = player.posX;
            lastZ = player.posZ;

            if (movedSq < 0.0001D) {
                stuckTicks++;
            } else {
                stuckTicks = 0;
            }
            if (stuckTicks > 32) {
                strafeDir = -strafeDir;
                stuckTicks = 8;
            }

            // 接近目标时逐渐减速，避免来回过冲造成的抖动
            float throttle = MathHelper.clamp((dist - stopDistance) / 2.0F, 0.35F, 1.0F);

            // 目标的世界方向（水平面单位向量）
            double dx = target.posX - player.posX;
            double dz = target.posZ - player.posZ;
            double horiz = Math.sqrt(dx * dx + dz * dz);
            double nx = horiz > 1.0E-4D ? dx / horiz : 0.0D;
            double nz = horiz > 1.0E-4D ? dz / horiz : 0.0D;

            float wantedForward;
            float wantedStrafe;
            if (AutoFollow.freeLookActive) {
                // 自由视角：镜头不转，把目标的世界方向投影到玩家当前朝向的前 / 右轴。
                // 这样无论玩家看向哪里，角色都能游向目标——和 Baritone freelook 的行为一致。
                // MC 约定：rotationYaw=0 朝 +Z；前进向量=(-sin,cos)，右移向量=(cos,sin)。
                float yawRad = player.rotationYaw * 0.017453292F;
                float sinY = MathHelper.sin(yawRad);
                float cosY = MathHelper.cos(yawRad);
                wantedForward = (float) (nx * -sinY + nz * cosY) * throttle;
                wantedStrafe = (float) (nx * cosY + nz * sinY) * throttle;
            } else {
                // 锁定视角：镜头已经对准目标，直接朝前走即可
                wantedForward = throttle;
                wantedStrafe = 0.0F;
            }

            // 卡住时叠加侧移（相对玩家当前朝向），并全部做渐变避免硬切
            if (stuckTicks > 8) {
                wantedStrafe += 0.45F * strafeDir;
            }
            moveForward += (wantedForward - moveForward) * 0.25F;
            moveStrafe += (wantedStrafe - moveStrafe) * 0.2F;

            if (player.isInWater()) {
                // 水中按目标深度上浮 / 下潜，带迟滞：
                // 超过 0.8 格才启动，回到 0.25 格内才松开，避免临界点反复跳变。
                double dy = target.posY - player.posY;
                if (!swimUp && dy > 0.8D) {
                    swimUp = true;
                } else if (swimUp && dy < 0.25D) {
                    swimUp = false;
                }
                if (!swimDown && dy < -0.8D) {
                    swimDown = true;
                } else if (swimDown && dy > -0.25D) {
                    swimDown = false;
                }
                jump = swimUp;
                sneak = swimDown;
            } else {
                swimUp = false;
                swimDown = false;
                if (autoJump && player.onGround && (player.collidedHorizontally
                        || stuckTicks > 12
                        || target.posY > player.posY + 0.6D)) {
                    jump = true;
                }
            }
        }
    }
}
