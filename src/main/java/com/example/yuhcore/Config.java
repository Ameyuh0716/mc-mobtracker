package com.example.yuhcore;

import net.minecraftforge.common.config.Configuration;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 配置读写。全局只有一个 Configuration，落盘在 config/yuhcore.cfg。
 *
 * 段划分：
 *   general —— 追踪 / HUD / 跟随 / 锚点。键名与 mobtracker 时代完全一致，
 *              目的就是让旧配置能 1:1 迁移过来（改段名等于让旧值全部失效）。
 *   clicker —— 连点器。原 autoclick.cfg 的 general 段字段级搬到这里，
 *              独立成段是为了不和 general.showHud 撞名。
 *
 * 迁移策略见 {@link #migrateConfigFile(File)}：只在 yuhcore.cfg 不存在且从未迁移过时执行，
 * 旧文件全程只读；任何失败都只 WARN，绝不阻断启动。
 */
public class Config {
    private static final Logger LOG = LogManager.getLogger("YuhCore");

    private static Configuration config;

    private static final String CAT = "general";
    private static final String CAT_CLICK = "clicker";

    /** 迁移完成标记（连字符命名：带点号的文件名在任何「裸 grep 字面量」场景都是噪声） */
    private static final String MIGRATION_MARKER = "yuhcore-migrated";
    /** 旧配置文件名来自旧 modid，不能跟着改名，否则就找不到可迁移的旧文件了 */
    private static final String LEGACY_CONFIG = "mobtracker.cfg";
    private static final String LEGACY_CLICK_CONFIG = "autoclick.cfg";
    private static final String DEFAULT_INTERVALS = "10,20,40,100,200";

    /** 旧连点器配置的临时载体：load() 会用默认值覆盖内存字段，所以必须先读、后应用 */
    private static String pendingTicks;
    private static int pendingIndex = -1;
    private static boolean pendingHud;

    /* 锚点半径（格）：锚点模式开启时以锚点为中心搜怪；关闭时仍以玩家为中心 */
    public static double trackingRadius = 16.0D;

    /* 怪物类型过滤：0=全部  1=敌对  2=中立/被动  3=自定义白名单 */
    public static int mobCategory = 0;

    /* 自定义怪物白名单，逗号分隔的实体 ID，例如 cow,zombie,creeper */
    public static String customWhitelist = "cow,zombie,skeleton,creeper";

    /* 是否渲染追踪框 */
    public static boolean renderBox = true;

    /* 是否渲染从玩家到目标的连线 */
    public static boolean renderLine = true;
    /* 是否在屏幕左上显示目标信息 HUD */
    public static boolean showHud = true;
    public static boolean xpHud = true;

    /* 是否在 HUD 上显示「每秒伤害」行（2.1.0 新增） */
    public static boolean dmgHud = true;

    /* 每秒伤害行的颜色 0xRRGGBB，默认 0xAA0000（深红，对应 §4） */
    public static int dmgHudColor = 0xAA0000;

    /* 伤害归属口径：0=严格（准星 + 攻击键/弓）  1=战斗窗口（交战期间附近掉血都算自己的） */
    public static int dmgAttributionMode = 1;

    /* 战斗窗口时长（tick）：默认 100 = 5 秒 */
    public static int dmgCombatWindowTicks = 100;

    /* 战斗窗口生效半径（格）：窗口内只有这个距离内的掉血才算自己的 */
    public static double dmgCombatRange = 24.0D;

    /* 每个服务器 / 单人存档首次进服时是否自动清零经验与伤害统计（2.1.0 新增） */
    public static boolean autoClearOnJoin = true;

    /**
     * 已经自动清零过的服务器 / 存档 key（"srv:ip" 或 "sp:存档名"），逗号分隔落盘。
     * 必须用集合而不是全局布尔：换第二个服仍然要「首次清零」，全局布尔会把它一起吞掉。
     */
    public static final Set<String> joinedServers = new LinkedHashSet<String>();

    /* HUD 里的怪物自定义名是否保留 § 颜色码（RPG 服常用带色名字）；关掉则统一按白色显示 */
    public static boolean hudNameColors = true;

    /* 追踪框颜色 0xRRGGBB */
    public static int boxColor = 0x00FFFF;

    /* 最多同时追踪多少个目标 */
    public static int maxTargets = 32;

    /* 开启追踪时是否自动走向最近的目标 */
    public static boolean autoFollow = true;

    /* 走到距目标多少格时停下，方便近战攻击 */
    public static double followStopDistance = 1.8D;

    /* 被地形卡住 / 目标在高处时自动跳 */
    public static boolean autoJump = true;

    /* 每 tick 最大转向角度（度），越小转得越平滑 */
    public static double followRotationSpeed = 12.0D;

    /* 跟随时视角模式：0=跟随Baritone的freelook设置  1=强制自由视角(不转镜头)  2=强制跟随视角(转镜头) */
    public static int followFreeLook = 0;

    /* 锚点模式：开启追踪时记下当前位置为刷新点，击杀目标后自动回锚点再继续追怪 */
    public static boolean anchorMode = true;

    /* 回到锚点多少格算到达（仅在配置文件里可调） */
    public static double anchorReturnDistance = 2.5D;

    /* ---- 连点器（原 autoclick.cfg 的三项）---- */

    /* 点击间隔候选，逗号分隔，单位 tick */
    public static String clickIntervalTicks = DEFAULT_INTERVALS;
    /* 当前选中的间隔下标 */
    public static int clickIntervalIndex = 1;
    /* 是否在 HUD 上显示连点器状态行 */
    public static boolean clickerShowHud = true;

    public static void init(File file) {
        // 必须在 migrateConfigFile 之前取快照：迁移成功后 file 就存在了，判断会永远为 false。
        // 同时要求「没有迁移标记」：否则用户删掉 yuhcore.cfg 想重置时，会被旧文件再灌一次。
        File dir = file.getParentFile() == null ? new File("config") : file.getParentFile();
        File marker = new File(dir, MIGRATION_MARKER);
        boolean freshConfig = !file.isFile() && !marker.isFile();
        boolean fileMigrated = false;
        if (freshConfig) {
            try {
                fileMigrated = migrateConfigFile(file);
            } catch (Throwable t) {
                LOG.warn("[YuhCore] 旧配置迁移失败（不影响启动，继续使用默认值）：" + t);
            }
            try {
                readLegacyClicker(file);
            } catch (Throwable t) {
                LOG.warn("[YuhCore] 旧连点器配置读取失败（继续使用默认值）：" + t);
            }
        }

        config = new Configuration(file);
        MobPresets.init(file);
        load();

        // load() 刚把 clicker 段读成默认值，这里再把迁移来的旧值盖回去并落盘。
        // 只在「首次建账」时应用：autoclick.cfg 我们刻意不删，无条件读会让用户每次启动都被旧值覆盖。
        boolean clickerMigrated = false;
        if (freshConfig && pendingIndex >= 0) {
            if (pendingTicks != null) {
                clickIntervalTicks = pendingTicks;
            }
            clickIntervalIndex = pendingIndex;
            clickerShowHud = pendingHud;
            save();
            clickerMigrated = true;
            LOG.info("[YuhCore] 已迁移连点器设置：间隔=" + clickIntervalTicks
                    + " 下标=" + clickIntervalIndex + " HUD=" + clickerShowHud);
        }
        if (fileMigrated || clickerMigrated) {
            writeMarker(marker);
        }
    }

    /**
     * 1. yuhcore.cfg 不存在、无迁移标记、旧文件存在时才动手；
     * 2. 写 .tmp 再 move（原子），避免半截 cfg 被下次启动当成合法数据读；
     * 3. 回读抽查关键键，读不到说明复制的是空/损坏文件 → 回滚、不写标记；
     * 4. 标记只在成功后写，失败下次启动自动重试；
     * 5. 整段调用方 try/catch，异常只 WARN —— preInit 抛异常等于游戏进不去。
     *
     * @return 是否真的复制成功
     */
    private static boolean migrateConfigFile(File target) throws Exception {
        File dir = target.getParentFile();
        if (dir == null) {
            return false;
        }
        if (target.isFile() || new File(dir, MIGRATION_MARKER).isFile()) {
            return false;
        }
        File legacy = new File(dir, LEGACY_CONFIG);
        if (!legacy.isFile()) {
            return false;
        }
        File tmp = new File(dir, target.getName() + ".tmp");
        Files.copy(legacy.toPath(), tmp.toPath(), StandardCopyOption.REPLACE_EXISTING);
        try {
            Files.move(tmp.toPath(), target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception atomicFailed) {
            // 某些文件系统不支持原子 move，退化为普通 move
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        if (!readBackOk(target)) {
            if (target.delete()) {
                LOG.warn("[YuhCore] 迁移后回读不到旧配置项，已删除新文件并放弃本次迁移");
            }
            return false;
        }
        LOG.info("[YuhCore] 已从 " + LEGACY_CONFIG + " 迁移旧配置到 " + target.getName());
        return true;
    }

    /** 用新 Configuration 打开刚复制出来的文件，抽查几个一定存在的旧键 */
    private static boolean readBackOk(File target) {
        Configuration probe = new Configuration(target);
        probe.load();
        return probe.hasKey(CAT, "trackingRadius") || probe.hasKey(CAT, "mobCategory");
    }

    /**
     * 旧连点器的三项只在内存里读，绝不 save（旧文件保持原样，回退旧 jar 时仍然可用）。
     * 读到的值先放在 pending* 字段里，等 load() 之后再覆盖，避免被默认值冲掉。
     */
    private static void readLegacyClicker(File target) {
        File dir = target.getParentFile();
        if (dir == null) {
            return;
        }
        File legacy = new File(dir, LEGACY_CLICK_CONFIG);
        if (!legacy.isFile()) {
            return;
        }
        Configuration old = new Configuration(legacy);
        old.load();
        String ticks = old.get(CAT, "intervalTicks", DEFAULT_INTERVALS, "legacy").getString();
        if (ticks != null && !ticks.trim().isEmpty()) {
            pendingTicks = ticks;
        }
        pendingIndex = old.get(CAT, "intervalIndex", 1,
                "Index of the currently selected interval.", 0, 63).getInt();
        pendingHud = old.get(CAT, "showHud", true, "legacy").getBoolean();
    }

    private static void writeMarker(File marker) {
        try {
            Files.write(marker.toPath(), ("migrated from " + LEGACY_CONFIG + " / "
                    + LEGACY_CLICK_CONFIG + " at " + System.currentTimeMillis() + "\n")
                    .getBytes(Charset.forName("UTF-8")));
        } catch (Throwable t) {
            LOG.warn("[YuhCore] 写迁移标记失败，下次启动会再试一次：" + t);
        }
    }

    public static void load() {
        trackingRadius = config.get(CAT, "trackingRadius", 16.0D,
                "Tracking radius in blocks (minimum 1)").getDouble(16.0D);

        // 旧版本默认 48 格过大，升级时自动降到 16（只迁移一次，用户手动设过的值不动）
        if (!config.hasKey(CAT, "radiusMigratedV2") && trackingRadius == 48.0D) {
            trackingRadius = 16.0D;
        }
        config.get(CAT, "radiusMigratedV2", true,
                "Internal flag: legacy 48-block default was migrated").getBoolean();

        mobCategory = config.get(CAT, "mobCategory", 0,
                "0=all, 1=hostile, 2=neutral/passive, 3=custom whitelist").getInt();

        customWhitelist = config.get(CAT, "customWhitelist", "cow,zombie,skeleton,creeper",
                "Comma separated entity IDs, used when mobCategory=3").getString();

        renderBox = config.get(CAT, "renderBox", true,
                "Draw a bounding box around each tracked mob").getBoolean();

        renderLine = config.get(CAT, "renderLine", true,
                "Draw a line from the player to each tracked mob").getBoolean();

        showHud = config.get(CAT, "showHud", true,
                "Show target info on the HUD").getBoolean();

        xpHud = config.get(CAT, "xpHud", true,
                "Show the XP-per-minute line on the HUD").getBoolean();

        dmgHud = config.get(CAT, "dmgHud", true,
                "Show the damage-per-second line on the HUD").getBoolean();

        dmgHudColor = config.get(CAT, "dmgHudColor", 0xAA0000,
                "Damage-per-second line color in 0xRRGGBB format", 0, 0xFFFFFF).getInt();

        dmgAttributionMode = config.get(CAT, "dmgAttributionMode", 1,
                "Damage attribution: 0=strict (crosshair + attack/bow), 1=combat window",
                0, 1).getInt();
        if (dmgAttributionMode < 0 || dmgAttributionMode > 1) {
            dmgAttributionMode = 1;
        }

        dmgCombatWindowTicks = config.get(CAT, "dmgCombatWindowTicks", 100,
                "Combat window length in ticks (20 ticks = 1 second)", 20, 600).getInt();
        if (dmgCombatWindowTicks < 20) {
            dmgCombatWindowTicks = 20;
        }
        if (dmgCombatWindowTicks > 600) {
            dmgCombatWindowTicks = 600;
        }

        dmgCombatRange = config.get(CAT, "dmgCombatRange", 24.0D,
                "Combat window radius in blocks", 4.0D, 48.0D).getDouble(24.0D);
        if (dmgCombatRange < 4.0D) {
            dmgCombatRange = 4.0D;
        }
        if (dmgCombatRange > 48.0D) {
            dmgCombatRange = 48.0D;
        }

        autoClearOnJoin = config.get(CAT, "autoClearOnJoin", true,
                "Reset the XP and damage stats on the first join of each server / world").getBoolean();

        // 已自动清零过的服务器 key 列表：逗号分隔，忽略空项（split 会把 "" 拆成 [""]）
        String joinedCsv = config.get(CAT, "xpJoinedServers", "",
                "Comma separated list of server keys whose stats were already auto-cleared").getString();
        joinedServers.clear();
        if (joinedCsv != null && !joinedCsv.trim().isEmpty()) {
            String[] parts = joinedCsv.split(",");
            for (int i = 0; i < parts.length; i++) {
                String part = parts[i];
                if (part == null) {
                    continue;
                }
                String trimmed = part.trim();
                if (!trimmed.isEmpty()) {
                    joinedServers.add(trimmed);
                }
            }
        }

        hudNameColors = config.get(CAT, "hudNameColors", true,
                "Keep the section-sign colour codes in RPG mob names on the HUD (false = plain white)").getBoolean();

        boxColor = config.get(CAT, "boxColor", 0x00FFFF,
                "Box color in 0xRRGGBB format").getInt();

        maxTargets = config.get(CAT, "maxTargets", 32,
                "Maximum number of mobs tracked at once").getInt();

        autoFollow = config.get(CAT, "autoFollow", true,
                "Automatically walk towards the nearest tracked mob").getBoolean();

        followStopDistance = config.get(CAT, "followStopDistance", 1.8D,
                "Stop walking when within this distance of the target").getDouble(1.8D);

        autoJump = config.get(CAT, "autoJump", true,
                "Jump when stuck or when the target is higher up").getBoolean();

        followRotationSpeed = config.get(CAT, "followRotationSpeed", 12.0D,
                "Maximum turn speed in degrees per tick").getDouble(12.0D);

        followFreeLook = config.get(CAT, "followFreeLook", 0,
                "Follow camera mode: 0=respect Baritone freelook, 1=always free look, 2=always follow camera")
                .getInt(0);
        if (followFreeLook < 0 || followFreeLook > 2) {
            followFreeLook = 0;
        }

        anchorMode = config.get(CAT, "anchorMode", true,
                "Return to the spawn anchor after the tracked mob dies").getBoolean();

        anchorReturnDistance = config.get(CAT, "anchorReturnDistance", 2.5D,
                "Distance considered 'back at anchor'").getDouble(2.5D);
        if (anchorReturnDistance < 1.0D) {
            anchorReturnDistance = 1.0D;
        }

        // ---- 连点器段 ----
        clickIntervalTicks = config.get(CAT_CLICK, "intervalTicks", DEFAULT_INTERVALS,
                "Click intervals in ticks, separated by commas. 20 ticks = 1 second.").getString();
        clickIntervalIndex = config.get(CAT_CLICK, "intervalIndex", 1,
                "Index of the currently selected interval.", 0, 63).getInt();
        clickerShowHud = config.get(CAT_CLICK, "showHud", true,
                "Show the clicker status lines in the upper left corner.").getBoolean();

        if (config.hasChanged()) {
            config.save();
        }
        // 白名单/类型可能被方案界面改过，顺便对齐「当前方案」的显示
        MobPresets.syncCurrent();
    }

    /** 把当前内存中的值写回配置文件（GUI 里点保存时调用） */
    public static void save() {
        config.get(CAT, "trackingRadius", 16.0D).set(trackingRadius);
        config.get(CAT, "mobCategory", 0).set(mobCategory);
        config.get(CAT, "customWhitelist", "cow,zombie,skeleton,creeper").set(customWhitelist);
        config.get(CAT, "renderBox", true).set(renderBox);
        config.get(CAT, "renderLine", true).set(renderLine);
        config.get(CAT, "showHud", true).set(showHud);
        config.get(CAT, "xpHud", true).set(xpHud);
        // 2.1.0 新增的三项 + 已清零服务器列表：漏写这几行，GUI 点保存时会被静默抹回默认值
        config.get(CAT, "dmgHud", true).set(dmgHud);
        config.get(CAT, "dmgHudColor", 0xAA0000).set(dmgHudColor);
        config.get(CAT, "dmgAttributionMode", 1).set(dmgAttributionMode);
        config.get(CAT, "dmgCombatWindowTicks", 100).set(dmgCombatWindowTicks);
        config.get(CAT, "dmgCombatRange", 24.0D).set(dmgCombatRange);
        config.get(CAT, "autoClearOnJoin", true).set(autoClearOnJoin);
        config.get(CAT, "xpJoinedServers", "").set(String.join(",", joinedServers));
        config.get(CAT, "hudNameColors", true).set(hudNameColors);
        config.get(CAT, "boxColor", 0x00FFFF).set(boxColor);
        config.get(CAT, "maxTargets", 32).set(maxTargets);
        config.get(CAT, "autoFollow", true).set(autoFollow);
        config.get(CAT, "followStopDistance", 1.8D).set(followStopDistance);
        config.get(CAT, "autoJump", true).set(autoJump);
        config.get(CAT, "followRotationSpeed", 12.0D).set(followRotationSpeed);
        config.get(CAT, "followFreeLook", 0).set(followFreeLook);
        config.get(CAT, "anchorMode", true).set(anchorMode);
        config.get(CAT, "anchorReturnDistance", 2.5D).set(anchorReturnDistance);
        // 连点器三项：漏写这三行，配置界面一保存就会被抹回默认值
        config.get(CAT_CLICK, "intervalTicks", DEFAULT_INTERVALS).set(clickIntervalTicks);
        config.get(CAT_CLICK, "intervalIndex", 1).set(clickIntervalIndex);
        config.get(CAT_CLICK, "showHud", true).set(clickerShowHud);
        if (config.hasChanged()) {
            config.save();
        }
    }

    /** 切间隔时只落这一项，避免为了一个下标重写整份配置 */
    public static void saveClickIntervalIndex() {
        config.get(CAT_CLICK, "intervalIndex", 1).set(clickIntervalIndex);
        if (config.hasChanged()) {
            config.save();
        }
    }

    /** 该服务器 / 存档是否已经自动清零过（见 {@link XpMeter#handleSessionStart}） */
    public static boolean hasJoined(String serverKey) {
        return serverKey != null && joinedServers.contains(serverKey);
    }

    /**
     * 标记已清零并立刻落盘，只写 xpJoinedServers 这一个键（写法同 {@link #saveClickIntervalIndex()}）。
     * 未加成功（已存在）时直接返回，避免每次进服都重写配置。
     */
    public static void markJoined(String serverKey) {
        if (serverKey == null || serverKey.isEmpty()) {
            return;
        }
        if (!joinedServers.add(serverKey)) {
            return;
        }
        config.get(CAT, "xpJoinedServers", "").set(String.join(",", joinedServers));
        if (config.hasChanged()) {
            config.save();
        }
    }
}
