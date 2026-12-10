package com.example.mobtracker;

import net.minecraftforge.common.config.Configuration;

import java.io.File;

/**
 * 配置文件读写。使用 Forge 自带的 Configuration，保存在 config/mobtracker.cfg。
 */
public class Config {
    private static Configuration config;
    private static final String CAT = "general";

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

    public static void init(File file) {
        config = new Configuration(file);
        MobPresets.init(file);
        load();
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
        if (config.hasChanged()) {
            config.save();
        }
    }
}
