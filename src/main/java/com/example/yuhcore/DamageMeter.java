package com.example.yuhcore;

import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.world.World;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.util.List;

/**
 * 每秒伤害统计（DPS）：总伤害 ÷ 在线活跃总秒数。
 *
 * 采集口径（纯客户端，多人服也有效）：
 * 1. 只看血量差分 —— 每 tick 对附近的 {@link EntityLivingBase} 记录一次血量，
 *    下一 tick 的「上一 tick 血量 − 当前血量」就是这一 tick 掉的血；
 * 2. 每次掉血必须能找到归属证据，否则认为是别的玩家 / 环境造成的伤害，不计入
 *    （这是客户端拿不到伤害来源的唯一出路）。证据有两档，由 {@code Config.dmgAttributionMode} 选：
 *    - 0 = 严格：5 tick 内「准星对着它 + 左键」，或 30 tick 内「主手弓拉弦 + 准星对着它」；
 *    - 1 = 战斗窗口（默认）：在「严格」的基础上，只要该实体仍在交战窗口内
 *      （{@code dmgCombatWindowTicks}）且离玩家不超过 {@code dmgCombatRange}，
 *      它掉血就算我们的 —— 用来覆盖技能/法术、DoT 后续跳数这类没有准星证据的伤害；
 * 3. 服务端事件（LivingHurtEvent / LivingDamageEvent / StatList.DAMAGE_DEALT）在多人服上
 *    要么不派发给客户端、要么恒为 0，所以一个都不用。
 *
 * 计时口径与 {@link XpMeter} 一致：{@code System.nanoTime()} 单调累加，只在对局内的 tick
 * 上累加，每 tick 增量钳制 5000ms；进服前 60 tick 预热期不计时（避免把进服加载算进分母）。
 * 分母下限 1 秒（「每秒伤害」的语义使然，与经验的 60 秒下限不同）。
 *
 * 清零入口与经验统一：{@code /expclear} 与「每服务器首次进服」都会同时清 {@code XpMeter}
 * 和本类，不额外提供 /dmgclear。
 */
public class DamageMeter {

    private static final long RATE_UPDATE_MS = 1000L;
    /** 分母下限：1 秒。单次击杀不应被 60 秒下限稀释（这一点和经验不同）。 */
    private static final long MIN_SPAN_MS = 1000L;
    /** 单 tick 最多计入 5000ms：系统休眠 / 长时间卡顿后回来的那一 tick 绝不能算成 5 分钟在线 */
    private static final long MAX_TICK_GAP_MS = 5000L;
    /** 进服预热窗口：3 秒。这段时间只对齐基准，既不计时也不计伤 */
    private static final int WARMUP_TICKS = 60;
    /**
     * 伤害归属窗口：5 tick ≈ 250ms。
     * 链路是「打标 → 发包 → 服务端结算 → 元数据包回来 → 客户端读到血量变化」，约 1 + RTT/50 tick，
     * RTT ≥ 100ms 时差值就到 3，窗口卡 3 会把单次手动点击判掉。连点器/持续左键每 tick 重写标记，不受影响。
     */
    private static final int ATTRIBUTION_WINDOW_TICKS = 5;
    /**
     * 弓箭归属的等效窗口：30 tick（1.5 秒，覆盖箭矢飞行 + 命中延迟）。
     * 不能再长：松手后越久，别人对同一目标的伤害越容易被算到我们头上（多人 Boss 战里 DPS 虚高）。
     * attackTick 里存的是「到期 tick」，所以这里直接写 tickCounter + 30，判定与清理只比大小。
     */
    private static final int BOW_WINDOW_TICKS = 30;
    /** 小于这个值的血量变化视为抖动 / 浮点噪声 */
    private static final double MIN_DAMAGE = 0.001D;
    /** 只统计 32 格内的实体：再远就不可能是自己打的（有未过期归属的除外，见 sampleHealth） */
    private static final double MAX_RANGE_SQ = 32.0D * 32.0D;

    /** 在线活跃毫秒数（仅在对局内推进，下线/切服期间冻结） */
    private static long activeMs;
    /** 上一次采样时刻（nanoTime）；0 = 尚未建立基准，下一次有效采样时设定 */
    private static long lastSampleNanos;
    /** 上一次刷新 dps 时的 activeMs，用来做 1000ms 节流 */
    private static long lastRateCalcActiveMs;

    /** 单调 tick 计数（属于本类的时钟，不复用 player.ticksExisted） */
    private static int tickCounter;

    private static double totalDamage;
    /** 最近一次被归属到的命中伤害；四舍五入交给渲染层（getter 里取整） */
    private static double lastHitDamage;
    private static double dps;
    /**
     * 是否已经产生过有效数据。用累计值判断会在「打了一下又全被扣除」时闪成「无数据」，
     * 所以「有无数据」独立成标志，只有 reset() 才置 false。
     */
    private static boolean hasData;

    /** 上一 tick 血量 / 上一 tick 血量上限 / 最近一次攻击归属的 tick */
    private static final Int2FloatOpenHashMap lastHp = new Int2FloatOpenHashMap(64);
    private static final Int2FloatOpenHashMap lastMaxHp = new Int2FloatOpenHashMap(64);
    private static final Int2IntOpenHashMap attackTick = new Int2IntOpenHashMap(64);
    /** 已交战到期 tick：一旦我们对某实体归属成功过，窗口内它再掉血也算我们的 */
    private static final Int2IntOpenHashMap engagedExpire = new Int2IntOpenHashMap(64);

    /** 用来识别「换世界（换服/回主菜单再进）」，换实例时清空全部 map，防止内存与陈旧数据 */
    private static World lastWorld;

    public static double getDamagePerSecond() {
        return dps;
    }

    /**
     * 最近一次命中伤害，已四舍五入取整。
     * 内部按 double 存（半颗心=1 点不丢精度），取整只发生在读取这一层。
     */
    public static long getLastHitDamage() {
        return Math.round(lastHitDamage);
    }

    public static double getTotalDamage() {
        return totalDamage;
    }

    /** 本次统计周期已经走过的「在线」秒数（下线/挂机菜单期间不涨） */
    public static double getWindowSeconds() {
        return activeMs / 1000.0D;
    }

    public static boolean isFresh() {
        return hasData;
    }

    /** 清零：与 {@link XpMeter#reset()} 成对调用（/expclear、每服务器首次进服） */
    public static void reset() {
        activeMs = 0L;
        lastSampleNanos = 0L;
        lastRateCalcActiveMs = 0L;
        totalDamage = 0.0D;
        lastHitDamage = 0.0D;
        dps = 0.0D;
        hasData = false;
        clearEntityMaps();
        lastWorld = null;
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        // 必须只在 END 相位采集：START 相位世界里还是上一 tick 的快照
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        EntityPlayer player = mc.player;
        if (player == null || mc.world == null) {
            // 不在对局里：停止累加计时，累计值保留
            lastSampleNanos = 0L;
            return;
        }

        if (mc.world != lastWorld) {
            // 换了世界实例：旧实体的 id 全部失效，直接清空（比逐个校验便宜且不会漏）。
            // 同时把计时基准清零：过传送门/重连的加载间隔会被 MAX_TICK_GAP_MS 钳到 5000ms，
            // 不清基准就等于白送 5 秒分母。
            lastWorld = mc.world;
            clearEntityMaps();
            lastSampleNanos = 0L;
        }

        tickCounter++;

        // 归属证据：每 tick 记录「玩家正对着谁按左键 / 拉弓」
        recordAttackTarget(mc, player);

        boolean warmup = player.ticksExisted < WARMUP_TICKS;
        sampleHealth(mc, player, warmup);

        long now = System.nanoTime();
        // 1.12.2 单人按 Esc 暂停时 ClientTickEvent 照发，暂停期间不能推进活跃时长
        boolean paused = mc.isGamePaused();
        if (warmup || paused || lastSampleNanos == 0L) {
            // 预热期 / 暂停 / 首 tick：只推进基准，分母不吃这些时间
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
            refreshDps();
        }
    }

    /**
     * 攻击归属的主判据：准心命中 + 攻击输入。
     *
     * 客户端多人环境里 {@code AttackEntityEvent} 其实会触发
     * （{@code PlayerControllerMP.attackEntity} 会走 {@code attackTargetEntityWithCurrentItem}），
     * 但这里仍直接读 ray trace + 按键：延迟更低、且能覆盖弓（事件只在命中瞬间才有）。
     */
    private static void recordAttackTarget(Minecraft mc, EntityPlayer player) {
        RayTraceResult hit = mc.objectMouseOver;
        if (hit == null || hit.typeOfHit != RayTraceResult.Type.ENTITY) {
            return;
        }
        Entity target = hit.entityHit;
        if (target == null || target == player) {
            return;
        }
        // 两个通道各自判断，绝不能共用一个「左键没按下就 return」的早退，否则弓会被挡掉。
        // attackTick 存的是「到期 tick」：tickCounter 一旦超过它就作废，判定只看一个比较。
        boolean attackHeld = mc.gameSettings != null && mc.gameSettings.keyBindAttack != null
                && mc.gameSettings.keyBindAttack.isKeyDown();
        if (attackHeld) {
            markAttack(target.getEntityId(), tickCounter + ATTRIBUTION_WINDOW_TICKS);
        }
        // 弓：箭矢飞行 + 命中延迟，窗口 30 tick（只认「准星 + 左键」的话弓手 DPS≈0）。
        // 必须 !attackHeld：同一 tick 又按左键又拉弓时保留左键的短窗口，
        // 否则长窗口会把这段期间别人打的血量也一并算进来。
        if (!attackHeld && target instanceof EntityLivingBase && isBowing(mc, player)) {
            markAttack(target.getEntityId(), tickCounter + BOW_WINDOW_TICKS);
        }
    }

    /**
     * 到期 tick 合并：取较大值，{@code Math.max} 不会把已有的长窗口（弓/上一 tick 的标记）顶短。
     * fastutil 的 Int2IntOpenHashMap 没有 getOrDefault，自己判 containsKey。
     */
    private static void markAttack(int entityId, int expireTick) {
        int merged = attackTick.containsKey(entityId)
                ? Math.max(attackTick.get(entityId), expireTick)
                : expireTick;
        attackTick.put(entityId, merged);
    }

    private static boolean isBowing(Minecraft mc, EntityPlayer player) {
        if (mc.gameSettings == null || mc.gameSettings.keyBindUseItem == null
                || !mc.gameSettings.keyBindUseItem.isKeyDown()) {
            return false;
        }
        // 1.12.2 的 getHeldItemMainhand() 不会返回 null，空手是 EMPTY，必须用 isEmpty()
        net.minecraft.item.ItemStack held = player.getHeldItemMainhand();
        return held != null && !held.isEmpty() && held.getItem() instanceof net.minecraft.item.ItemBow;
    }

    /**
     * 补充信号：{@code PlayerControllerMP.attackEntity} 在客户端确实会走到
     * {@code EntityPlayer.attackTargetEntityWithCurrentItem}（Forge 在那里派发 AttackEntityEvent），
     * 所以手动点击和本模组连点器的点击都能收到 —— 这是比 keyBindAttack 更准的通道。
     *
     * 但单人居存档里集成服务端也会在同一根 {@code MinecraftForge.EVENT_BUS} 上派发一次，
     * 那个回调跑在服务端线程：必须用 world.isRemote 过滤掉，否则会和客户端线程并发读写 fastutil map。
     */
    @SubscribeEvent
    public void onAttackEntity(AttackEntityEvent event) {
        Entity target = event.getTarget();
        if (target == null || event.getEntityPlayer() == null
                || event.getEntityPlayer().world == null
                || !event.getEntityPlayer().world.isRemote) {
            return;
        }
        markAttack(target.getEntityId(), tickCounter + ATTRIBUTION_WINDOW_TICKS);
    }

    private static void sampleHealth(Minecraft mc, EntityPlayer player, boolean warmup) {
        List<Entity> entities = mc.world.loadedEntityList;
        // 索引 for：实体可能在本 tick 内被增删，for-each 会抛 ConcurrentModificationException
        for (int i = 0; i < entities.size(); i++) {
            Entity e = entities.get(i);
            if (!(e instanceof EntityLivingBase)) {
                continue;
            }
            if (e == player || e instanceof EntityPlayer) {
                continue;
            }
            if (e.getDistanceSq(player) > MAX_RANGE_SQ) {
                // 32 格外的普通实体不采样；但弓能打 30 格以上且箭矢有飞行延迟，
                // 若该 id 还挂着未过期的归属标记，就照常采样（否则远距离那一箭整段丢失）。
                if (!attackTick.containsKey(e.getEntityId())
                        || tickCounter > attackTick.get(e.getEntityId())) {
                    continue;
                }
            }
            EntityLivingBase living = (EntityLivingBase) e;
            int id = e.getEntityId();
            float hp = living.getHealth();
            float max = living.getMaxHealth();

            if (!lastHp.containsKey(id)) {
                // 首次进入视野：只记基准，绝不累计（否则上界变化会被当成一次掉血）
                lastHp.put(id, hp);
                lastMaxHp.put(id, max);
                continue;
            }

            float prevHp = lastHp.get(id);
            float prevMax = lastMaxHp.containsKey(id) ? lastMaxHp.get(id) : max;
            lastHp.put(id, hp);
            lastMaxHp.put(id, max);

            if (warmup) {
                continue; // 预热期只对齐基准
            }
            if (Math.abs(max - prevMax) > 0.0001F) {
                // 血量上限被改（DragonCore 一类 Boss 插件会动态改上限）→ 差分不可信，只对齐
                continue;
            }

            float delta = prevHp - hp;
            if (delta <= (float) MIN_DAMAGE) {
                // 回血 / 无敌帧 / 持平：只对齐基准
                continue;
            }
            // 归属：直接证据（准星 + 攻击键/弓）或 战斗窗口（已交战，见 dmgAttributionMode）
            boolean direct = attackTick.containsKey(id) && tickCounter <= attackTick.get(id);
            boolean engaged = Config.dmgAttributionMode == 1
                    && engagedExpire.containsKey(id) && tickCounter <= engagedExpire.get(id)
                    && e.getDistanceSq(player) <= Config.dmgCombatRange * Config.dmgCombatRange;
            if (!direct && !engaged) {
                // 既没有直接攻击证据，也不在交战窗口内 → 别人的伤害，丢弃
                continue;
            }
            // 战斗窗口（dmgAttributionMode=1）能覆盖：技能/法术伤害、持续伤害(DoT)的后续跳数、
            // 反应/反击类伤害、以及目标在你眼前被追击时的补刀 —— 只要它还在窗口内且在我们附近。
            // 覆盖不了：你从未直接归属过的目标（第一次技能命中必须靠准星+攻击键那次打标，
            // 或者该目标本来就在交战窗口里）、召唤物/宠物的伤害、超出 dmgCombatRange 的远程。
            // 代价：多人一起打同一目标时，别人造成的伤害会计到你头上（单人刷怪无此问题）。
            totalDamage += delta;
            lastHitDamage = delta;
            hasData = true;
            // 归属成功即续期交战时窗（取较大值，绝不让已有窗口被顶短）
            int engage = tickCounter + Config.dmgCombatWindowTicks;
            int prevEngage = engagedExpire.containsKey(id) ? engagedExpire.get(id) : 0;
            engagedExpire.put(id, Math.max(prevEngage, engage));
            // 立刻刷新一次，避免清零后第一秒显示「0.00（+8）」这种观感 bug；
            // 1000ms 节流只保留给空闲时的自然衰减。
            refreshDps();
        }

        pruneEntities(mc.world, warmup);
    }

    /**
     * 防内存膨胀 + 补刀：
     * 1. attackTick / engagedExpire 存的是到期 tick，`tickCounter > 到期` 即作废
     *    （只留窗口内的几条，不会随实体数无界增长）；
     * 2. 血量记录按「实体是否还在世界里」淘汰 —— 用 getEntityByID 做 O(1) 校验，
     *    再用数组快照避开「边遍历边删」；
     * 3. 淘汰前补一次「补刀」，但**只在实体还在世界里、且真的死了**时才补。
     *    `getEntityByID == null` 的含义是「不再被客户端跟踪」，它同时覆盖
     *    区块卸载、服务端停止跟踪（SPacketDestroyEntities，高频路径：打一下就走开）、
     *    跨维度/插件移除 —— 这些情况下怪还活着，补剩余血量会凭空刷出巨额假伤害。
     */
    private static void pruneEntities(World world, boolean warmup) {
        if (!attackTick.isEmpty()) {
            int[] attackIds = attackTick.keySet().toIntArray();
            for (int i = 0; i < attackIds.length; i++) {
                int id = attackIds[i];
                if (tickCounter > attackTick.get(id)) {
                    attackTick.remove(id);
                }
            }
        }
        if (!engagedExpire.isEmpty()) {
            int[] engagedIds = engagedExpire.keySet().toIntArray();
            for (int i = 0; i < engagedIds.length; i++) {
                int id = engagedIds[i];
                if (tickCounter > engagedExpire.get(id)) {
                    engagedExpire.remove(id);
                }
            }
        }
        if (lastHp.isEmpty()) {
            return;
        }
        int[] trackedIds = lastHp.keySet().toIntArray();
        for (int i = 0; i < trackedIds.length; i++) {
            int id = trackedIds[i];
            Entity e = world.getEntityByID(id);
            if (e == null) {
                // 只是离开了客户端的视野/跟踪范围（区块卸载、SPacketDestroyEntities、跨维度、
                // 插件秒删），无法区分「被杀」与「只是不再跟踪」——故意不补偿，否则会刷假伤害。
                lastHp.remove(id);
                lastMaxHp.remove(id);
                attackTick.remove(id);
                engagedExpire.remove(id);
                continue;
            }
            if (e.isDead || !e.isEntityAlive()) {
                // 安全网（基本不会触发）：实体死亡那一 tick，sampleHealth 通常已读到 hp=0 并全额计入，
                // lastHp 此时为 0，所以这里 remain 恒为 0。
                // 真正收不到的「秒删」场景走 e == null 分支 —— 那里刻意不补偿：
                // getEntityByID == null 也覆盖区块卸载/停止跟踪，补偿会刷出巨额假伤害。
                // ⚠️ 不要为了"救秒删"把 e == null 加进补偿条件，会重引历史 bug。
                float remain = lastHp.get(id);
                boolean ours = attackTick.containsKey(id) && tickCounter <= attackTick.get(id);
                if (!warmup && remain > (float) MIN_DAMAGE && ours) {
                    totalDamage += remain;
                    lastHitDamage = remain;
                    hasData = true;
                    refreshDps();
                }
            }
            lastHp.remove(id);
            lastMaxHp.remove(id);
            attackTick.remove(id);
            engagedExpire.remove(id);
        }
    }

    private static void clearEntityMaps() {
        lastHp.clear();
        lastMaxHp.clear();
        attackTick.clear();
        engagedExpire.clear();
    }

    private static void refreshDps() {
        long span = Math.max(activeMs, MIN_SPAN_MS);
        dps = totalDamage * 1000.0D / span;
    }
}
