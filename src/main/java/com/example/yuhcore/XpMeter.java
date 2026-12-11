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
 * 唯一的手动清零入口仍是 /expclear（{@link #reset()}，清零经验统计）。
 */
public class XpMeter {

    private static final long RATE_UPDATE_MS = 1000L;
    private static final long MIN_SPAN_MS = 60000L;
    /** 单 tick 最多计入 5000ms：防系统休眠 / 长卡顿之后一次性灌入天文数字 */
    private static final long MAX_TICK_GAP_MS = 5000L;
    /** 进服预热窗口：3 秒（60 tick）。这段时间只对齐基准，不计时也不累计经验 */
    private static final int WARMUP_TICKS = 60;
    /** HUD 括号里「最近一次增量」的显示保持时长：3 秒，够看清又不会挂着陈旧数字 */
    private static final long GAIN_SHOW_MS = 3000L;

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
    /**
     * 最近一次经验变化发生的时刻（nanoTime），配合 {@link #GAIN_SHOW_MS} 让括号显示几秒。
     * <p>
     * 不能靠「每 tick 都赋值 lastGain」来表现增量：经验变化是稀疏事件，绝大多数 tick 的 delta 恒为 0，
     * 无条件赋值会让括号只在变化的那一帧亮一下、下一帧就被 0 覆盖，看起来就是「一闪而过」。
     */
    private static long lastGainNanos;
    private static long windowXp;

    /**
     * 是否已经产生过一次有效数据。
     * 有符号累加后 windowXp 可能被扣回 0（死亡掉级后重新练），
     * 若继续用「windowXp > 0」当「有无数据」，玩家死一次 HUD 就会闪成「无数据」，会被当成 bug。
     * 所以「有无数据」与「数值大小」解耦，只有 reset() 才置 false。
     */
    private static boolean hasData;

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

    /**
     * 最近一次经验变化量（有符号）。超过 {@link #GAIN_SHOW_MS} 没有新变化就返回 0，
     * 由渲染层决定不画括号 —— 否则括号会永久挂着一个几小时前的旧数字。
     */
    public static long getLastGain() {
        if (lastGain == 0L || lastGainNanos == 0L) {
            return 0L;
        }
        long ageMs = (System.nanoTime() - lastGainNanos) / 1000000L;
        return ageMs <= GAIN_SHOW_MS ? lastGain : 0L;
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
        return hasData;
    }

    /** 唯一的清零入口：/expclear。 */
    public static void reset() {
        trackedKey = null;
        activeMs = 0L;
        lastSampleNanos = 0L;
        lastRateCalcActiveMs = 0L;
        lastTotal = 0L;
        lastGain = 0L;
        lastGainNanos = 0L;
        windowXp = 0L;
        hasData = false;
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
        // 1.12.2 单人按 Esc 暂停时 runTick 仍在跑、ClientTickEvent 照发，
        // 不排除暂停的话「在线活跃时长」就名不副实（多人 Esc 不暂停世界，这里自然是 false）。
        boolean paused = mc.isGamePaused();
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

        // 有符号累加、下限 0：只加不减会让「死亡掉级后重新练回来」「服务器插件重置等级」
        // 这几千点被重复记账，是「永久虚高」的另一半根，光靠进服预热治不到。
        windowXp = Math.max(0L, windowXp + delta);
        // 只在真有变化时更新（有符号：掉级记负数）：
        // delta 为 0 的 tick 占了绝大多数，若每 tick 都赋值，括号只亮一帧就被 0 覆盖 —— 就是「一闪而过」。
        if (delta != 0L) {
            lastGain = delta;
            lastGainNanos = System.nanoTime();
        }
        // 「从无数据变成有数据」这一瞬要立刻算一次，否则 HUD 会先顶着 0.00 停将近一秒。
        boolean firstData = delta > 0L && !hasData;
        if (delta > 0L) {
            hasData = true;
        }
        // 其余一律走下面的 1000ms 节流：rate 每秒只更新一次。
        // 曾经这里无条件调 refreshRate()，导致每加一点经验数字就重算一次，HUD 一直在跳。

        if (paused || lastSampleNanos == 0L) {
            // 暂停期间分母冻结，但基准照推，避免解除暂停的那一 tick 被灌进一大段时长
            lastSampleNanos = now;
            if (firstData) {
                lastRateCalcActiveMs = activeMs;
                refreshRate();
            }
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

        if (firstData || activeMs - lastRateCalcActiveMs >= RATE_UPDATE_MS) {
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
        Config.markJoined(key);
    }

    /**
     * 会话 key：
     * "sp:&lt;存档文件夹名&gt;" 或 "srv:&lt;服务器 host（不含端口）小写&gt;"。
     *
     * **单人分支必须排前面**：{@code Minecraft.currentServerData} 只在
     * {@code GuiConnecting} 调 {@code setServerData} 时写入，{@code loadWorld()} 不会清它 ——
     * 「进过 A 服 → 回主菜单 → 开单人存档」时它仍然非 null，先判联网就会把存档算成 srv:A，
     * 该存档永远等不到首次清零，还会和 A 服共用标记。
     *
     * 联网 key 只看 host、丢掉端口：BC / Velocity 群组服大厅 :25565 → 游戏服 :25566，
     * 带端口会让每跳一次子服就判成「新服务器」→ 反复自动清零，统计永远停在 0.x。
     * 也不能用全局布尔 —— 换第二个服时同样需要「首次清零」。
     */
    private static String serverKey(Minecraft mc) {
        if (mc.getIntegratedServer() != null) {
            String folder = mc.getIntegratedServer().getFolderName();
            if (folder != null && !folder.isEmpty()) {
                return "sp:" + folder;
            }
        }
        if (mc.getCurrentServerData() != null) {
            return "srv:" + normalizeHost(mc.getCurrentServerData().serverIP);
        }
        return "sp:unknown";
    }

    /** 把 "play.example.com:25565" / "[::1]:25565" 归一成 "play.example.com" / "[::1]" */
    private static String normalizeHost(String raw) {
        if (raw == null) {
            return "unknown";
        }
        String host = raw.trim();
        if (host.isEmpty()) {
            return "unknown";
        }
        if (host.startsWith("[")) {
            // IPv6 字面量：[地址]:端口 —— 方括号内的冒号是地址的一部分，不能当成端口分隔符
            int close = host.indexOf(']');
            if (close > 0) {
                host = host.substring(0, close + 1);
            }
        } else {
            int colon = host.indexOf(':');
            if (colon > 0) {
                host = host.substring(0, colon);
            }
        }
        return host.toLowerCase(Locale.ROOT);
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
