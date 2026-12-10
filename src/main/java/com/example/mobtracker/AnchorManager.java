package com.example.mobtracker;

import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;

/**
 * 锚点模式：把玩家当前位置记为“刷新点”，当前追踪目标被击杀/消失后先回锚点，
 * 到达后再继续追怪。
 *
 * 状态流：IDLE（未启用） → FOLLOW（追怪） → RETURNING（回锚点） → FOLLOW。
 *
 * Baritone 的 follow(Predicate) 原本会在整个世界找匹配实体，导致 HUD 没显示、
 * 人却追出去很远。锚点模式下把谓词锁定到 lockedTarget 这一只，
 * “当前追踪目标”才是明确的，才能准确判断它被击杀的时机。
 */
public final class AnchorManager {
    public enum State { IDLE, FOLLOW, RETURNING }

    public static State state = State.IDLE;
    public static boolean hasAnchor = false;
    public static double anchorX = 0.0D;
    public static double anchorY = 0.0D;
    public static double anchorZ = 0.0D;
    /** 设锚时所在维度；换维度后旧坐标无意义，直接丢弃，避免跨世界乱走 */
    public static int anchorDimension = 0;

    /** 当前锁定的目标；Baritone 谓词只认这一只 */
    public static EntityLivingBase lockedTarget = null;
    /** 回锚原因，供 HUD 显示 */
    public static String returnReason = "";

    private AnchorManager() {
    }

    /** 把玩家当前位置设为锚点，并立刻进入追怪状态 */
    public static void setAnchor(EntityPlayer player) {
        if (player == null) {
            return;
        }
        anchorX = player.posX;
        anchorY = player.posY;
        anchorZ = player.posZ;
        anchorDimension = player.dimension;
        hasAnchor = true;
        state = State.FOLLOW;
        lockedTarget = null;
        returnReason = "";
    }

    public static void clearAnchor() {
        hasAnchor = false;
        state = State.IDLE;
        lockedTarget = null;
        returnReason = "";
    }

    /** 关闭追踪时只清状态，保留锚点坐标，重新开启可继续用 */
    public static void resetOnDisable() {
        state = State.IDLE;
        lockedTarget = null;
        returnReason = "";
    }

    public static boolean isReturning() {
        return state == State.RETURNING;
    }

    public static double distanceToAnchor(EntityPlayer player) {
        if (player == null || !hasAnchor) {
            return 0.0D;
        }
        double dx = player.posX - anchorX;
        double dy = player.posY - anchorY;
        double dz = player.posZ - anchorZ;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** 手动/自动触发回锚点 */
    public static void forceReturn(String reason) {
        if (!Config.anchorMode || !hasAnchor) {
            return;
        }
        state = State.RETURNING;
        lockedTarget = null;
        returnReason = reason == null ? "" : reason;
    }

    /**
     * 每 tick 由 AutoFollow 调用，推进状态机。
     * 返回 true 表示本 tick 应走“回锚点”分支。
     */
    public static boolean tick(EntityPlayer player) {
        if (!Config.anchorMode || !hasAnchor || player == null) {
            state = State.IDLE;
            lockedTarget = null;
            returnReason = "";
            return false;
        }

        // 换维度后旧坐标无意义：丢弃锚点，避免朝主世界坐标死走
        if (player.dimension != anchorDimension) {
            clearAnchor();
            return false;
        }

        if (state == State.IDLE) {
            state = State.FOLLOW;
            return false;
        }

        if (state == State.RETURNING) {
            if (distanceToAnchor(player) <= Config.anchorReturnDistance) {
                state = State.FOLLOW;
                lockedTarget = null;
                returnReason = "";
                return false;
            }
            return true;
        }

        // FOLLOW：目标被击杀 / 从世界消失 → 回锚点
        //
        // 顺序很重要：必须先判 isTargetGone，再判 matchesConfig。
        // matchesConfig 对 isDead 的实体直接返回 false，先执行它会把 lockedTarget
        // 清成 null，导致 isTargetGone 的守卫条件恒假、forceReturn 永远不触发
        // ——「击杀后不回锚」就是这么来的（v1.2.0 及以前）。
        if (lockedTarget != null && isTargetGone(lockedTarget, player)) {
            forceReturn("目标已击杀");
            return true;
        }
        // 目标还活着但已不符合当前配置（玩家改了白名单/类型）：静默解锁，重新挑目标，
        // 这种情况不该触发回锚，否则改一次配置就白跑一趟。
        if (lockedTarget != null && !EntityTracker.matchesConfig(lockedTarget)) {
            lockedTarget = null;
        }
        // 半径只是“以锚点为中心搜怪”的范围，不做硬性活动边界：
        // 否则目标站在圈边时会出现“追到边界→回家→再追”的循环，永远杀不掉。
        // 人跑远了由 J 手动撤回，或等目标消失后自动回家。
        return false;
    }

    /** 目标死亡、从世界移除或切换世界都视为“当前目标已结束” */
    private static boolean isTargetGone(EntityLivingBase target, EntityPlayer player) {
        if (target.isDead) {
            return true;
        }
        if (target.world != player.world) {
            return true;
        }
        // 客户端收到 destroy entity 包后实体会从 loadedEntityList 移除。
        // loadedEntityList.contains 是线性扫描，RPG 服实体多时每 4 tick 一次也会造成
        // 周期性小卡顿；降到每 16 tick（约 0.8 秒）一次，对"击杀后回锚"的体感无影响。
        if ((player.ticksExisted & 15) == 0
                && !player.world.loadedEntityList.contains(target)) {
            return true;
        }
        return false;
    }
}
