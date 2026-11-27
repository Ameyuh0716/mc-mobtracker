package com.example.mobtracker;

import net.minecraft.client.resources.I18n;
import net.minecraft.util.ResourceLocation;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 生物名字工具：把注册名（minecraft:cow）映射成中文名（牛），并提供 1.12.2 的
 * 正确本地化键（entity.&lt;domain&gt;.&lt;path&gt;.name）供 I18n 查询。
 *
 * 为什么要内置一张中文表：
 * 1) 原实现用 I18n.format(entry.getName()) 查名字，而 entry.getName() 返回的是注册名
 *    “minecraft:cow”，1.12.2 真正的翻译键是 “entity.minecraft.cow.name”，键错了所以
 *    永远退回英文注册名——这是“只能搜英文”的直接原因；
 * 2) 整合包客户端不一定是中文语言，只靠 I18n 在英文客户端下还是会退回英文，
 *    中文搜索/中文白名单照样失效。内置表让中英文搜索在任何语言环境下都可用。
 */
public final class MobNames {
    private MobNames() {
    }

    private static final Map<String, String> ZH = new HashMap<String, String>();

    static {
        // ---- 敌对生物 ----
        ZH.put("zombie", "僵尸");
        ZH.put("zombie_villager", "僵尸村民");
        ZH.put("husk", "尸壳");
        ZH.put("stray", "流浪者");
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
        ZH.put("vex", "恼鬼");
        ZH.put("wither", "凋灵");
        ZH.put("dragon", "末影龙");
        // ---- 中立 / 被动生物 ----
        ZH.put("pig", "猪");
        ZH.put("cow", "牛");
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
        ZH.put("wolf", "狼");
        ZH.put("ocelot", "豹猫");
        ZH.put("polar_bear", "北极熊");
        ZH.put("villager", "村民");
        ZH.put("iron_golem", "铁傀儡");
        ZH.put("snowman", "雪傀儡");
        ZH.put("armor_stand", "盔甲架");
    }

    /** 取注册名里的路径部分：minecraft:cow -> cow */
    public static String path(String id) {
        if (id == null) {
            return "";
        }
        int colon = id.lastIndexOf(':');
        return (colon >= 0 && colon < id.length() - 1) ? id.substring(colon + 1) : id;
    }

    /** 内置中文名，找不到返回 null */
    public static String chinese(String id) {
        return ZH.get(path(id).toLowerCase(Locale.ROOT));
    }

    /**
     * 取用于显示/排序的名字：优先内置中文名，其次用修正过的 I18n 键查本地化名，
     * 都失败才退回注册名路径。
     */
    public static String localized(String id) {
        String zh = chinese(id);
        if (zh != null) {
            return zh;
        }
        String i18nName = i18nName(id);
        return i18nName != null ? i18nName : path(id);
    }

    /** 用 1.12.2 正确的键查本地化名；查不到返回 null */
    private static String i18nName(String id) {
        try {
            ResourceLocation rl = new ResourceLocation(id);
            String key = "entity." + rl.getResourceDomain() + "." + rl.getResourcePath() + ".name";
            String s = I18n.format(key);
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

        if (path(id).toLowerCase(Locale.ROOT).contains(q)) {
            return true;
        }
        if (id.toLowerCase(Locale.ROOT).contains(q)) {
            return true;
        }
        String zh = chinese(id);
        if (zh != null && zh.contains(raw)) {
            return true;
        }
        String i18nName = i18nName(id);
        return i18nName != null && i18nName.toLowerCase(Locale.ROOT).contains(q);
    }
}
