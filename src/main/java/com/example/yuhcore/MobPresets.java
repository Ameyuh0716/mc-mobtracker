package com.example.yuhcore;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 怪物方案（预设白名单）：把「自定义白名单」里的那串注册名存成一个个有名字的方案，
 * 需要时一键切过去，不用每次重新点刷怪蛋。
 *
 * 存储位置：config/mobtracker-presets.json（和 yuhcore.cfg 同目录）。
 * 文件名是历史遗留：改名会让用户已存的方案直接"消失"，所以 FILE_NAME 与 HEADER 一律不动。
 * 格式刻意做成「一行一条、Tab 分隔」的纯文本，而不是真 JSON：
 * 1.12.2 时代没有可用的 JSON 库，手写解析器多一堆坑，这种格式改起来也直观：
 *     # 注释行，mobtracker-presets v1
 *     名字 \t 白名单 \t 类型(0-3) \t 最大目标
 *
 * 与 Config 的关系：方案只是「一组值的快照」，应用方案 = 把值写回 Config 静态字段，
 * 真正落盘仍然走 Config.save()，这样配置界面的「取消」还能整体回滚。
 */
public final class MobPresets {
    private MobPresets() {
    }

    public static final int MAX_NAME = 24;

    private static final String FILE_NAME = "mobtracker-presets.json";
    private static final String HEADER = "# mobtracker-presets v1";
    private static final String SEP = "\t";

    /** file 字段会被 Forge 用来显示「Config 目录」，这个不能用 static final，见 init 注释 */
    private static File storageDir = null;

    private static final List<Preset> PRESETS = new ArrayList<Preset>();

    /** 当前正在使用的方案名（仅在内容与方案完全一致时才有值） */
    private static String current = "";

    /** 配置里的 mobCategory 是否已被用户手动改过；改过后同步方案不再覆盖它 */
    private static boolean categoryDirty = false;

    /** 一行方案数据 */
    public static final class Preset {
        public String name;
        public String whitelist;
        public int category;
        public int maxTargets;

        public Preset(String name, String whitelist, int category, int maxTargets) {
            this.name = name;
            this.whitelist = whitelist == null ? "" : whitelist.trim();
            this.category = category;
            this.maxTargets = maxTargets;
        }

        public Preset copy() {
            return new Preset(name, whitelist, category, maxTargets);
        }

        /** 白名单拆分后的项数，界面上显示「N 种」用 */
        public int count() {
            int n = 0;
            for (String part : whitelist.split("[,，]")) {
                if (!part.trim().isEmpty()) {
                    n++;
                }
            }
            return n;
        }
    }

    /* ================= 加载 / 保存 ================= */

    public static void init(File suggestedConfigFile) {
        File dir = suggestedConfigFile == null ? null : suggestedConfigFile.getParentFile();
        if (dir == null) {
            dir = new File("config");
        }
        storageDir = dir;
        load();
    }

    public static List<Preset> list() {
        return PRESETS;
    }

    public static int size() {
        return PRESETS.size();
    }

    public static Preset get(int index) {
        return (index >= 0 && index < PRESETS.size()) ? PRESETS.get(index) : null;
    }

    public static String current() {
        return current;
    }

    private static File file() {
        return new File(storageDir == null ? new File("config") : storageDir, FILE_NAME);
    }

    /** 读取方案文件。文件不存在、行坏了都跳过，不影响其它行 */
    private static void load() {
        PRESETS.clear();
        current = "";
        categoryDirty = false;
        File f = file();
        if (!f.isFile()) {
            return;
        }
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new InputStreamReader(
                    new FileInputStream(f), Charset.forName("UTF-8")));
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                String[] cols = line.split(SEP, -1);
                if (cols.length < 2) {
                    continue; // 至少要有名字和白名单
                }
                String name = cols[0].trim();
                if (name.isEmpty()) {
                    continue;
                }
                int category = 3;
                int maxTargets = 0;
                try {
                    if (cols.length >= 3 && !cols[2].trim().isEmpty()) {
                        category = Integer.parseInt(cols[2].trim());
                    }
                } catch (NumberFormatException ignored) {
                }
                try {
                    if (cols.length >= 4 && !cols[3].trim().isEmpty()) {
                        maxTargets = Integer.parseInt(cols[3].trim());
                    }
                } catch (NumberFormatException ignored) {
                }
                if (category < 0 || category > 3) {
                    category = 3;
                }
                PRESETS.add(new Preset(name, cols[1], category, maxTargets));
            }
        } catch (Throwable ignored) {
            // 文件被占用 / 编码异常：方案为空即可，不影响其它功能
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    /** 写回方案文件。方案列表的变动（新建/改名/删除/覆盖）都在这里落盘 */
    public static void save() {
        File f = file();
        Writer writer = null;
        try {
            File parent = f.getParentFile();
            if (parent != null && !parent.isDirectory()) {
                parent.mkdirs();
            }
            writer = new OutputStreamWriter(new FileOutputStream(f), Charset.forName("UTF-8"));
            writer.write(HEADER + "\n");
            for (Preset p : PRESETS) {
                writer.write(sanitize(p.name) + SEP + sanitize(p.whitelist) + SEP
                        + p.category + SEP + p.maxTargets + "\n");
            }
            writer.flush();
        } catch (Throwable ignored) {
            // 写不进去（只读盘等）时方案只活在内存里，不崩游戏
        } finally {
            if (writer != null) {
                try {
                    writer.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    /* ================= 增删改 ================= */

    public static int indexOf(String name) {
        if (name == null) {
            return -1;
        }
        for (int i = 0; i < PRESETS.size(); i++) {
            if (PRESETS.get(i).name.equalsIgnoreCase(name)) {
                return i;
            }
        }
        return -1;
    }

    /** 名字是否已被别的方案占用。exceptIndex 为要排除的那一项（改名时就是自己） */
    public static boolean nameTaken(String name, int exceptIndex) {
        int i = indexOf(name);
        return i >= 0 && i != exceptIndex;
    }

    /**
     * 把当前白名单/类型存成新方案。名字重复或为空时自动改名（方案 1、方案 2 ...）。
     * @return 新建出来的方案
     */
    public static Preset create(String name, String whitelist, int category, int maxTargets) {
        String finalName = (name == null ? "" : name.trim());
        if (finalName.isEmpty() || nameTaken(finalName, -1)) {
            finalName = uniqueName(finalName.isEmpty() ? "新方案" : finalName);
        }
        Preset preset = new Preset(finalName, whitelist, category, maxTargets);
        PRESETS.add(preset);
        current = finalName;
        save();
        return preset;
    }

    /** 用当前白名单覆盖已有方案的内容（名字、位置不变） */
    public static void overwrite(int index, String whitelist, int category, int maxTargets) {
        Preset preset = get(index);
        if (preset == null) {
            return;
        }
        preset.whitelist = whitelist == null ? "" : whitelist.trim();
        preset.category = category;
        preset.maxTargets = maxTargets;
        current = preset.name;
        save();
    }

    /**
     * 改名。名字为空或与他人重复时不做改动。
     * @return 改名成功返回 true
     */
    public static boolean rename(int index, String newName) {
        Preset preset = get(index);
        if (preset == null) {
            return false;
        }
        String trimmed = sanitize(newName == null ? "" : newName.trim());
        if (trimmed.isEmpty() || nameTaken(trimmed, index)) {
            return false;
        }
        boolean wasCurrent = preset.name.equals(current);
        preset.name = trimmed;
        if (wasCurrent) {
            current = trimmed;
        }
        save();
        return true;
    }

    public static void delete(int index) {
        Preset preset = get(index);
        if (preset == null) {
            return;
        }
        if (preset.name.equals(current)) {
            current = "";
        }
        PRESETS.remove(index);
        save();
    }

    /* ================= 应用到配置 ================= */

    /**
     * 应用方案：把白名单写回 Config，并切到自定义白名单类型。
     * 只改内存，落盘交给配置界面的「保存并关闭」；方案界面里直接切换时由调用方再 Config.save()。
     */
    public static void apply(int index) {
        Preset preset = get(index);
        if (preset == null) {
            return;
        }
        Config.customWhitelist = preset.whitelist;
        // 按方案存下时的类型走（存的时候就是当时 Config.mobCategory 的快照）
        Config.mobCategory = preset.category;
        if (preset.maxTargets > 0) {
            Config.maxTargets = preset.maxTargets;
        }
        current = preset.name;
        categoryDirty = false;
    }

    /**
     * 配置里手改白名单之后调用：找出内容与当前配置完全一致的方案。
     * 找到就把 current 指向它，否则 current 清空（表示「未保存的改动」）。
     * 直接走 MobPresets.create / apply 建立的关系不受这里影响，所以先比名字再比内容。
     */
    public static void syncCurrent() {
        if (current != null && !current.isEmpty()) {
            Preset named = get(indexOf(current));
            if (named != null && matches(named)) {
                return;
            }
        }
        String whitelist = body(Config.customWhitelist);
        for (int i = 0; i < PRESETS.size(); i++) {
            Preset p = PRESETS.get(i);
            if (body(p.whitelist).equals(whitelist)
                    && (categoryDirty || p.category == Config.mobCategory)) {
                current = p.name;
                return;
            }
        }
        current = "";
    }

    /** 方案内容是否就是当前配置 */
    private static boolean matches(Preset p) {
        return body(p.whitelist).equals(body(Config.customWhitelist))
                && (categoryDirty || p.category == Config.mobCategory);
    }

    /** 当前工作区白名单变了（改白名单时调用）。方案内容没变则保留 current，否则标记为未保存改动 */
    public static void noteWhitelistChanged() {
        if (current != null && !current.isEmpty()) {
            Preset named = get(indexOf(current));
            if (named != null && matches(named)) {
                return;
            }
        }
        current = "";
    }

    /**
     * 手动改了怪物类型。类型不再参与方案匹配（毕竟同一份白名单可能就是要在不同类型下用），
     * 但白名单没变时仍然算原方案。
     */
    public static void noteCategoryChanged() {
        categoryDirty = true;
        noteWhitelistChanged();
    }

    /** 当前配置摘要，界面上显示「未保存的改动」时用 */
    public static String describeCurrent() {
        String whitelist = Config.customWhitelist == null ? "" : Config.customWhitelist.trim();
        if (whitelist.isEmpty()) {
            return "未选择任何生物";
        }
        int n = 0;
        for (String part : whitelist.split("[,，]")) {
            if (!part.trim().isEmpty()) {
                n++;
            }
        }
        return n + " 种生物";
    }

    /* ================= 工具 ================= */

    /**
     * 生成不重名的名字：原名字、原名字 2、原名字 3 ...
     * 超出长度上限时截断，避免按钮上文字溢出。
     */
    public static String uniqueName(String base) {
        String root = sanitize(base == null ? "" : base.trim());
        if (root.isEmpty()) {
            root = "新方案";
        }
        if (!nameTaken(root, -1)) {
            return root;
        }
        for (int i = 2; i < 1000; i++) {
            String candidate = root + " " + i;
            if (!nameTaken(candidate, -1)) {
                return candidate;
            }
        }
        return root + " " + System.currentTimeMillis() % 1000;
    }

    /** 去掉换行/Tab（会破坏文件格式）并截断长度 */
    private static String sanitize(String s) {
        if (s == null) {
            return "";
        }
        String out = s.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ');
        if (out.length() > MAX_NAME * 4) {
            out = out.substring(0, MAX_NAME * 4);
        }
        return out;
    }

    /** 白名单归一化成可比较的形式：去空格、去空项、小写、排序，方便判断两份白名单是否等价 */
    private static String body(String whitelist) {
        if (whitelist == null) {
            return "";
        }
        List<String> parts = new ArrayList<String>();
        for (String part : whitelist.split("[,，]")) {
            String item = part.trim().toLowerCase(Locale.ROOT);
            if (!item.isEmpty() && !parts.contains(item)) {
                parts.add(item);
            }
        }
        java.util.Collections.sort(parts);
        StringBuilder sb = new StringBuilder();
        for (String item : parts) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(item);
        }
        return sb.toString();
    }
}
