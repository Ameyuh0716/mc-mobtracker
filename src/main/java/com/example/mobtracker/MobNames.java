package com.example.mobtracker;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 生物名字工具：把注册名（minecraft:cow）映射成中文名（牛），并提供 1.12.2 的
 * 正确本地化键供 I18n 查询。
 *
 * 【1.12.2 的真实机制（重要）】
 * 1.12.2 的实体翻译键是 entity.&lt;实体类名&gt;.name，例如：
 *     entity.Cow.name=牛
 *     entity.IllusionIllager.name=幻术师
 * 注意既不是 1.13+ 的 entity.minecraft.cow.name，也不是注册名路径形式。
 * 游戏本体取名的做法是：
 *     I18n.format("entity." + EntityEntry.getName() + ".name")
 * 其中 EntityEntry.getName() 就是实体类名（原版注册时用类名注册）。
 *
 * 【为什么要内置中文表】
 * 只靠 I18n 的话，客户端语言不是中文时永远显示英文，中文搜索 / 中文白名单会失效。
 * 所以额外直接读取 zh_cn.lang 语言包，构建一份独立的中文映射，不受客户端语言设置影响。
 */
public final class MobNames {
    private MobNames() {
    }

    /** 内置中文名（键是 1.12.2 的实体类名，不含 entity. 前缀和 .name 后缀） */
    private static final Map<String, String> ZH = new HashMap<String, String>();

    /** 运行时从 zh_cn.lang 解析出来的中文名，键为完整的 lang 键（如 entity.Cow.name） */
    private static final Map<String, String> ZH_LANG = new HashMap<String, String>();

    /** 缓存的实体 id -> 解析好的显示名 */
    private static final Map<String, String> NAME_CACHE = new HashMap<String, String>();

    /** 缓存的实体 id -> 翻译键，供搜索匹配用 */
    private static final Map<String, Set<String>> KEY_CACHE = new HashMap<String, Set<String>>();

    /** 上次加载语言包时用的资源管理器实例；资源包重载后实例会变，据此自动失效 */
    private static IResourceManager langSource = null;

    private static boolean langLoaded = false;

    static {
        // ---- 1.12.2 实体类名 -> 中文 ----
        // 键为 1.12.2 官方语言包里的实体类名（entity.<类名>.name）
        ZH.put("ArmorStand", "盔甲架");
        ZH.put("Bat", "蝙蝠");
        ZH.put("Blaze", "烈焰人");
        ZH.put("CaveSpider", "洞穴蜘蛛");
        ZH.put("Chicken", "鸡");
        ZH.put("Cow", "牛");
        ZH.put("Creeper", "苦力怕");
        ZH.put("Donkey", "驴");
        ZH.put("ElderGuardian", "远古守卫者");
        ZH.put("EnderDragon", "末影龙");
        ZH.put("Enderman", "末影人");
        ZH.put("Endermite", "末影螨");
        ZH.put("EvocationIllager", "唤魔者");
        ZH.put("Ghast", "恶魂");
        ZH.put("Guardian", "守卫者");
        ZH.put("Horse", "马");
        ZH.put("Husk", "尸壳");
        ZH.put("IllusionIllager", "幻术师");
        ZH.put("LavaSlime", "岩浆怪");
        ZH.put("Llama", "羊驼");
        ZH.put("Mule", "骡");
        ZH.put("MushroomCow", "哞菇");
        ZH.put("Ozelot", "豹猫");
        ZH.put("Parrot", "鹦鹉");
        ZH.put("Pig", "猪");
        ZH.put("PigZombie", "僵尸猪人");
        ZH.put("PolarBear", "北极熊");
        ZH.put("Rabbit", "兔子");
        ZH.put("Sheep", "羊");
        ZH.put("Shulker", "潜影贝");
        ZH.put("Silverfish", "蠹虫");
        ZH.put("Skeleton", "骷髅");
        ZH.put("SkeletonHorse", "骷髅马");
        ZH.put("Slime", "史莱姆");
        ZH.put("SnowMan", "雪傀儡");
        ZH.put("Spider", "蜘蛛");
        ZH.put("Squid", "鱿鱼");
        ZH.put("Stray", "流髑");
        ZH.put("Vex", "恼鬼");
        ZH.put("Villager", "村民");
        ZH.put("VillagerGolem", "铁傀儡");
        ZH.put("VindicationIllager", "卫道士");
        ZH.put("Witch", "女巫");
        ZH.put("WitherBoss", "凋灵");
        ZH.put("WitherSkeleton", "凋灵骷髅");
        ZH.put("Wolf", "狼");
        ZH.put("Zombie", "僵尸");
        ZH.put("ZombieHorse", "僵尸马");
        ZH.put("ZombieVillager", "僵尸村民");

        // ---- 注册名路径 -> 中文（按路径查的别名）----
        ZH.put("cow", "牛");
        ZH.put("mooshroom", "哞菇");
        ZH.put("pig", "猪");
        ZH.put("sheep", "羊");
        ZH.put("chicken", "鸡");
        ZH.put("rabbit", "兔子");
        ZH.put("horse", "马");
        ZH.put("donkey", "驴");
        ZH.put("mule", "骡");
        ZH.put("skeleton_horse", "骷髅马");
        ZH.put("zombie_horse", "僵尸马");
        ZH.put("llama", "羊驼");
        ZH.put("bat", "蝙蝠");
        ZH.put("squid", "鱿鱼");
        ZH.put("villager", "村民");
        ZH.put("iron_golem", "铁傀儡");
        ZH.put("snowman", "雪傀儡");
        ZH.put("armor_stand", "盔甲架");
        ZH.put("zombie", "僵尸");
        ZH.put("zombie_villager", "僵尸村民");
        ZH.put("husk", "尸壳");
        ZH.put("stray", "流髑");
        ZH.put("skeleton", "骷髅");
        ZH.put("wither_skeleton", "凋灵骷髅");
        ZH.put("creeper", "苦力怕");
        ZH.put("spider", "蜘蛛");
        ZH.put("cave_spider", "洞穴蜘蛛");
        ZH.put("enderman", "末影人");
        ZH.put("endermite", "末影螨");
        ZH.put("silverfish", "蠹虫");
        ZH.put("ghast", "恶魂");
        ZH.put("magma_cube", "岩浆怪");
        ZH.put("slime", "史莱姆");
        ZH.put("witch", "女巫");
        ZH.put("blaze", "烈焰人");
        ZH.put("guardian", "守卫者");
        ZH.put("elder_guardian", "远古守卫者");
        ZH.put("shulker", "潜影贝");
        ZH.put("vindicator", "卫道士");
        ZH.put("evoker", "唤魔者");
        ZH.put("illusioner", "幻术师");
        ZH.put("illusion_iller", "幻术师");
        ZH.put("vex", "恼鬼");
        ZH.put("wither", "凋灵");
        ZH.put("dragon", "末影龙");
        ZH.put("parrot", "鹦鹉");
        ZH.put("polar_bear", "北极熊");
        ZH.put("ocelot", "豹猫");
        ZH.put("zombie_pigman", "僵尸猪人");
    }

    /* ================= 语言包加载 ================= */

    /**
     * 直接读取 zh_cn.lang，构建中文映射。
     *
     * 为什么要自己读而不是只靠 I18n：
     * I18n 只返回“当前客户端语言”的翻译。客户端是英文时，I18n 给的是英文，
     * 中文搜索和中文白名单就全废了。自己读 zh_cn.lang 则与客户端语言设置无关。
     *
     * 语言文件位置：assets/minecraft/lang/zh_cn.lang（随资源下载），
     * mod 自己的语言文件在 assets/<modid>/lang/zh_cn.lang。
     */
    private static synchronized void ensureLangLoaded() {
        if (langLoaded) {
            return;
        }
        langLoaded = true;
        try {
            Minecraft mc = Minecraft.getMinecraft();
            if (mc == null) {
                return;
            }
            IResourceManager rm = mc.getResourceManager();
            if (rm == null) {
                return;
            }
            langSource = rm;
            // 收集所有命名空间下的 lang/zh_cn.lang
            Set<ResourceLocation> locations = new LinkedHashSet<ResourceLocation>();
            for (String domain : rm.getResourceDomains()) {
                locations.add(new ResourceLocation(domain, "lang/zh_cn.lang"));
            }
            // 补上原版的位置（有些客户端资源里不在 getResourceDomains 中）
            locations.add(new ResourceLocation("minecraft", "lang/zh_cn.lang"));

            for (ResourceLocation loc : locations) {
                try {
                    List<IResource> res = rm.getAllResources(loc);
                    for (IResource r : res) {
                        parseLang(r, ZH_LANG);
                    }
                } catch (Throwable ignored) {
                    // 单个语言文件读不到就跳过
                }
            }
        } catch (Throwable ignored) {
            // 语言包读不了不影响主流程，内置表仍然可用
        }
    }

    /** 解析 .lang 格式：key=value，每行一条 */
    private static void parseLang(IResource resource, Map<String, String> out) {
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new InputStreamReader(resource.getInputStream(), Charset.forName("UTF-8")));
            String line;
            while ((line = reader.readLine()) != null) {
                int eq = line.indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                String key = line.substring(0, eq);
                out.put(key, line.substring(eq + 1));
            }
        } catch (Throwable ignored) {
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    /* ================= 名字解析 ================= */

    /** 取注册名里的路径部分：minecraft:cow -> cow */
    public static String path(String id) {
        if (id == null) {
            return "";
        }
        int colon = id.lastIndexOf(':');
        return (colon >= 0 && colon < id.length() - 1) ? id.substring(colon + 1) : id;
    }

    /**
     * 取实体的翻译键集合。
     *
     * 1.12.2 主键形式：entity.&lt;实体类名&gt;.name（如 entity.Cow.name）
     * 另外也兼容：
     *   - entity.&lt;domain&gt;.&lt;path&gt;.name（1.13+ 风格，部分 mod 用）
     *   - entity.&lt;path&gt;.name
     *   - entity.&lt;类名去掉 Entity 前缀&gt;.name
     */
    private static Set<String> keysOf(String id) {
        Set<String> cached = KEY_CACHE.get(id);
        if (cached != null) {
            return cached;
        }
        Set<String> keys = new LinkedHashSet<String>();

        // 1) 官方做法：EntityEntry.getName()（原版就是实体类名）
        String entryName = null;
        try {
            EntityEntry entry = ForgeRegistries.ENTITIES.getValue(new ResourceLocation(id));
            if (entry != null) {
                entryName = entry.getName();
            }
        } catch (Throwable ignored) {
        }
        if (entryName != null && !entryName.isEmpty()) {
            keys.add("entity." + entryName + ".name");
        }

        // 2) 从注册名反查实体类，拿到真正的类名（EntityEntry 缺失时的兜底）
        String clsName = classNameOf(id);
        if (clsName != null && !clsName.isEmpty()) {
            keys.add("entity." + clsName + ".name");
            if (clsName.startsWith("Entity") && clsName.length() > 6) {
                keys.add("entity." + clsName.substring(6) + ".name");
            }
        }

        // 3) 路径形式与 1.13+ 风格
        String p = path(id);
        keys.add("entity." + p + ".name");
        int colon = id.indexOf(':');
        if (colon > 0) {
            String domain = id.substring(0, colon);
            keys.add("entity." + domain + "." + p + ".name");
            // mod 常见的 "entity.<modid>.<name>.name" 变体（去掉下划线/驼峰两种）
            keys.add("entity." + domain + "." + p.replace("_", "") + ".name");
            String camel = toCamel(p);
            if (!camel.equals(p)) {
                keys.add("entity." + camel + ".name");
                keys.add("entity." + domain + "." + camel + ".name");
            }
        }

        KEY_CACHE.put(id, keys);
        return keys;
    }

    /** 下划线转驼峰：illusion_iller -> IllusionIllager */
    private static String toCamel(String s) {
        if (s == null || s.isEmpty()) {
            return s;
        }
        StringBuilder sb = new StringBuilder();
        boolean up = true;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '_') {
                up = true;
                continue;
            }
            sb.append(up ? Character.toUpperCase(c) : c);
            up = false;
        }
        return sb.toString();
    }

    /** 通过 EntityList 反查实体类名，取简单类名 */
    private static String classNameOf(String id) {
        try {
            Class<? extends Entity> cls = EntityList.getClass(new ResourceLocation(id));
            if (cls != null) {
                return cls.getSimpleName();
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * 取用于显示/排序的名字。
     * 优先级：内置中文名 -> zh_cn 语言包 -> 客户端当前语言的 I18n -> 注册名路径。
     */
    public static String localized(String id) {
        if (id == null) {
            return "";
        }
        checkReloaded();
        String cached = NAME_CACHE.get(id);
        if (cached != null) {
            return cached;
        }

        String result = null;

        // 1) 内置中文表（按类名和按路径各查一次）
        String cls = classNameOf(id);
        if (cls != null) {
            result = ZH.get(cls);
            if (result == null && cls.startsWith("Entity") && cls.length() > 6) {
                result = ZH.get(cls.substring(6));
            }
        }
        if (result == null) {
            result = ZH.get(path(id).toLowerCase(Locale.ROOT));
        }

        // 2) zh_cn 语言包（英文客户端下也能显示中文）
        if (result == null) {
            ensureLangLoaded();
            for (String key : keysOf(id)) {
                String zh = ZH_LANG.get(key);
                if (zh != null && !zh.isEmpty()) {
                    result = zh;
                    break;
                }
            }
        }

        // 3) 客户端当前语言的 I18n
        if (result == null) {
            for (String key : keysOf(id)) {
                String s = i18n(key);
                if (s != null) {
                    result = s;
                    break;
                }
            }
        }

        // 4) 兜底：注册名路径
        if (result == null || result.isEmpty()) {
            result = path(id);
        }

        NAME_CACHE.put(id, result);
        return result;
    }

    /** 内置中文名，查不到返回 null */
    public static String chinese(String id) {
        if (id == null) {
            return null;
        }
        checkReloaded();
        String cls = classNameOf(id);
        if (cls != null) {
            String zh = ZH.get(cls);
            if (zh != null) {
                return zh;
            }
            if (cls.startsWith("Entity") && cls.length() > 6) {
                zh = ZH.get(cls.substring(6));
                if (zh != null) {
                    return zh;
                }
            }
        }
        String zh = ZH.get(path(id).toLowerCase(Locale.ROOT));
        if (zh != null) {
            return zh;
        }
        ensureLangLoaded();
        for (String key : keysOf(id)) {
            String v = ZH_LANG.get(key);
            if (v != null && !v.isEmpty()) {
                return v;
            }
        }
        return null;
    }

    /** 用 I18n 查一个键，查不到返回 null */
    private static String i18n(String key) {
        try {
            String s = net.minecraft.client.resources.I18n.format(key);
            if (s != null && !s.isEmpty() && !s.equals(key)) {
                return s;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** 查询串是否命中这个生物的任一名字：中文名 / 注册名 / 本地化名，均不区分大小写 */
    public static boolean matches(String id, String query) {
        if (query == null || query.trim().isEmpty()) {
            return true;
        }
        String raw = query.trim();
        String q = raw.toLowerCase(Locale.ROOT);

        // 注册名路径
        if (path(id).toLowerCase(Locale.ROOT).contains(q)) {
            return true;
        }
        // 完整注册名
        if (id.toLowerCase(Locale.ROOT).contains(q)) {
            return true;
        }
        // 中文名
        String zh = chinese(id);
        if (zh != null && zh.contains(raw)) {
            return true;
        }
        // 类名（EntityCow / Cow / cow 都归一化命中）
        String cls = classNameOf(id);
        if (cls != null) {
            String c = cls.toLowerCase(Locale.ROOT);
            if (c.startsWith("entity")) {
                c = c.substring(6);
            }
            if (c.contains(q) || c.replace("_", "").contains(q.replace("_", ""))) {
                return true;
            }
        }
        // 翻译键本身
        for (String key : keysOf(id)) {
            if (key.toLowerCase(Locale.ROOT).contains(q)) {
                return true;
            }
        }
        // 本地化名
        String loc = localized(id);
        return loc != null && loc.toLowerCase(Locale.ROOT).contains(q);
    }

    /**
     * 检测资源包重载：Forge 1.12.2 没有 ResourceReloadEvent，
     * 但资源包重载后 Minecraft 的资源管理器实例会被重建，
     * 用实例引用变化即可可靠地感知到，从而清缓存重新读语言包。
     */
    private static void checkReloaded() {
        try {
            Minecraft mc = Minecraft.getMinecraft();
            if (mc == null) {
                return;
            }
            IResourceManager rm = mc.getResourceManager();
            if (rm != null && langSource != null && rm != langSource) {
                invalidate();
            }
        } catch (Throwable ignored) {
        }
    }

    /** 语言包重新加载后清掉缓存（资源重载时调用） */
    public static void invalidate() {
        synchronized (MobNames.class) {
            langLoaded = false;
            langSource = null;
        }
        ZH_LANG.clear();
        NAME_CACHE.clear();
        KEY_CACHE.clear();
    }
}
