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
    /** 上一次交给 Baritone 的锁定目标；null 表示用的是通配谓词 */
    private static EntityLivingBase lastFilterTarget = null;

    // ---- 回锚点（Baritone goto）状态 ----
    /** 回锚点是否已交给 Baritone goto 接管 */
    private static boolean anchorGotoActive = false;
    /** 本次回锚已经过的 tick 数，用于超时判定 */
    private static int anchorGotoTicks = 0;
    /** 连续多少 tick 没有明显靠近，用于判定“卡住” */
    private static int anchorGotoStallTicks = 0;
    /** 上一 tick 记录的离锚距离 */
    private static double anchorGotoLastDist = Double.MAX_VALUE;
    /** 出发时的离锚距离，用于估算超时上限 */
    private static double anchorGotoStartDist = 0.0D;
    /** 本次回锚已经放弃 goto，纯粹用内置移动收尾（避免反复重试 goto 抖动） */
    private static boolean anchorGotoGaveUp = false;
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
            AnchorManager.resetOnDisable();
            stopAll();
            return;
        }

        // 每 tick 刷新一次自由视角状态（mode=0 时会读 Baritone 的 freelook 设置）
        freeLookActive = shouldFreeLook();

        // ---- 锚点模式状态机：目标被击杀/消失后先回家，到了再继续追 ----
        boolean returning = AnchorManager.tick(player);
        boolean anchored = Config.anchorMode && AnchorManager.hasAnchor;
        if (returning) {
            followAnchor(player, mc);
            return;
        }

        // 不在回锚：清掉 goto 留下的 goal/路径。
        // custom goal 不清会一直压在 follow 上面，导致“到家了却不追怪”。
        resetAnchorGoto();

        // 锁定目标只在“没有”的时候挑一次：从 HUD/框同一份列表里取最近的，
        // 避免 Baritone 追的怪和左上角显示的对不上。
        if (anchored && AnchorManager.lockedTarget == null && !EntityTracker.tracked.isEmpty()) {
            for (EntityLivingBase candidate : EntityTracker.tracked) {
                if (candidate != null && !candidate.isDead
                        && EntityTracker.matchesConfig(candidate)) {
                    AnchorManager.lockedTarget = candidate;
                    break;
                }
            }
        }

        // ---- 水下场景改用内置游泳跟随 ----
        // Baritone 1.12.2 的寻路不会主动下潜（okIfWater 只管建造，assumeWalkOnWater 是水面行走），
        // 而且玩家自己潜入水中时它也直接停摆。这两种情况都交给内置跟随：
        // 直接写 motionY 控制上浮下潜，水平移动保持全速（不用 Shift，见 applySwimMotion）。
        EntityLivingBase nearest = (anchored && AnchorManager.lockedTarget != null)
                ? AnchorManager.lockedTarget
                : (EntityTracker.tracked.isEmpty() ? null : EntityTracker.tracked.get(0));
        boolean waterTarget = EntityTracker.isAquatic(nearest);
        // 只有玩家真正下水（或已经贴到水边、马上要下水）才切内置游泳。
        // 旧版用 waterTarget 判断，导致玩家还在岸上就禁用 Baritone 退化成直线跟随，
        // 既不能绕障，又会在浅水边缘误触下潜锁存，表现就是"陆地龟速"。
        boolean nearWaterEdge = waterTarget && nearest != null
                && player.getDistanceSq(nearest) < 16.0D;
        boolean needSwim = player.isInWater() || nearWaterEdge;

        // ---- 优先使用 Baritone（玩家还在岸上时照常用它寻路到水边） ----
        // 锚点模式下还没挑到目标时不要启用 Baritone：它的通配谓词会自己找远处的怪，
        // 玩家没目标时应当停在锚点等刷新，而不是先跑出去。
        boolean wantBaritone = BaritoneBridge.isAvailable() && !needSwim
                && !(anchored && AnchorManager.lockedTarget == null);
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
            // 只在“开始跟随”或“锁定目标变化”时调用 follow，避免每 tick 重置寻路
            EntityLivingBase desiredLock = anchored ? AnchorManager.lockedTarget : null;
            if (!baritoneStarted || desiredLock != lastFilterTarget) {
                BaritoneBridge.cancel();
                baritoneStarted = false;
                lastFilterTarget = desiredLock;
                if (desiredLock != null) {
                    BaritoneBridge.follow(BaritoneBridge.buildLockedFilter(desiredLock));
                } else {
                    BaritoneBridge.follow(BaritoneBridge.buildFilter());
                }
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

    /** 停止一切跟随：Baritone follow / Baritone goto + 内置输入注入 */
    private static void stopAll() {
        if (wasFollowing) {
            BaritoneBridge.cancel();
            baritoneStarted = false;
            lastFilterTarget = null;
            wasFollowing = false;
        }
        resetAnchorGoto();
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
        EntityLivingBase target = (Config.anchorMode && AnchorManager.lockedTarget != null)
                ? AnchorManager.lockedTarget : EntityTracker.tracked.get(0);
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

        followInput.clearDestination();
        followInput.target = target;
        followInput.player = player;
        followInput.stopDistance = (float) Config.followStopDistance;
        followInput.autoJump = Config.autoJump;
        following = true;

        // 水下垂直控制直接写 motionY（见 applySwimMotion），这里必须保证
        // FollowInput 不会把 sneak 设成 true，否则水平速度会被压到 25%。
        applySwimMotion(player, target);
    }

    /**
     * 水下垂直运动：直接给 motionY 加速度，而不是靠按住 Shift 下潜。
     *
     * 原因：1.12.2 里 sneak=true 会把水平移动速度乘 0.25，玩家在水里
     * 一边按 Shift 一边前进就只剩四分之一速度，看起来就是"蠕动"。
     * 直接改 motionY 只影响垂直分量，水平全速保留。
     *
     * 带死区和迟滞：目标在 ±0.6 格内不施加垂直推力，靠水自身的阻尼缓慢
     * 停住；超过 0.6 格才加速，避免临近深度时上下反复抖动。
     */
    private static void applySwimMotion(EntityPlayerSP player, EntityLivingBase target) {
        if (!player.isInWater() || target == null || target.isDead) {
            return;
        }
        double dy = target.posY - player.posY;
        // 目标明显在上方/下方才推，中间 zone 交给水的阻尼自然减速
        float accel = 0.0F;
        if (dy > 0.6D) {
            accel = 0.055F;
        } else if (dy < -0.6D) {
            accel = -0.055F;
        }
        // 目标越远垂直方向推力越足，但封顶，防止瞬间窜出去
        accel *= MathHelper.clamp((float) Math.abs(dy) / 2.0F, 0.5F, 1.6F);

        // 平滑逼近期望垂直速度，不要在正负之间硬切。
        // 水下阻力较大，0.09~0.16 的 motionY 足以稳定上浮/下潜。
        float desiredVy = MathHelper.clamp(accel * 2.2F, -0.14F, 0.14F);
        player.motionY += (desiredVy - player.motionY) * 0.35F;
    }

    /**
     * 回锚点：优先交给 Baritone goto（A* 寻路，能绕墙、过门、爬梯、搭桥）。
     * 水下、没装 Baritone、goto 发起失败或中途卡住时，退回内置直线移动。
     *
     * 与 follow 的互斥：goto(custom goal) 和 follow 都是 Baritone 的 process，
     * 同时 active 会互相抢路径，所以切入 goto 前必须先 cancel follow；
     * 到达后也必须 stopGoTo，否则 custom goal 会压在 follow 上面。
     */
    private static void followAnchor(EntityPlayerSP player, Minecraft mc) {
        double dist = AnchorManager.distanceToAnchor(player);

        // 中途落水：Baritone 的寻路不会主动下潜，继续用它会僵在水面。
        // 立刻交回内置移动（它会直接改 motionY 上浮/下潜）。
        if (anchorGotoActive && player.isInWater()) {
            BaritoneBridge.stopGoTo();
            anchorGotoActive = false;
            anchorGotoGaveUp = true;
            usingBaritone = false;
            detachFromBaritone(player);
        }

        // ---- 1. 优先 Baritone goto（水下除外：Baritone 不会主动下潜） ----
        if (!anchorGotoGaveUp && !player.isInWater() && BaritoneBridge.supportsGoTo()) {
            if (!anchorGotoActive) {
                startAnchorGoto(player, dist);
            }
            if (anchorGotoActive && tickAnchorGoto(player)) {
                usingBaritone = true;
                swimming = false;
                following = true;
                wasFollowing = true;
                return;
            }
            // goto 已结束/卡住，继续往下用内置移动收尾
        }

        // ---- 2. 内置直线移动（无 Baritone / 在水中 / goto 已放弃） ----
        usingBaritone = false;
        // 回家途中也可能在水里，交给 applySwimMotionY 上浮下潜
        swimming = player.isInWater();
        wasFollowing = true;

        if (player != lastPlayer) {
            restore(lastPlayer);
            originalInput = player.movementInput;
            lastPlayer = player;
            followInput = null;
        }
        if (followInput == null) {
            followInput = new FollowInput(mc.gameSettings);
        }
        if (!(player.movementInput instanceof FollowInput)) {
            if (originalInput == null) {
                originalInput = player.movementInput;
            }
            player.movementInput = followInput;
        }

        double dx = AnchorManager.anchorX - player.posX;
        double dz = AnchorManager.anchorZ - player.posZ;
        double dy = AnchorManager.anchorY - player.posY;
        double horizontal = Math.sqrt(dx * dx + dz * dz);

        targetYaw = (float) (Math.atan2(dz, dx) * 180.0D / Math.PI) - 90.0F;
        targetPitch = (float) (-Math.atan2(dy, Math.max(0.5D, horizontal)) * 180.0D / Math.PI);
        targetPitch = MathHelper.clamp(targetPitch, -30.0F, 30.0F);
        hasTargetRotation = true;

        followInput.setDestination(AnchorManager.anchorX,
                AnchorManager.anchorY, AnchorManager.anchorZ);
        followInput.player = player;
        followInput.target = null;
        followInput.stopDistance = (float) Config.anchorReturnDistance;
        followInput.autoJump = Config.autoJump;
        following = true;

        applySwimMotionY(player, AnchorManager.anchorY);
    }

    /** 切到 Baritone goto：先撤掉 follow 和输入注入，再把控制权交出去 */
    private static void startAnchorGoto(EntityPlayerSP player, double dist) {
        BaritoneBridge.cancel();
        baritoneStarted = false;
        lastFilterTarget = null;
        restore(player);
        followInput = null;
        hasTargetRotation = false;
        lastRenderNanos = 0L;
        lastPlayer = player;
        usingBaritone = false;

        int range = (int) Math.max(1.0D, Math.round(Config.anchorReturnDistance));
        if (!BaritoneBridge.goTo(AnchorManager.anchorX, AnchorManager.anchorY,
                AnchorManager.anchorZ, range)) {
            anchorGotoGaveUp = true;
            return;
        }
        anchorGotoActive = true;
        anchorGotoTicks = 0;
        anchorGotoStallTicks = 0;
        anchorGotoStartDist = dist;
        anchorGotoLastDist = dist;
    }

    /** 推进 goto；返回 false 表示已退出 goto（到达失败/卡住/超时），调用方应走内置移动 */
    private static boolean tickAnchorGoto(EntityPlayerSP player) {
        anchorGotoTicks++;
        double dist = AnchorManager.distanceToAnchor(player);

        if (dist < anchorGotoLastDist - 0.5D) {
            anchorGotoLastDist = dist;
            anchorGotoStallTicks = 0;
        } else {
            anchorGotoStallTicks++;
        }

        // 卡住：10 秒没有实质靠近（绕远路/挖方块也可能触发，给得比较宽松）
        boolean stalled = anchorGotoStallTicks > 200;
        // 超时：15 秒基础 + 每格 0.4 秒，防止无解目标一直“在算路径”
        int timeout = 20 * 15 + (int) (anchorGotoStartDist * 8.0D);
        boolean overtime = anchorGotoTicks > timeout;
        // Baritone 自己结束了：到 GoalNear 范围内 AnchorManager 会先切 FOLLOW，
        // 能走到这里说明是放弃/无路径。
        // 前 5 tick 给个宽限：setGoalAndPath 后 process 可能还没被 PathingBehavior 选中，
        // isActive() 会短暂是 false，直接判失败会退化回每次都用内置移动。
        boolean finished = anchorGotoTicks > 5 && !BaritoneBridge.isGoingTo();

        if (!stalled && !overtime && !finished) {
            return true;
        }

        BaritoneBridge.stopGoTo();
        anchorGotoActive = false;
        anchorGotoGaveUp = true;
        usingBaritone = false;
        detachFromBaritone(player);
        return false;
    }

    /**
     * 从 Baritone 手里夺回控制权：换回一份干净的原版输入。
     *
     * Baritone 寻路时会把 player.movementInput 换成它自己的 override 对象。
     * 如果直接把这玩意儿存进 originalInput，关闭追踪时 restore 会把它放回去，
     * 玩家就永久停在原地（旧版 follow→内置 切换踩过同一个坑）。
     */
    private static void detachFromBaritone(EntityPlayerSP player) {
        MovementInputFromOptions clean = new MovementInputFromOptions(
                Minecraft.getMinecraft().gameSettings);
        player.movementInput = clean;
        originalInput = clean;
        lastPlayer = player;
        followInput = null;
        hasTargetRotation = false;
        lastRenderNanos = 0L;
    }

    /** 离开回锚状态时清掉 goto，避免 custom goal 压制随后的 follow */
    private static void resetAnchorGoto() {
        if (anchorGotoActive) {
            BaritoneBridge.stopGoTo();
        }
        anchorGotoActive = false;
        anchorGotoGaveUp = false;
        anchorGotoTicks = 0;
        anchorGotoStallTicks = 0;
        anchorGotoLastDist = Double.MAX_VALUE;
        anchorGotoStartDist = 0.0D;
    }

    /** 与生物版相同，只是目标高度来自坐标（回锚点用） */
    private static void applySwimMotionY(EntityPlayerSP player, double destY) {
        if (!player.isInWater()) {
            return;
        }
        double dy = destY - player.posY;
        float accel = 0.0F;
        if (dy > 0.6D) {
            accel = 0.055F;
        } else if (dy < -0.6D) {
            accel = -0.055F;
        }
        accel *= MathHelper.clamp((float) Math.abs(dy) / 2.0F, 0.5F, 1.6F);
        float desiredVy = MathHelper.clamp(accel * 2.2F, -0.14F, 0.14F);
        player.motionY += (desiredVy - player.motionY) * 0.35F;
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
        /** 回锚点时走坐标而不是实体（可以复用同一套油门/卡住/疾跑逻辑） */
        private boolean coordinateMode = false;
        private double destX;
        private double destY;
        private double destZ;
        private float stopDistance = 1.8F;
        private boolean autoJump = true;
        private int stuckTicks;
        private double lastX;
        private double lastZ;
        private int strafeDir = 1;
        /**
         * 渐变状态必须保存在自己的字段里，绝不能用 moveForward/moveStrafe 本身。
         * 原因：super.updatePlayerMoveState() 每次调用开头都会把这两个字段清零，
         * 如果直接 "moveForward += (want-move)*alpha"，每 tick 都从 0 起步，
         * 数值永远停在 want*alpha（约 0.22），达不到疾跑阈值 0.8，
         * 表现就是水中只能走路、疾跑瞬间被原版取消。
         */
        private float smoothForward;
        private float smoothStrafe;

        public FollowInput(GameSettings settings) {
            super(settings);
        }

        public void setDestination(double x, double y, double z) {
            this.destX = x;
            this.destY = y;
            this.destZ = z;
            this.coordinateMode = true;
            this.target = null;
            // 从追怪切到回家时清掉卡住计数，避免带着旧的侧移状态起步
            this.stuckTicks = 0;
            this.lastX = 0.0D;
            this.lastZ = 0.0D;
        }

        public void clearDestination() {
            this.coordinateMode = false;
        }

        @Override
        public void updatePlayerMoveState() {
            super.updatePlayerMoveState();

            if (player == null || player.isDead) {
                return;
            }
            if (!coordinateMode && (target == null || target.isDead)) {
                return;
            }
            double tx = coordinateMode ? destX : target.posX;
            double ty = coordinateMode ? destY : target.posY;
            double tz = coordinateMode ? destZ : target.posZ;

            double dist = player.getDistance(tx, ty, tz);
            if (dist <= stopDistance) {
                // 接近目标时平滑收油，不要突然从全速切到 0
                smoothForward += (0.0F - smoothForward) * 0.35F;
                smoothStrafe += (0.0F - smoothStrafe) * 0.35F;
                moveForward = smoothForward;
                moveStrafe = smoothStrafe;
                // 停下时立刻关掉疾跑，否则会冲过目标
                player.setSprinting(false);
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

            // 收油区间收窄到 1.2 格，下限 0.9 —— 关键：MC 要求 moveForward >= 0.8
            // 才会启动/维持疾跑，旧版 0.35/0.55 的下限让疾跑永远无法触发，
            // 全程只能走路，水里自然慢得像蠕动。
            float throttle = MathHelper.clamp((float) ((dist - stopDistance) / 1.2F), 0.9F, 1.0F);

            // 目标的世界方向（水平面单位向量）
            double dx = tx - player.posX;
            double dz = tz - player.posZ;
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
                // 自由视角下目标在侧面时投影出的 forward 会 < 0.8，原版会立刻取消
                // 疾跑（维持条件要求 moveForward >= 0.8）。这里把 forward 抬到阈值以上，
                // 同时按比例缩小 strafe，让合成方向仍大致指向目标，夹角只会略微收敛。
                // 目标在正侧/正后方（forward <= 0.1）时不强行处理，避免方向大乱。
                if (wantedForward > 0.1F && wantedForward < 0.85F) {
                    wantedStrafe *= wantedForward / 0.85F;
                    wantedForward = 0.85F;
                }
            } else {
                // 锁定视角：镜头已经对准目标，直接朝前走即可
                wantedForward = throttle;
                wantedStrafe = 0.0F;
            }

            // 卡住时叠加侧移（相对玩家当前朝向），并全部做渐变避免硬切。
            // 渐变写在自己的持久字段上，最后统一写入 moveForward/moveStrafe；
            // 直接写这两个字段会被下一 tick 的 super() 清零，导致永远加速不起来。
            if (stuckTicks > 8) {
                wantedStrafe += 0.45F * strafeDir;
            }
            smoothForward += (wantedForward - smoothForward) * 0.25F;
            smoothStrafe += (wantedStrafe - smoothStrafe) * 0.2F;
            moveForward = smoothForward;
            moveStrafe = smoothStrafe;

            if (player.isInWater()) {
                // 关键：绝对不要用 sneak 下潜。1.12.2 里潜行会把水平速度压到 25%，
                // 而且是疾跑的硬条件（onLivingUpdate 里 !isSneaking 才允许 sprint），
                // 这是水中"蠕动"的根源。垂直运动已由 applySwimMotion 直接写 motionY。
                sneak = false;
                jump = false;
                // 主动开启疾跑：原版只有在 keyBindSprint 按下时才 sprint，自动跟随
                // 没人按键，所以必须自己 setSprinting(true)。配合上面 0.9 的油门，
                // 满足 moveForward >= 0.8 后原版会维持疾跑，水中速度直接翻倍。
                // 饥饿值见底（<6）时 canSprint 为 false，原版会强制取消，属正常机制。
                if (!player.collidedHorizontally) {
                    player.setSprinting(true);
                }
                // 水里撞墙时给一点上浮帮助越过石头/水草。
                if (stuckTicks > 14) {
                    jump = true;
                }
            } else {
                // 陆地内置跟随同样需要疾跑（没有 Baritone 时），否则一路走路。
                sneak = false;
                if (!player.collidedHorizontally && moveForward > 0.8F) {
                    player.setSprinting(true);
                }
                if (autoJump && player.onGround && (player.collidedHorizontally
                        || stuckTicks > 12
                        || ty > player.posY + 0.6D)) {
                    jump = true;
                }
            }
        }
    }
}
