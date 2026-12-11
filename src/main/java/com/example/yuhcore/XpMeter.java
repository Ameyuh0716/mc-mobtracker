package com.example.yuhcore;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.util.Locale;

/**
 * 经验统计：每 tick 采样累计经验点增量，换算成每分钟获取量。
 *
 * 口径：「累计经验 ÷ 在线活跃时长」。分母下限 1 分钟（避免单次击杀把数值顶上天）。
 *
 * 与 2.0.0 的三处关键差异：
 * 1. 计时不再用墙钟 {@code currentTimeMillis()}，改为 {@code System.nanoTime()} 累加活跃毫秒，
 *    且只在对局内的 tick 上累加 —— 下线 1 小时，分母不涨（否则 rate 被永久稀释）；
 * 2. 进服预热窗口（前 60 tick / 3 秒）只对齐采样基准、绝不累加增量：
 *    {@code SPacketSetExperience} 是进服后 1~5 tick 才异步到达的，过早对齐照样会被
 *    「重新灌入的几千经验」污染成永久偏高的 phantom delta；
 * 3. 每个服务器/单人存档首次进服自动清零一次（见 {@link #handleSessionStart(Minecraft)}）。
 *
 * 唯一的手动清零入口仍是 /expclear（{@link #reset()}，同时清 {@link DamageMeter}）。
 */
public class XpMeter {

    private static final long RATE_UPDATE_MS = 1000L;
    private static final long MIN_SPAN_MS = 60000L;
    /** 单 tick 最多计入 5000ms：防系统休眠 / 长卡顿之后一次性灌入天文数字 */
    private static final long MAX_TICK_GAP_MS = 5000L;
    /** 进服预热窗口：3 秒（60 tick）。这段时间只对齐基准，不计时也不累计经验 */
    private static final int WARMUP_TICKS = 60;

    /** 仅用于识别角色/维度切换后重新对齐采样基准，不再触发清零。 */
    private static String trackedKey;

    /** 在线活跃毫秒数（仅在对局内的 tick 上推进） */
    private static long activeMs;
    /** 上一次采样时刻（nanoTime）。0 = 尚未建立基准，下一次有效采样时设定。 */
    private static long lastSampleNanos;
    /** 上一次刷新 rate 时的 activeMs，用于 1000ms 节流 */
    private static long lastRateCalcActiveMs;

    private static long lastTotal;
    private static long lastGain;
    private static long windowXp;

    private static double ratePerMinute;

    /**
     * 会话去重标志：一次进服只判定一次「是否首次」。
     * 注意：{@link #reset()} 刻意不复位它 —— 清零是清数据，不是开新会话；
     * 若复位就会在下一 tick 再判一次「首次进服」，形成反复清零。
     * 只有离开对局（player/world 为 null）时才回落为 false。
     */
    private static boolean sessionInit;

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

    /** 本次统计周期已经走过的「在线活跃」秒数。 */
    public static double getWindowSeconds() {
        return activeMs / 1000.0D;
    }

    public static boolean isFresh() {
        return windowXp > 0L;
    }

    /** 唯一的清零入口：/expclear（同时清 {@link DamageMeter}）。 */
    public static void reset() {
        trackedKey = null;
        activeMs = 0L;
        lastSampleNanos = 0L;
        lastRateCalcActiveMs = 0L;
        lastTotal = 0L;
        lastGain = 0L;
        windowXp = 0L;
        ratePerMinute = 0.0D;
        // sessionInit 不在这里复位，理由见字段注释
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        EntityPlayer player = mc.player;
        if (player == null || mc.world == null) {
            // 不在对局里：会话结束，停止累加计时，累计值保留。
            sessionInit = false;
            lastSampleNanos = 0L;
            return;
        }

        if (!sessionInit) {
            // 会话起点统一在 ClientTick(END) 判定：
            // 不能用 PlayerLoggedInEvent（服务端事件，多人服永不派发给客户端），
            // 也不能订阅任何网络事件（包里全是 srg 名，且时序不可控）。
            sessionInit = true;
            handleSessionStart(mc);
        }

        long now = System.nanoTime();
        boolean warmup = player.ticksExisted < WARMUP_TICKS;
        long total = totalPoints(player);

        String key = player.getUniqueID().toString() + "@" + player.dimension;
        if (!key.equals(trackedKey)) {
            // 换角色 / 换维度 / 刚清零：只把采样基准对齐到新值，累计经验与计时保留。
            trackedKey = key;
            lastTotal = total;
            lastSampleNanos = now;
            return;
        }

        if (warmup) {
            // 预热期：只对齐基准 + 推进计时基准，绝不 windowXp += delta
            lastTotal = total;
            lastSampleNanos = now;
            return;
        }

        long delta = total - lastTotal;
        lastTotal = total;

        if (delta > 0L) {
            windowXp += delta;
            lastGain = delta;
        }
        // delta <= 0（升级换算法、消耗经验、服务端回退）只对齐基准，不减累计值。

        if (lastSampleNanos == 0L) {
            lastSampleNanos = now;
            return;
        }
        long deltaMs = (now - lastSampleNanos) / 1000000L;
        if (deltaMs < 0L) {
            deltaMs = 0L;
        } else if (deltaMs > MAX_TICK_GAP_MS) {
            deltaMs = MAX_TICK_GAP_MS;
        }
        lastSampleNanos = now;
        activeMs += deltaMs;

        if (activeMs - lastRateCalcActiveMs >= RATE_UPDATE_MS) {
            lastRateCalcActiveMs = activeMs;
            refreshRate();
        }
    }

    /**
     * 每服务器（或每个单人存档）首次进服自动清零一次。
     *
     * 必须静默：直接调 reset()，绝不走 {@code ClientCommandHandler} 派发 ——
     * 早期 mc.player 可能为 null 会 NPE，而且会往聊天栏塞消息，
     * 违背 README「不发送任何聊天指令」的承诺（这行也确实是本地消息，但观感同样要干净）。
     *
     * 顺序必须是「先清零成功，再写标记」：写标记失败时下次进服会重试，
     * 最坏情况多清一次（幂等），而不是漏清。
     */
    private static void handleSessionStart(Minecraft mc) {
        if (!Config.autoClearOnJoin) {
            return;
        }
        String key = serverKey(mc);
        if (Config.hasJoined(key)) {
            return;
        }
        reset();
        DamageMeter.reset();
        Config.markJoined(key);
    }

    /**
     * 会话 key：
     * "srv:&lt;服务器地址小写&gt;" 或 "sp:&lt;存档文件夹名&gt;"。
     * 不能用全局布尔 —— 换第二个服时同样需要「首次清零」。
     */
    private static String serverKey(Minecraft mc) {
        if (mc.getCurrentServerData() != null) {
            String ip = mc.getCurrentServerData().serverIP;
            return "srv:" + (ip == null ? "unknown" : ip.toLowerCase(Locale.ROOT));
        }
        if (mc.getIntegratedServer() != null) {
            String folder = mc.getIntegratedServer().getFolderName();
            if (folder != null && !folder.isEmpty()) {
                return "sp:" + folder;
            }
        }
        return "sp:unknown";
    }

    private static void refreshRate() {
        long span = Math.max(activeMs, MIN_SPAN_MS);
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
