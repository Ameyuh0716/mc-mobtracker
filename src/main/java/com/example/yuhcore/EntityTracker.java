package com.example.yuhcore;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.EnumCreatureType;
import net.minecraft.entity.monster.IMob;
import net.minecraft.entity.passive.EntityAnimal;
import net.minecraft.entity.passive.EntityWaterMob;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.text.TextFormatting;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 核心追踪逻辑：每 tick 扫描附近的生物，按配置和距离筛选，保存当前目标列表。
 * 纯客户端实现，不发送任何聊天指令，因此完全绕开 Baritone 的 field_191308_b 问题。
 */
public class EntityTracker {
    public static boolean enabled = false;

    /** 当前锁定的目标（按距离排序） */
    public static final List<EntityLivingBase> tracked = new ArrayList<EntityLivingBase>();

    /** 诊断：最近一次扫描到的附近生物（注册名 -> 本地化名），用于在 HUD 上排查匹配问题 */
    public static final java.util.Map<String, String> nearbyNames =
            new java.util.LinkedHashMap<String, String>();

    /**
     * 白名单缓存。Baritone 的 follow 谓词会对世界里每个实体调用 matchesConfig，
     * 每 4 tick 还有一次全量扫描；如果在那里 split 字符串 + new HashSet，
     * 每秒会产生上万个短命对象，跑久了 GC 压力会把帧率拖垮。
     * 只有配置字符串真的变化时才重建。
     */
    private static String cachedWhitelistSource = null;
    private static Set<String> cachedWhitelist = java.util.Collections.<String>emptySet();

    /**
     * 每个 tick 都要判断一次白名单缓存是否有效。这里每次和 Config 字段比引用（O(1)），
     * 发现变化就清空缓存，下一轮由 buildWhitelist 重新解析。
     * 有了这一步，切换方案后不必等 tick 计数凑巧对上才生效，横竖都会在 4 tick 内刷新。
     */
    private static void ensureWhitelistCacheFresh() {
        String source = Config.customWhitelist;
        if (source == null) {
            source = "";
        }
        if (cachedWhitelistSource != null && !cachedWhitelistSource.equals(source)) {
            // Config.customWhitelist 在 GUI 里通常是新字符串，但为稳妥起见显式标记失效
            cachedWhitelistSource = null;
        }
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }

        // 多开同步：另一个客户端改过方案文件就让这边跟上（内部 1 秒节流，很便宜）
        MobPresets.pollExternalChanges();

        EntityPlayer player = Minecraft.getMinecraft().player;
        if (player == null || player.world == null) {
            tracked.clear();
            return;
        }

        if (!enabled) {
            if (!tracked.isEmpty()) {
                tracked.clear();
            }
            return;
        }

        // 每 4 tick 刷新一次目标，避免每帧扫描带来的性能开销
        if ((player.ticksExisted & 3) != 0) {
            return;
        }

        Set<String> whitelist = buildWhitelist();
        double radiusSq = Config.trackingRadius * Config.trackingRadius;

        // 锚点模式下以刷新点为中心扫怪；否则保持旧行为，以玩家为中心。
        double centerX = player.posX;
        double centerY = player.posY;
        double centerZ = player.posZ;
        // 维度也要对上：换世界后旧坐标无意义，不能拿它当扫描中心
        if (Config.anchorMode && AnchorManager.hasAnchor
                && AnchorManager.anchorDimension == player.dimension) {
            centerX = AnchorManager.anchorX;
            centerY = AnchorManager.anchorY;
            centerZ = AnchorManager.anchorZ;
        }

        List<EntityLivingBase> candidates = new ArrayList<EntityLivingBase>();
        AxisAlignedBB searchBox = new AxisAlignedBB(
                centerX - Config.trackingRadius, centerY - Config.trackingRadius, centerZ - Config.trackingRadius,
                centerX + Config.trackingRadius, centerY + Config.trackingRadius, centerZ + Config.trackingRadius);

        // 直接按活体生物取，不再把经验球/箭/矿车等全拉进来再逐个 instanceof
        List<EntityLivingBase> entities =
                player.world.getEntitiesWithinAABB(EntityLivingBase.class, searchBox);

        // 诊断表只有白名单模式的 HUD 会用，其它模式别为它做字符串查表
        nearbyNames.clear();
        if (Config.mobCategory == 3) {
            for (EntityLivingBase lv : entities) {
                if (lv != player && !lv.isDead && !(lv instanceof EntityPlayer)) {
                    String name = rawEntityName(lv);
                    if (!nearbyNames.containsKey(name)) {
                        nearbyNames.put(name, displayName(lv));
                    }
                }
            }
        }

        for (EntityLivingBase living : entities) {
            if (living == player || living.isDead) {
                continue;
            }
            // 跳过其他玩家，只追踪生物
            if (living instanceof EntityPlayer) {
                continue;
            }

            if (!matchesCategory(living, whitelist)) {
                continue;
            }

            double dx = living.posX - centerX;
            double dy = living.posY - centerY;
            double dz = living.posZ - centerZ;
            double distSq = dx * dx + dy * dy + dz * dz;
            if (distSq > radiusSq) {
                continue;
            }
            candidates.add(living);
        }

        // 最近的排前面，并限制最大数量
        final EntityPlayer finalPlayer = player;
        candidates.sort(new Comparator<EntityLivingBase>() {
            @Override
            public int compare(EntityLivingBase a, EntityLivingBase b) {
                return Double.compare(finalPlayer.getDistanceSq(a), finalPlayer.getDistanceSq(b));
            }
        });

        tracked.clear();
        int limit = Math.min(Config.maxTargets, candidates.size());
        for (int i = 0; i < limit; i++) {
            tracked.add(candidates.get(i));
        }
    }

    /**
     * 供跟随调度判断：目标是否在水里或属于水生生物。
     * Baritone 1.12.2 的寻路不会主动下潜，这类目标改由内置游泳跟随处理。
     */
    public static boolean isAquatic(EntityLivingBase entity) {
        return entity != null && !entity.isDead
                && (entity.isInWater() || entity instanceof EntityWaterMob);
    }

    /**
     * 供 Baritone 谓词复用：判断一个实体是否符合当前配置的类型/白名单过滤。
     * 只按类型匹配，不做距离判断（跟随时的距离由 Baritone 自己维护）。
     */
    public static boolean matchesConfig(Entity entity) {
        if (!(entity instanceof EntityLivingBase)) {
            return false;
        }
        EntityLivingBase living = (EntityLivingBase) entity;
        if (entity instanceof EntityPlayer || entity.isDead) {
            return false;
        }
        return matchesCategory(living, buildWhitelist());
    }

    /** 判断一个实体是否符合配置的类型过滤 */
    private static boolean matchesCategory(EntityLivingBase entity, Set<String> whitelist) {
        switch (Config.mobCategory) {
            case 1: // 敌对生物
                return entity instanceof IMob;
            case 2: // 中立 / 被动生物（含水生生物：1.12.2 的鱿鱼是 EntityWaterMob，不是 EntityAnimal）
                return entity instanceof EntityAnimal || entity instanceof EntityWaterMob;
            case 3: // 自定义白名单（注册名 / 中文名 / 类名，不区分大小写）
                return matchesWhitelist(entity, whitelist);
            case 0: // 全部生物
            default:
                return true;
        }
    }

    /**
     * 白名单匹配：注册名（去掉 minecraft: 等命名空间）、本地化显示名、类名三者任一命中即可。
     * 因此 chicken / Chicken / minecraft:chicken / 鸡 都能匹配到鸡。
     */
    private static boolean matchesWhitelist(EntityLivingBase entity, Set<String> whitelist) {
        if (whitelist.isEmpty()) {
            return false;
        }
        if (whitelist.contains(normalize(rawEntityName(entity)))) {
            return true;
        }
        // 内置中文名：让手输 “牛 / 僵尸” 也能匹配（英文客户端下 entity.getName() 只会给英文名）
        String zh = MobNames.chinese(rawEntityName(entity));
        if (zh != null && whitelist.contains(normalize(zh))) {
            return true;
        }
        String display = entity.getName();
        if (display != null && whitelist.contains(normalize(display))) {
            return true;
        }
        String cls = entity.getClass().getSimpleName();
        if (cls.startsWith("Entity") && cls.length() > 6) {
            cls = cls.substring(6);
        }
        return whitelist.contains(normalize(cls));
    }

    /** 取实体原始注册名，例如 minecraft:chicken。被 coremod 改坏时退回类名 */
    private static String rawEntityName(EntityLivingBase entity) {
        try {
            String name = net.minecraft.entity.EntityList.getEntityString(entity);
            if (name != null && !name.isEmpty()) {
                return name;
            }
        } catch (Throwable ignored) {
            // 某些改版客户端里该字段被改动，用类名兜底
        }
        return entity.getClass().getSimpleName();
    }

    /**
     * 归一化：小写、去命名空间前缀、去空格和下划线。
     * 去下划线很关键：注册名 cave_spider 与类名 CaveSpider 归一化后都变成 cavespider，
     * 否则洞穴蜘蛛这类带下划线的实体在类名兜底路径下永远匹配不上白名单。
     */
    private static String normalize(String s) {
        if (s == null) {
            return "";
        }
        String out = s.trim().toLowerCase(java.util.Locale.ROOT);
        int colon = out.lastIndexOf(':');
        if (colon >= 0 && colon < out.length() - 1) {
            out = out.substring(colon + 1);
        }
        return out.replace(" ", "").replace("_", "");
    }

    private static Set<String> buildWhitelist() {
        ensureWhitelistCacheFresh();
        String source = Config.customWhitelist == null ? "" : Config.customWhitelist;
        if (cachedWhitelistSource != null && cachedWhitelistSource.equals(source)) {
            return cachedWhitelist;
        }
        Set<String> set = new HashSet<String>();
        String[] parts = source.split("[,，]");
        for (String part : parts) {
            String normalized = normalize(part);
            if (!normalized.isEmpty()) {
                set.add(normalized);
            }
        }
        cachedWhitelistSource = source;
        cachedWhitelist = set;
        return set;
    }

    /** 给 GUI 显示用：把类型枚举转成中文名 */
    public static String categoryName() {
        switch (Config.mobCategory) {
            case 1:
                return "敌对生物";
            case 2:
                return "中立/被动";
            case 3:
                return "自定义白名单";
            case 0:
            default:
                return "全部生物";
        }
    }

    /**
     * 实体的自定义名字（RPG 服给每只怪单独起的名字）。没有自定义名返回 null。
     * 默认保留 § 颜色/格式码，让 HUD 和头顶名字牌显示一致（如「白色 堕落 | 青色 恶灵」）；
     * 配置里把 hudNameColors 关掉则剥成纯文本，统一按白色绘制。
     */
    public static String customName(EntityLivingBase entity) {
        if (entity == null || !entity.hasCustomName()) {
            return null;
        }
        String tag = entity.getCustomNameTag();
        if (tag == null) {
            return null;
        }
        String name = (Config.hudNameColors ? trimTrailingCodes(tag) : stripFormatting(tag)).trim();
        // 只剩格式码、没有可见文字的，当成没有名字
        if (name.isEmpty() || stripFormatting(name).trim().isEmpty()) {
            return null;
        }
        return name;
    }

    /**
     * 保留格式码，只去掉结尾孤立的 §。有些服会发来被截断的名字，
     * 末尾挂一个光秃秃的 § 会吞掉后面的字符（包括 HUD 上紧跟的距离/血量）。
     */
    private static String trimTrailingCodes(String s) {
        int end = s.length();
        while (end > 0 && s.charAt(end - 1) == '\u00A7') {
            end--;
        }
        return end == s.length() ? s : s.substring(0, end);
    }

    /** 剥掉 §x 格式码，只保留可见文本 */
    private static String stripFormatting(String s) {
        if (s.indexOf('\u00A7') < 0) {
            return s;
        }
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\u00A7') {
                i++; // 跳过格式码字符
                continue;
            }
            out.append(c);
        }
        return out.toString();
    }

    /** 原版类型名：内置中文名优先，其次客户端语言本地化名，最后退回注册名 */
    public static String vanillaName(EntityLivingBase entity) {
        String id = rawEntityName(entity);
        String name = MobNames.localized(id);
        if (name == null || name.isEmpty()) {
            name = normalize(id);
        }
        return name;
    }

    /**
     * 给 HUD 用：RPG 服里同一类型的怪会带不同的自定义名，所以优先显示自定义名，
     * 后面用括号补上原版类型名，例如「精英骷髅（骷髅）」。
     * 没有自定义名（或自定义名就是类型名）时只显示类型名，与旧版一致。
     */
    public static String displayName(EntityLivingBase entity) {
        String vanilla = vanillaName(entity);
        String custom = customName(entity);
        if (custom == null
                || normalize(stripFormatting(custom)).equals(normalize(vanilla))) {
            return vanilla;
        }
        if (Config.hudNameColors) {
            // §r 清掉名字末尾可能残留的粗体/斜体，再切灰色给括号里的类型名
            return custom + TextFormatting.RESET + TextFormatting.GRAY
                    + "（" + vanilla + "）";
        }
        return custom + "（" + vanilla + "）";
    }
}
