package com.example.mobtracker;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

/**
 * 经验统计：每 tick 采样累计经验点增量，换算成每分钟获取量。
 *
 * 口径：「累计经验 ÷ 累计时长」，分母下限 1 分钟（避免单次击杀把数值顶上天）。
 * 累计时长从计时起点开始按墙钟一直走，没有任何冻结、暂停或超时重置；
 * 唯一的清零入口是 /expclear（{@link #reset()}）。
 */
public class XpMeter {

    private static final long RATE_UPDATE_MS = 1000L;
    private static final long MIN_SPAN_MS = 60000L;

    /** 仅用于识别角色/维度切换后重新对齐采样基准，不再触发清零。 */
    private static String trackedKey;

    /** 计时起点（墙钟毫秒）。0 = 尚未开始，下一次有效采样时设定。 */
    private static long startTime;

    private static long lastTotal;
    private static long lastGain;
    private static long windowXp;
    private static long lastRateCalcTime;

    private static double ratePerMinute;

    public static double getRatePerMinute() {
        return ratePerMinute;
    }

    public static long getLastGain() {
        return lastGain;
    }

    /** 本次统计周期累计到的经验点。 */
    public static long getWindowXp() {
        return windowXp;
    }

    /** 本次统计周期已经走过的秒数（连续计入，不暂停）。 */
    public static double getWindowSeconds() {
        if (startTime <= 0L) {
            return 0.0D;
        }
        return Math.max(0.0D, (System.currentTimeMillis() - startTime) / 1000.0D);
    }

    public static boolean isFresh() {
        return windowXp > 0L;
    }

    /** 唯一的清零入口：客户端 /expclear 命令。 */
    public static void reset() {
        trackedKey = null;
        startTime = 0L;
        lastTotal = 0L;
        lastGain = 0L;
        windowXp = 0L;
        lastRateCalcTime = 0L;
        ratePerMinute = 0.0D;
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        EntityPlayer player = mc.player;
        if (player == null || mc.world == null) {
            // 没有可读的玩家数据，本次跳过采样。
            // 注意：这里不清零、也不改 startTime —— 计时继续走墙钟，累计值保持。
            return;
        }

        long now = System.currentTimeMillis();
        if (startTime <= 0L) {
            startTime = now;
            lastRateCalcTime = now;
        }

        String key = player.getUniqueID().toString() + "@" + player.dimension;
        long total = totalPoints(player);

        if (!key.equals(trackedKey)) {
            // 换角色 / 换维度：只把采样基准对齐到新值，累计经验与计时起点全部保留。
            trackedKey = key;
            lastTotal = total;
            return;
        }

        long delta = total - lastTotal;
        lastTotal = total;

        if (delta > 0L) {
            windowXp += delta;
            lastGain = delta;
        }
        // delta <= 0（升级换算法、消耗经验、服务端回退）只对齐基准，不减累计值。

        if (now - lastRateCalcTime >= RATE_UPDATE_MS) {
            lastRateCalcTime = now;
            refreshRate(now);
        }
    }

    private static void refreshRate(long now) {
        long span = Math.max(now - startTime, MIN_SPAN_MS);
        ratePerMinute = windowXp * 60000.0D / span;
    }

    /** 与 EntityPlayer#xpBarCap 完全一致 */
    public static int xpBarCap(int level) {
        if (level >= 30) {
            return 112 + (level - 30) * 9;
        }
        if (level >= 15) {
            return 37 + (level - 15) * 5;
        }
        return 7 + level * 2;
    }

    public static long totalPoints(EntityPlayer player) {
        int level = player.experienceLevel;
        if (level < 0) {
            level = 0;
        }
        long base = 0L;
        for (int i = 0; i < level; i++) {
            base += xpBarCap(i);
        }
        return base + (long) Math.floor(player.experience * xpBarCap(level));
    }
}
