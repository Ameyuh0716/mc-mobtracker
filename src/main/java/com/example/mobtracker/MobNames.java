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

    /**
     * 中文名 -> 拼音（音节用空格分隔，ü 按输入法习惯写成 v）。
     * 用于拼音搜索：ni / niu 命中牛，jkj 命中盔甲架，tkl 命中铁傀儡。
     */
    private static final Map<String, String> ZH_PINYIN = new HashMap<String, String>();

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

        // ---- 中文名 -> 拼音（空格分音节，ü 写作 v）----
        ZH_PINYIN.put("盔甲架", "kui jia jia");
        ZH_PINYIN.put("蝙蝠", "bian fu");
        ZH_PINYIN.put("烈焰人", "lie yan ren");
        ZH_PINYIN.put("洞穴蜘蛛", "dong xue zhi zhu");
        ZH_PINYIN.put("鸡", "ji");
        ZH_PINYIN.put("牛", "niu");
        ZH_PINYIN.put("苦力怕", "ku li pa");
        ZH_PINYIN.put("驴", "lv");
        ZH_PINYIN.put("远古守卫者", "yuan gu shou wei zhe");
        ZH_PINYIN.put("末影龙", "mo ying long");
        ZH_PINYIN.put("末影人", "mo ying ren");
        ZH_PINYIN.put("末影螨", "mo ying man");
        ZH_PINYIN.put("唤魔者", "huan mo zhe");
        ZH_PINYIN.put("恶魂", "e hun");
        ZH_PINYIN.put("守卫者", "shou wei zhe");
        ZH_PINYIN.put("马", "ma");
        ZH_PINYIN.put("尸壳", "shi ke");
        ZH_PINYIN.put("幻术师", "huan shu shi");
        ZH_PINYIN.put("岩浆怪", "yan jiang guai");
        ZH_PINYIN.put("羊驼", "yang tuo");
        ZH_PINYIN.put("骡", "luo");
        ZH_PINYIN.put("哞菇", "mou gu");
        ZH_PINYIN.put("豹猫", "bao mao");
        ZH_PINYIN.put("鹦鹉", "ying wu");
        ZH_PINYIN.put("猪", "zhu");
        ZH_PINYIN.put("僵尸猪人", "jiang shi zhu ren");
        ZH_PINYIN.put("北极熊", "bei ji xiong");
        ZH_PINYIN.put("兔子", "tu zi");
        ZH_PINYIN.put("羊", "yang");
        ZH_PINYIN.put("潜影贝", "qian ying bei");
        ZH_PINYIN.put("蠹虫", "du chong");
        ZH_PINYIN.put("骷髅", "ku lou");
        ZH_PINYIN.put("骷髅马", "ku lou ma");
        ZH_PINYIN.put("史莱姆", "shi lai mu");
        ZH_PINYIN.put("雪傀儡", "xue kui lei");
        ZH_PINYIN.put("蜘蛛", "zhi zhu");
        ZH_PINYIN.put("鱿鱼", "you yu");
        ZH_PINYIN.put("流髑", "liu du");
        ZH_PINYIN.put("恼鬼", "nao gui");
        ZH_PINYIN.put("村民", "cun min");
        ZH_PINYIN.put("铁傀儡", "tie kui lei");
        ZH_PINYIN.put("卫道士", "wei dao shi");
        ZH_PINYIN.put("女巫", "nv wu");
        ZH_PINYIN.put("凋灵", "diao ling");
        ZH_PINYIN.put("凋灵骷髅", "diao ling ku lou");
        ZH_PINYIN.put("狼", "lang");
        ZH_PINYIN.put("僵尸", "jiang shi");
        ZH_PINYIN.put("僵尸马", "jiang shi ma");
        ZH_PINYIN.put("僵尸村民", "jiang shi cun min");
        ZH_PINYIN.put("流浪者", "liu lang zhe");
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

    /**
     * 拼音匹配：全拼前缀 / 首字母缩写 / 全拼包含。
     * 例如中文名「牛」(niu)：ni、niu 命中；「铁傀儡」(tie kui lei)：tie、tkl、kui 命中。
     * 只接受纯字母查询，避免干扰中文/注册名搜索。
     */
    private static boolean pinyinMatches(String zhName, String q) {
        if (zhName == null || q == null || q.isEmpty()) {
            return false;
        }
        // 必须是纯字母（a-z），否则不做拼音匹配
        for (int i = 0; i < q.length(); i++) {
            char c = q.charAt(i);
            if ((c < 'a' || c > 'z') && (c < '0' || c > '9')) {
                return false;
            }
        }
        String py = ZH_PINYIN.get(zhName);
        if (py == null) {
            py = pinyinOfUnknown(zhName);
        }
        if (py == null) {
            return false;
        }
        String full = py.replace(" ", "");
        // 全拼前缀：ni -> niu
        if (full.startsWith(q)) {
            return true;
        }
        // 首字母缩写：tkl -> tie kui lei
        String[] syllables = py.split(" ");
        StringBuilder initials = new StringBuilder();
        for (String s : syllables) {
            if (!s.isEmpty()) {
                initials.append(s.charAt(0));
            }
        }
        if (initials.toString().startsWith(q)) {
            return true;
        }
        // 全拼任意位置包含：kui -> tiekuilei
        return full.contains(q);
    }

    /**
     * zh_cn.lang 里的中文名如果不在内置拼音表，尝试用一小张常用字->拼音表
     * 拼出全拼。覆盖 49 种原版生物用到的所有汉字；拼不出的字返回 null。
     */
    private static String pinyinOfUnknown(String zhName) {
        String result = "";
        for (int i = 0; i < zhName.length(); i++) {
            String s = charPinyin(zhName.charAt(i));
            if (s == null) {
                return null;
            }
            result += (result.isEmpty() ? "" : " ") + s;
        }
        return result;
    }

    /** 常用汉字 -> 无声调拼音（ü 写作 v） */
    private static String charPinyin(char c) {
        switch (c) {
            case '盔': return "kui";
            case '甲': return "jia";
            case '架': return "jia";
            case '蝙': return "bian";
            case '蝠': return "fu";
            case '烈': return "lie";
            case '焰': return "yan";
            case '人': return "ren";
            case '洞': return "dong";
            case '穴': return "xue";
            case '蜘': return "zhi";
            case '蛛': return "zhu";
            case '鸡': return "ji";
            case '牛': return "niu";
            case '苦': return "ku";
            case '力': return "li";
            case '怕': return "pa";
            case '驴': return "lv";
            case '远': return "yuan";
            case '古': return "gu";
            case '守': return "shou";
            case '卫': return "wei";
            case '者': return "zhe";
            case '末': return "mo";
            case '影': return "ying";
            case '龙': return "long";
            case '螨': return "man";
            case '唤': return "huan";
            case '魔': return "mo";
            case '恶': return "e";
            case '魂': return "hun";
            case '马': return "ma";
            case '尸': return "shi";
            case '壳': return "ke";
            case '幻': return "huan";
            case '术': return "shu";
            case '岩': return "yan";
            case '浆': return "jiang";
            case '怪': return "guai";
            case '羊': return "yang";
            case '驼': return "tuo";
            case '骡': return "luo";
            case '哞': return "mou";
            case '菇': return "gu";
            case '豹': return "bao";
            case '猫': return "mao";
            case '鹦': return "ying";
            case '鹉': return "wu";
            case '猪': return "zhu";
            case '僵': return "jiang";
            case '北': return "bei";
            case '极': return "ji";
            case '熊': return "xiong";
            case '兔': return "tu";
            case '子': return "zi";
            case '潜': return "qian";
            case '贝': return "bei";
            case '蠹': return "du";
            case '虫': return "chong";
            case '骷': return "ku";
            case '髅': return "lou";
            case '史': return "shi";
            case '莱': return "lai";
            case '姆': return "mu";
            case '雪': return "xue";
            case '傀': return "kui";
            case '儡': return "lei";
            case '鱿': return "you";
            case '鱼': return "yu";
            case '流': return "liu";
            case '髑': return "du";
            case '恼': return "nao";
            case '鬼': return "gui";
            case '村': return "cun";
            case '民': return "min";
            case '铁': return "tie";
            case '道': return "dao";
            case '女': return "nv";
            case '巫': return "wu";
            case '凋': return "diao";
            case '灵': return "ling";
            case '狼': return "lang";
            case '浪': return "lang";
            default: return null;
        }
    }

    /** 查询串是否命中这个生物的任一名字：中文名 / 注册名 / 本地化名 / 拼音，均不区分大小写 */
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
        // 拼音：ni / niu 命中牛，tkl 命中铁傀儡
        if (pinyinMatches(zh, q)) {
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
     * 把白名单字符串压成一行显示用摘要：「僵尸、骷髅、苦力怕 …(+3)」。
     * 界面上只有一行宽度，超过 maxItems 就省略，避免撑出屏幕。
     */
    public static String preview(String whitelist, int maxItems) {
        if (whitelist == null || whitelist.trim().isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        int shown = 0;
        int total = 0;
        for (String part : whitelist.split("[,，]")) {
            String s = part.trim();
            if (s.isEmpty()) {
                continue;
            }
            total++;
            if (shown >= maxItems) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append("、");
            }
            sb.append(localized(s.toLowerCase(Locale.ROOT)));
            shown++;
        }
        if (total > shown) {
            sb.append(" …(+").append(total - shown).append(")");
        }
        return sb.toString();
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
