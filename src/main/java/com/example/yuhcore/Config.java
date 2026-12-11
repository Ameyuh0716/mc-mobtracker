package com.example.yuhcore;

import net.minecraftforge.common.config.Configuration;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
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
    private static double pendingSeconds;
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

    /* 每个服务器 / 单人存档首次进服时是否自动清零经验统计 */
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

    /* ---- 连点器 ---- */

    /**
     * 连点间隔（秒），0.1~300.0，落盘一位小数（键 clicker.intervalSeconds）。
     * 内部由 Clicker 换算成 tick（0.1s = 2 tick）；配置里存秒是为了让人能直读。
     */
    public static double clickIntervalSeconds = 1.0D;

    /* 点击模式：0=关 1=左键 2=右键 3=双击（左→隔1tick→右）4=长按右键。顺序即 HUD 文案顺序，别重排 */
    public static int clickMode = 0;

    /**
     * 旧的「候选档位 CSV + 当前下标」：**只作为迁移读取源**，不再写回。
     * save() 里刻意不写这两个键，否则用户已经换算好的秒数会被旧档位又盖回去。
     */
    public static String clickIntervalTicks = DEFAULT_INTERVALS;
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
        if (freshConfig && pendingSeconds > 0.0D) {
            clickIntervalSeconds = clampSeconds(pendingSeconds);
            clickerShowHud = pendingHud;
            save();
            clickerMigrated = true;
            LOG.info("[YuhCore] 已迁移连点器设置：间隔=" + clickIntervalSeconds
                    + "s HUD=" + clickerShowHud);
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
     * 旧连点器的两项只在内存里读，绝不 save（旧文件保持原样，回退旧 jar 时仍然可用）。
     * 旧档位是一个 tick 数组 + 下标，这里按同样的规则取值后换算成秒，交给 pendingSeconds。
     * 读到的值等 load() 之后再覆盖，避免被默认值冲掉。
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
        int index = old.get(CAT, "intervalIndex", 1,
                "Index of the currently selected interval.", 0, 63).getInt();
        int legacyTicks = pickTickValue(ticks, index);
        if (legacyTicks > 0) {
            pendingSeconds = roundSeconds(legacyTicks / 20.0D);
        }
        pendingHud = old.get(CAT, "showHud", true, "legacy").getBoolean();
    }

    /**
     * 从旧「逗号分隔的 tick 档位 + 下标」里取值，规则与旧 Clicker.applyConfig 完全一致：
     * 跳过空项与非正整数、去重、下标越界钳制。取不到返回 -1。
     */
    private static int pickTickValue(String csv, int index) {
        if (csv == null) {
            return -1;
        }
        List<Integer> values = new ArrayList<Integer>();
        String[] parts = csv.split("[,;\\s]+");
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i];
            if (part == null || part.isEmpty()) {
                continue;
            }
            try {
                int value = Integer.parseInt(part.trim());
                if (value > 0 && !values.contains(value)) {
                    values.add(value);
                }
            } catch (NumberFormatException ignored) {
            }
        }
        if (values.isEmpty()) {
            return -1;
        }
        int safe = index < 0 ? 0 : (index >= values.size() ? values.size() - 1 : index);
        return values.get(safe);
    }

    /** 0.1~300.0，四舍五入到一位小数；NaN 视为非法，回落到默认 1.0 */
    public static double clampSeconds(double seconds) {
        if (Double.isNaN(seconds)) {
            return 1.0D;
        }
        double value = seconds < 0.1D ? 0.1D : (seconds > 300.0D ? 300.0D : seconds);
        return roundSeconds(value);
    }

    /** 统一的一位小数取整（避开 String.format 的区域差异） */
    public static double roundSeconds(double seconds) {
        return Math.round(seconds * 10.0D) / 10.0D;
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

        autoClearOnJoin = config.get(CAT, "autoClearOnJoin", true,
                "Reset the XP stats on the first join of each server / world").getBoolean();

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
        // 旧档位（CSV + 下标）先读一遍：Forge 的 save() 只写「本次运行 get 过的属性」，
        // 不读就会把旧键从文件里修剪掉，用户回退旧 jar 时值就没了；同时首次升级要靠它换算秒数。
        clickIntervalTicks = config.get(CAT_CLICK, "intervalTicks", DEFAULT_INTERVALS,
                "Legacy: intervals in ticks (only read during migration).").getString();
        clickIntervalIndex = config.get(CAT_CLICK, "intervalIndex", 1,
                "Legacy: index of the selected interval (only read during migration).", 0, 63).getInt();

        // 迁移判据只能是「文件里有没有新键」：老用户的 yuhcore-migrated 标记早就写过了，
        // 拿标记判断会让所有老用户永远不迁移。
        boolean hasSecondsKey = config.hasKey(CAT_CLICK, "intervalSeconds");
        double seconds = config.get(CAT_CLICK, "intervalSeconds", 1.0D,
                "Click interval in seconds (0.1 - 300.0, one decimal). 0.1s = 2 ticks.").getDouble(1.0D);
        if (!hasSecondsKey) {
            int legacyTicks = pickTickValue(clickIntervalTicks, clickIntervalIndex);
            if (legacyTicks > 0) {
                double converted = roundSeconds(legacyTicks / 20.0D);
                LOG.info("[YuhCore] 连点间隔迁移：tick=" + legacyTicks + "（档位 "
                        + clickIntervalIndex + "，旧值 " + clickIntervalTicks + "）→ "
                        + converted + "s");
                seconds = converted;
            }
        }
        clickIntervalSeconds = clampSeconds(seconds);
        config.get(CAT_CLICK, "intervalSeconds", 1.0D).set(clickIntervalSeconds);

        clickMode = config.get(CAT_CLICK, "mode", 0,
                "Click mode: 0=off, 1=left, 2=right, 3=double (left then right), 4=hold right",
                0, 4).getInt();
        config.get(CAT_CLICK, "mode", 0).set(clickMode);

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
        // 2.1.0 新增两项（进服自动清零 + 已清列表）：漏写会被 GUI 点保存时静默抹回默认值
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
        // 连点器三项：间隔（秒）+ 模式 + HUD 开关，三个都必须写，漏一行 GUI 一保存就被抹回默认值
        config.get(CAT_CLICK, "intervalSeconds", 1.0D).set(clickIntervalSeconds);
        config.get(CAT_CLICK, "mode", 0).set(clickMode);
        config.get(CAT_CLICK, "showHud", true).set(clickerShowHud);
        if (config.hasChanged()) {
            config.save();
        }
    }

    /** 切模式时只落这一项，避免为一个整数重写整份配置 */
    public static void saveClickMode() {
        config.get(CAT_CLICK, "mode", 0).set(clickMode);
        if (config.hasChanged()) {
            config.save();
        }
    }

    /** 该服务器 / 存档是否已经自动清零过（见 {@link XpMeter#handleSessionStart}） */
    public static boolean hasJoined(String serverKey) {
        return serverKey != null && joinedServers.contains(serverKey);
    }

    /**
     * 标记已清零并立刻落盘，只写 xpJoinedServers 这一个键（写法同 {@link #saveClickMode()}）。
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
