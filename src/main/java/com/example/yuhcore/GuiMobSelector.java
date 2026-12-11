package com.example.yuhcore;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Enchantments;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.TextFormatting;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 可视化生物选择器：网格展示 1.12.2 已注册的所有生物，用刷怪蛋图标代表每个生物。
 * 点击切换选中（附魔高亮 + 金框），悬停显示中文名/注册名，搜索框实时过滤。
 * 确定后把选中的注册名写入 Config.customWhitelist 并切到「自定义白名单」类型。
 */
public class GuiMobSelector extends GuiScreen {
    private final GuiScreen parent;

    /**
     * 从方案列表进来时的初始选中（null = 用当前配置白名单预填）。
     * 用于「应用方案」流程：先按方案内容预选，用户还能顺手增减再确认。
     */
    private final Set<String> initialSelection;

    private static final int COLS = 9;
    private static final int CELL = 36;
    /** 每格的物品图标边长（16 格贴图 + 各自 1px 内缩） */
    private static final int ITEM_H = 18;
    // 标题/副标题/搜索框/方案条/网格各自独立占位，避免文字压框、点击穿透
    private static final int TITLE_Y = 8;
    private static final int SUBTITLE_Y = 19;
    private static final int PRESET_ROW_Y = 33;
    private static final int PRESET_BTN_W = 116;
    private static final int PRESET_BTN_H = 14;
    private static final int SEARCH_Y = 51;
    private static final int GRID_TOP = 83;
    /** 方案条最多显示几个方案，多了提示去方案界面 */
    private static final int PRESET_BTNS_MAX = 4;
    /** 方案条按钮的按钮 id 起点，避免和底部按钮撞 id */
    private static final int PRESET_BTN_ID_BASE = 40;

    private GuiTextField searchField;
    private GuiButton saveBtn;
    private GuiButton cancelBtn;
    private GuiButton clearBtn;
    private GuiButton preset0Btn;
    private GuiButton preset1Btn;
    private GuiButton preset2Btn;
    private GuiButton preset3Btn;
    private GuiButton presetMoreBtn;

    /** 上一次见到的方案列表版本，用来发现「别的客户端改了方案」并重建方案条 */
    private int presetShownVersion = -1;

    /** 全部可选生物（id 字符串，如 minecraft:cow） */
    private final List<String> allEntities = new ArrayList<String>();
    /** 过滤后的生物 */
    private final List<String> filtered = new ArrayList<String>();
    /** 当前选中的生物 id */
    private final Set<String> selected = new LinkedHashSet<String>();
    /** 原有白名单里无法映射到注册名的项（如手输的中文名），保存时原样保留 */
    private final Set<String> passthrough = new LinkedHashSet<String>();

    private int scrollRow = 0;
    private int hoverIndex = -1;
    /** 悬停提示复用同一个列表，避免鼠标停在格子上时每帧新建 */
    private final List<String> hoverTip = new ArrayList<String>();

    public GuiMobSelector(GuiScreen parent) {
        this(parent, null);
    }

    public GuiMobSelector(GuiScreen parent, Set<String> initialSelection) {
        this.parent = parent;
        this.initialSelection = initialSelection;
    }

    @Override
    public void initGui() {
        // 窗口 resize 时 initGui 会被重调且按钮列表不会自动清空
        this.buttonList.clear();
        buildEntityList();

        // 从当前白名单预填选中项：能映射到注册名的标记为选中，
        // 映射不到的（如手输的中文名/类名）放进 passthrough 原样保留，避免丢失
        selected.clear();
        passthrough.clear();
        String source = Config.customWhitelist;
        if (initialSelection != null) {
            // 按方案内容预选：方案里的项同样要过一遍解析，解析不到的原样保留
            StringBuilder sb = new StringBuilder();
            for (String key : initialSelection) {
                if (sb.length() > 0) {
                    sb.append(',');
                }
                sb.append(key);
            }
            source = sb.toString();
        }
        if (source != null) {
            for (String part : source.split("[,，]")) {
                String s = part.trim();
                if (s.isEmpty()) {
                    continue;
                }
                String resolved = resolveToEntityId(s);
                if (resolved != null) {
                    selected.add(normalizeStoredKey(resolved));
                } else {
                    passthrough.add(s);
                }
            }
        }

        applyFilter(searchField == null ? "" : searchField.getText());

        int cx = this.width / 2;
        if (searchField == null) {
            searchField = new GuiTextField(0, this.fontRenderer, cx - 160, SEARCH_Y, 320, 20);
            searchField.setMaxStringLength(128);
        } else {
            searchField.x = cx - 160;
            searchField.y = SEARCH_Y;
        }

        int btnY = this.height - 28;
        saveBtn = new GuiButton(0, cx - 155, btnY, 100, 20, "保存并返回");
        cancelBtn = new GuiButton(1, cx - 50, btnY, 100, 20, "取消");
        clearBtn = new GuiButton(2, cx + 55, btnY, 100, 20, "清空选择");
        this.buttonList.add(saveBtn);
        this.buttonList.add(cancelBtn);
        this.buttonList.add(clearBtn);

        buildPresetBar(cx);
        presetShownVersion = MobPresets.version();
    }

    /** 另一个客户端改过方案：只重建方案条，不动已选的生物（那属于用户当前操作） */
    private void refreshPresetBarIfChanged() {
        if (presetShownVersion == MobPresets.version()) {
            return;
        }
        presetShownVersion = MobPresets.version();
        for (int i = this.buttonList.size() - 1; i >= 0; i--) {
            int id = this.buttonList.get(i).id;
            if (id >= PRESET_BTN_ID_BASE && id <= PRESET_BTN_ID_BASE + PRESET_BTNS_MAX) {
                this.buttonList.remove(i);
            }
        }
        buildPresetBar(this.width / 2);
    }

    /**
     * 方案快捷条：整行「方案: [僵尸] [骷髅] ▸」。
     * 点一个方案就把它的白名单直接灌进当前多选（不覆盖已手选的项），
     * 省得每次重新滚网格找蛋；想整体切换去方案界面。
     */
    private void buildPresetBar(int cx) {
        preset0Btn = null;
        preset1Btn = null;
        preset2Btn = null;
        preset3Btn = null;
        presetMoreBtn = null;

        GuiButton[] slots = new GuiButton[PRESET_BTNS_MAX];
        int count = Math.min(MobPresets.size(), PRESET_BTNS_MAX);
        int totalW = count * PRESET_BTN_W + (count > 0 ? (count - 1) * 4 : 0)
                + (MobPresets.size() > PRESET_BTNS_MAX ? PRESET_BTN_W / 2 + 4 : 0);
        // 左侧留给「方案:」标签 34px
        int x = cx - (totalW + 34) / 2 + 34;
        for (int i = 0; i < count; i++) {
            MobPresets.Preset preset = MobPresets.get(i);
            String label = this.fontRenderer.trimStringToWidth(preset.name, PRESET_BTN_W - 10);
            GuiButton btn = new GuiButton(PRESET_BTN_ID_BASE + i, x,
                    PRESET_ROW_Y, PRESET_BTN_W, PRESET_BTN_H, label);
            this.buttonList.add(btn);
            slots[i] = btn;
            x += PRESET_BTN_W + 4;
        }
        if (MobPresets.size() > PRESET_BTNS_MAX) {
            presetMoreBtn = new GuiButton(PRESET_BTN_ID_BASE + PRESET_BTNS_MAX, x,
                    PRESET_ROW_Y, PRESET_BTN_W / 2, PRESET_BTN_H, "▸");
            this.buttonList.add(presetMoreBtn);
        }
        preset0Btn = slots[0];
        preset1Btn = slots[1];
        preset2Btn = slots[2];
        preset3Btn = slots[3];
    }

    /** 把一个方案的白名单并进当前选择（解析不到的原样带上） */
    private void mergePreset(int index) {
        MobPresets.Preset preset = MobPresets.get(index);
        if (preset == null) {
            return;
        }
        for (String part : preset.whitelist.split("[,，]")) {
            String s = part.trim();
            if (s.isEmpty()) {
                continue;
            }
            String resolved = resolveToEntityId(s);
            if (resolved != null) {
                selected.add(normalizeStoredKey(resolved));
            } else {
                passthrough.add(s);
            }
        }
    }

    /** 枚举所有注册实体，只保留可追踪的活体生物（排除玩家） */
    private void buildEntityList() {
        allEntities.clear();
        for (ResourceLocation id : EntityList.getEntityNameList()) {
            try {
                Class<? extends Entity> cls = EntityList.getClass(id);
                if (cls == null || !EntityLivingBase.class.isAssignableFrom(cls)) {
                    continue;
                }
                if (EntityPlayer.class.isAssignableFrom(cls)) {
                    continue;
                }
                allEntities.add(id.toString());
            } catch (Throwable ignored) {
                // 某些 mod 生物的注册类可能异常，跳过
            }
        }
        Collections.sort(allEntities, new Comparator<String>() {
            @Override
            public int compare(String a, String b) {
                return MobNames.localized(a).compareToIgnoreCase(MobNames.localized(b));
            }
        });
    }

    private void applyFilter(String query) {
        filtered.clear();
        for (String id : allEntities) {
            // 中英文都能搜：中文名 / 注册名 / 本地化名任一命中即可
            if (MobNames.matches(id, query)) {
                filtered.add(id);
            }
        }
        scrollRow = 0;
        hoverIndex = -1;
    }

    /** 把一个白名单项（注册名/中文名/类名）解析成已注册实体的 id，解析不到返回 null */
    private String resolveToEntityId(String raw) {
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if (s.startsWith("minecraft:")) {
            s = s.substring("minecraft:".length());
        }
        for (String id : allEntities) {
            String path = id.contains(":") ? id.substring(id.indexOf(':') + 1) : id;
            if (id.toLowerCase(Locale.ROOT).equals(raw.trim().toLowerCase(Locale.ROOT))
                    || path.toLowerCase(Locale.ROOT).equals(s)
                    || MobNames.localized(id).toLowerCase(Locale.ROOT).equals(s)) {
                return id;
            }
        }
        return null;
    }

    private int gridLeft() {
        return (this.width - COLS * CELL) / 2;
    }

    private int visibleRows() {
        int bottom = this.height - 40; // 留出底部按钮空间
        return Math.max(1, (bottom - GRID_TOP) / CELL);
    }

    private int maxScrollRow() {
        return Math.max(0, (int) Math.ceil(filtered.size() / (double) COLS) - visibleRows());
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        refreshPresetBarIfChanged();
        this.drawDefaultBackground();
        this.drawCenteredString(this.fontRenderer,
                TextFormatting.GOLD + "选择要追踪的生物", this.width / 2, TITLE_Y, 0xFFFFFF);
        this.drawCenteredString(this.fontRenderer,
                "点击蛋选择/取消 · 滚轮翻页 · 悬停看名字 · 已选 " + selected.size() + " 种",
                this.width / 2, SUBTITLE_Y, 0xAAAAAA);

        // 方案快捷条提示：贴在按钮左侧，按钮由 buttonList 绘制
        if (preset0Btn != null) {
            this.fontRenderer.drawStringWithShadow("方案:",
                    preset0Btn.x - 32, PRESET_ROW_Y + 4, 0xAAAAAA);
        } else {
            this.drawCenteredString(this.fontRenderer,
                    TextFormatting.GRAY + "还没有保存的方案（配置界面 → 方案▸ 可新建）",
                    this.width / 2, PRESET_ROW_Y + 4, 0xFFFFFF);
        }

        searchField.drawTextBox();

        Minecraft mc = Minecraft.getMinecraft();
        int left = gridLeft();
        int maxRow = maxScrollRow();
        if (scrollRow > maxRow) {
            scrollRow = maxRow;
        }

        hoverIndex = -1;
        int rows = visibleRows();
        for (int row = 0; row < rows; row++) {
            int dataRow = scrollRow + row;
            for (int col = 0; col < COLS; col++) {
                int index = dataRow * COLS + col;
                if (index >= filtered.size()) {
                    break;
                }
                int x = left + col * CELL;
                int y = GRID_TOP + row * CELL;

                String id = filtered.get(index);
                boolean isSelected = selected.contains(normalizeStoredKey(id));
                boolean hovered = mouseX >= x && mouseX < x + CELL - 2
                        && mouseY >= y && mouseY < y + ITEM_H;
                if (hovered) {
                    hoverIndex = index;
                }

                // 格子底色：选中=深金，悬停=深灰，普通=黑
                int bg = isSelected ? 0x80551000 : (hovered ? 0x80404040 : 0x60000000);
                drawRect(x, y, x + CELL - 2, y + ITEM_H, bg);

                // 选中画金色边框
                if (isSelected) {
                    drawRect(x, y, x + CELL - 2, y + 1, 0xFFFFD700);
                    drawRect(x, y + ITEM_H - 1, x + CELL - 2, y + ITEM_H, 0xFFFFD700);
                    drawRect(x, y, x + 1, y + ITEM_H, 0xFFFFD700);
                    drawRect(x + CELL - 3, y, x + CELL - 2, y + ITEM_H, 0xFFFFD700);
                }

                // 刷怪蛋图标：选中项附魔产生光效
                ItemStack egg = makeEgg(id, isSelected);
                // 图标在格子里居中：横向留白 = (CELL-2-16)/2 = 9，纵向 = (ITEM_H-16)/2 = 1
                mc.getRenderItem().renderItemAndEffectIntoGUI(egg, x + 9, y + 1);
            }
        }

        // 滚动条
        if (maxRow > 0) {
            int barX = left + COLS * CELL + 4;
            int barTop = GRID_TOP;
            int barBottom = GRID_TOP + rows * CELL;
            drawRect(barX, barTop, barX + 4, barBottom, 0x60FFFFFF);
            int thumbH = Math.max(12, (barBottom - barTop) / (maxRow + 1));
            int thumbY = barTop + (int) ((barBottom - barTop - thumbH)
                    * (scrollRow / (double) maxRow));
            drawRect(barX, thumbY, barX + 4, thumbY + thumbH, 0xFFFFD700);
        }

        // 悬停 tooltip
        if (hoverIndex >= 0 && hoverIndex < filtered.size()) {
            String id = filtered.get(hoverIndex);
            boolean sel = selected.contains(normalizeStoredKey(id));
            hoverTip.clear();
            hoverTip.add(TextFormatting.YELLOW + MobNames.localized(id));
            hoverTip.add(TextFormatting.GRAY + id);
            hoverTip.add(sel ? TextFormatting.GREEN + "已选中 · 点击取消"
                        : TextFormatting.AQUA + "点击选中此生物");
            this.drawHoveringText(hoverTip, mouseX, mouseY);
        }

        super.drawScreen(mouseX, mouseY, partialTicks);
    }

    // drawScreen 每帧会为可见的每个格子造一个 ItemStack，打开久了会持续吃内存；
    // 刷怪蛋只是渲染用，按 id 缓存即可，附魔/非附魔两种状态分开。
    private static final java.util.Map<String, ItemStack> EGG_CACHE =
            new java.util.HashMap<String, ItemStack>();
    private static final java.util.Map<String, ItemStack> EGG_ENCHANTED_CACHE =
            new java.util.HashMap<String, ItemStack>();

    /** 造一个刷怪蛋 ItemStack，id 决定颜色和贴图；选中时加附魔触发光效 */
    private static ItemStack makeEgg(String entityId, boolean enchanted) {
        java.util.Map<String, ItemStack> cache = enchanted ? EGG_ENCHANTED_CACHE : EGG_CACHE;
        ItemStack cached = cache.get(entityId);
        if (cached != null) {
            return cached;
        }
        ItemStack egg = new ItemStack(Items.SPAWN_EGG);
        try {
            net.minecraft.item.ItemMonsterPlacer.applyEntityIdToItemStack(
                    egg, new ResourceLocation(entityId));
        } catch (Throwable ignored) {
            // 极少数 mod 生物的 id 无法解析时保留默认蛋
        }
        if (enchanted) {
            egg.addEnchantment(Enchantments.PROTECTION, 1);
        }
        cache.put(entityId, egg);
        return egg;
    }

    /** 选中集合里存的 key：保留命名空间，便于写回白名单；与预填时归一化对齐 */
    private static String normalizeStoredKey(String id) {
        return id.toLowerCase(Locale.ROOT);
    }

    @Override
    protected void mouseClicked(int mouseX, int mouseY, int mouseButton) throws IOException {
        // 先让按钮和搜索框处理
        searchField.mouseClicked(mouseX, mouseY, mouseButton);
        if (superHandled(mouseX, mouseY, mouseButton)) {
            return;
        }

        if (mouseButton != 0) {
            return;
        }
        // 严格判断点击是否落在网格矩形内：只靠整数除法时，搜索框底部(y≈55)
        // 减 GRID_TOP(67) 得负数，Java 整数除法向零截断成 0，会误选第一行蛋。
        int left = gridLeft();
        int right = left + COLS * CELL;
        int bottom = GRID_TOP + visibleRows() * CELL;
        // 每行实际可点区域只有上面的 ITEM_H 高度，整格高度的下半部分是行间空隙
        int row = (mouseY - GRID_TOP) / CELL;
        if (mouseX < left || mouseX >= right || mouseY < GRID_TOP || mouseY >= bottom
                || mouseY - GRID_TOP - row * CELL >= ITEM_H) {
            return;
        }
        int col = (mouseX - left) / CELL;
        if (col < 0 || col >= COLS || row < 0 || row >= visibleRows()) {
            return;
        }
        int index = (scrollRow + row) * COLS + col;
        if (index < 0 || index >= filtered.size()) {
            return;
        }
        String id = filtered.get(index);
        String key = normalizeStoredKey(id);
        if (selected.contains(key)) {
            selected.remove(key);
        } else {
            selected.add(key);
        }
    }

    /** 判断点击是否落在按钮上（让 super.mouseClicked 处理按钮） */
    private boolean superHandled(int mouseX, int mouseY, int mouseButton) throws IOException {
        for (GuiButton btn : this.buttonList) {
            if (mouseX >= btn.x && mouseX < btn.x + btn.width
                    && mouseY >= btn.y && mouseY < btn.y + btn.height) {
                super.mouseClicked(mouseX, mouseY, mouseButton);
                return true;
            }
        }
        return false;
    }

    @Override
    public void handleMouseInput() throws IOException {
        super.handleMouseInput();
        int dw = Mouse.getEventDWheel();
        if (dw != 0) {
            int dir = dw > 0 ? -1 : 1;
            scrollRow += dir;
            int maxRow = maxScrollRow();
            if (scrollRow < 0) {
                scrollRow = 0;
            }
            if (scrollRow > maxRow) {
                scrollRow = maxRow;
            }
        }
    }

    @Override
    protected void keyTyped(char typedChar, int keyCode) throws IOException {
        String before = searchField.getText();
        searchField.textboxKeyTyped(typedChar, keyCode);
        if (!before.equals(searchField.getText())) {
            applyFilter(searchField.getText());
            return;
        }
        if (keyCode == Keyboard.KEY_RETURN) {
            saveAndClose();
        } else if (keyCode == Keyboard.KEY_ESCAPE) {
            showParent();
        }
    }

    @Override
    protected void actionPerformed(GuiButton button) {
        if (button.id >= PRESET_BTN_ID_BASE
                && button.id < PRESET_BTN_ID_BASE + PRESET_BTNS_MAX) {
            int index = button.id - PRESET_BTN_ID_BASE;
            int before = selected.size() + passthrough.size();
            mergePreset(index);
            if (selected.size() + passthrough.size() == before) {
                button.displayString = "已全部选中";
            }
            return;
        }
        if (button.id == PRESET_BTN_ID_BASE + PRESET_BTNS_MAX) {
            // 方案太多，跳去方案界面整组切换。直接把工作区当作「待保存草稿」写回 Config，
            // 否则中途取消会让刚点的方案白点（配置界面里只是改内存，不会先落盘）。
            saveAndClose();
            Config.save();
            this.mc.displayGuiScreen(new GuiPresetScreen(parent));
            return;
        }
        switch (button.id) {
            case 0:
                saveAndClose();
                break;
            case 1:
                showParent();
                break;
            case 2:
                selected.clear();
                break;
            default:
                break;
        }
    }

    private void saveAndClose() {
        StringBuilder sb = new StringBuilder();
        for (String key : selected) {
            if (sb.length() > 0) {
                sb.append(",");
            }
            sb.append(key);
        }
        // 原有无法解析的项（手输中文名等）原样保留
        for (String extra : passthrough) {
            if (sb.length() > 0) {
                sb.append(",");
            }
            sb.append(extra);
        }
        Config.customWhitelist = sb.toString();
        // 选完生物自动切到「自定义白名单」，否则设置不生效
        Config.mobCategory = 3;
        // 手改过白名单就不再等于原方案；内容若正好一致，syncCurrent 会重新认领方案名
        MobPresets.noteWhitelistChanged();
        // 这里只改内存，不写盘：最终由配置界面的「保存并关闭」落盘，「取消」才能整体回滚
        showParent();
    }

    /** 回到配置界面时顺手刷新它上面的白名单输入框（选择器可能整组改过白名单） */
    private void showParent() {
        if (parent instanceof GuiConfigScreen) {
            ((GuiConfigScreen) parent).pullFromConfig();
        }
        this.mc.displayGuiScreen(parent);
    }
}
