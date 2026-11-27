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

    /** 停止一切跟随：Baritone + 内置输入注入 */
    private static void stopAll() {
        if (wasFollowing) {
            BaritoneBridge.cancel();
            baritoneStarted = false;
            wasFollowing = false;
        }
        following = false;
        swimming = false;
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
            restore(player);
            return;
        }
        EntityLivingBase target = EntityTracker.tracked.get(0);
        if (target == null || target.isDead) {
            following = false;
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
        float targetYaw = (float) (Math.atan2(dz, dx) * 180.0D / Math.PI) - 90.0F;
        float diff = MathHelper.wrapDegrees(targetYaw - player.rotationYaw);
        float maxTurn = (float) Config.followRotationSpeed;
        player.rotationYaw += MathHelper.clamp(diff, -maxTurn, maxTurn);
        player.rotationYawHead = player.rotationYaw;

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
                moveForward = 0.0F;
                moveStrafe = 0.0F;
                return;
            }

            moveForward = 1.0F;
            moveStrafe = 0.0F;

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

            if (stuckTicks > 8) {
                moveStrafe = 0.55F * strafeDir;
                if (stuckTicks > 32) {
                    strafeDir = -strafeDir;
                    stuckTicks = 8;
                }
            }

            if (player.isInWater()) {
                // 水中：按目标深度决定上浮/下潜。岸边的自动跳跃逻辑在这里必须关掉，
                // 否则一边按 Shift 下潜一边跳，会一直被顶回水面。
                double dy = target.posY - player.posY;
                sneak = dy < -0.6D;
                jump = dy > 0.6D;
            } else if (autoJump && (player.collidedHorizontally
                    || stuckTicks > 12
                    || target.posY > player.posY + 0.6D)) {
                jump = true;
            }
        }
    }
}
