package com.example.yuhcore;

import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.util.text.TextFormatting;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * 怪物方案界面：左边一列是存好的方案，点一下就能整组切换（白名单 + 怪物类型 + 最大目标）。
 *
 * 界面上方实时显示「当前工作区」（配置里正在生效的白名单），
 * 所以「应用方案 = 把方案拉进工作区」、「保存为方案 = 把工作区存成方案」这条关系一目了然。
 *
 * 三种状态的视觉标记（以前只有「已应用」有个极不显眼的圆点，选中哪一行完全看不出来）：
 *   ● 金色 + 绿色文字 + 左侧竖条 = 正在应用的方案
 *   ▸ 黄色文字 + 左侧竖条      = 当前选中行（还没应用）
 *   应用之后整行会闪一下绿框，底部状态行给出明确回执
 *
 * 入口：配置界面的「方案▸」、按键 P（默认）、以及生物选择器里的方案下拉。
 */
public class GuiPresetScreen extends GuiScreen {
    private final GuiScreen parent;

    private static final int ROW_H = 22;
    private static final int LIST_W = 190;

    /** 命名态：没有 / 新建方案 / 给选中方案改名 */
    private static final int MODE_NONE = 0;
    private static final int MODE_NEW = 1;
    private static final int MODE_RENAME = 2;

    /** 应用之后整行闪绿框的时长 */
    private static final long FLASH_MS = 1500L;

    private final List<GuiButton> rowButtons = new ArrayList<GuiButton>();

    private GuiButton applyBtn;
    private GuiButton saveNewBtn;
    private GuiButton overwriteBtn;
    private GuiButton renameBtn;
    private GuiButton deleteBtn;
    private GuiButton backBtn;
    private GuiTextField nameField;

    private int scrollRow;
    private int selected = -1;
    private int namingMode = MODE_NONE;
    private String status = "";

    /** 应用后要闪一下的那一行 */
    private int flashIndex = -1;
    private long flashUntilMs = 0L;

    /** 上一次见到的方案列表版本，用来发现「别的客户端改了方案」 */
    private int shownVersion = -1;

    private int listX;
    private int listTop;
    private int listBottom;

    public GuiPresetScreen(GuiScreen parent) {
        this.parent = parent;
        MobPresets.syncCurrent();
        this.selected = MobPresets.indexOf(MobPresets.current());
        if (this.selected < 0 && MobPresets.size() > 0) {
            this.selected = 0;
        }
    }

    /* ================= 布局 ================= */

    /** 名字输入框那一行：比操作按钮低一点，免得压住「覆盖/改名/删除」 */
    private int nameFieldY() {
        return this.height - 62;
    }

    /** 底部回执/提示行。放在操作按钮之下、返回按钮之上，不会被按钮盖住 */
    private int statusY() {
        return this.height - 40;
    }

    /** 选中方案的内容预览行 */
    private int previewY() {
        return this.height - 52;
    }

    private boolean isNaming() {
        return namingMode != MODE_NONE;
    }

    /* ================= 命名输入框 ================= */

    /** 名字输入框每次都重建，避免二次点击把光标放到奇怪的位置 */
    private void buildNameField(String text) {
        nameField = newNameField();
        nameField.setText(text == null ? "" : text);
        nameField.setFocused(true);
        nameField.setCursorPositionEnd();
    }

    private GuiTextField newNameField() {
        // 标签「方案名:」画在左边，输入框右移，省掉一行高度
        GuiTextField field = new GuiTextField(9, this.fontRenderer, listX + 44, nameFieldY(), 144, 18);
        field.setMaxStringLength(MobPresets.MAX_NAME);
        return field;
    }

    @Override
    public void initGui() {
        String typed = nameField == null ? null : nameField.getText();

        this.buttonList.clear();
        rowButtons.clear();

        int cx = this.width / 2;
        listX = cx - LIST_W / 2;
        listTop = 66;
        // 底部要留出：操作按钮两行 + 名字输入框 + 回执行 + 返回按钮
        listBottom = Math.max(listTop + ROW_H, this.height - 112);

        int actionsY = listBottom + 6;
        applyBtn = new GuiButton(1, listX + 2, actionsY, 92, 18, "应用");
        saveNewBtn = new GuiButton(2, listX + 96, actionsY, 92, 18, "保存为方案");
        overwriteBtn = new GuiButton(3, listX + 2, actionsY + 20, 60, 18, "覆盖");
        renameBtn = new GuiButton(4, listX + 64, actionsY + 20, 60, 18, "改名");
        deleteBtn = new GuiButton(5, listX + 126, actionsY + 20, 62, 18, "删除");
        this.buttonList.add(applyBtn);
        this.buttonList.add(saveNewBtn);
        this.buttonList.add(overwriteBtn);
        this.buttonList.add(renameBtn);
        this.buttonList.add(deleteBtn);

        backBtn = new GuiButton(0, cx - 60, this.height - 26, 120, 20, "返回");
        this.buttonList.add(backBtn);

        nameField = newNameField();
        if (isNaming()) {
            String presetName = namingMode == MODE_RENAME && MobPresets.get(selected) != null
                    ? MobPresets.get(selected).name : null;
            String fallback = presetName != null ? presetName : MobPresets.uniqueName("方案");
            buildNameField(typed != null && !typed.isEmpty() ? typed : fallback);
        }

        shownVersion = MobPresets.version();
        clampScroll();
        rebuildRows();
        refreshButtons();
    }

    /** 方案列表的每一行做成按钮，GuiScreen 统一处理点击/音效，比自己算坐标稳 */
    private void rebuildRows() {
        int visible = visibleRows();
        for (int i = 0; i < visible; i++) {
            int index = scrollRow + i;
            GuiButton row = new GuiButton(100 + i, listX, listTop + i * ROW_H,
                    LIST_W, ROW_H - 2, rowLabel(index));
            row.enabled = index < MobPresets.size();
            rowButtons.add(row);
            this.buttonList.add(row);
        }
    }

    /** 重建列表前先摘掉旧的行按钮，否则 resize / 多开同步之后按钮会叠一层 */
    private void removeRowButtons() {
        this.buttonList.removeAll(rowButtons);
        rowButtons.clear();
    }

    private String rowLabel(int index) {
        MobPresets.Preset preset = MobPresets.get(index);
        if (preset == null) {
            return "";
        }
        boolean applied = preset.name.equals(MobPresets.current());
        String prefix;
        String nameColor;
        if (applied) {
            prefix = TextFormatting.GOLD + "● ";
            nameColor = TextFormatting.GREEN.toString();
        } else if (index == selected) {
            prefix = TextFormatting.YELLOW + "▸ ";
            nameColor = TextFormatting.YELLOW.toString();
        } else {
            prefix = "  ";
            nameColor = TextFormatting.WHITE.toString();
        }
        // 124 是去掉前缀后按钮里能放下的粗略像素宽度，超出就截断，免得文字顶到边框
        String name = this.fontRenderer.trimStringToWidth(preset.name, 124);
        return prefix + nameColor + name + TextFormatting.GRAY + "  " + preset.count() + "种";
    }

    private int visibleRows() {
        return Math.max(1, (listBottom - listTop) / ROW_H);
    }

    private void clampScroll() {
        int maxStart = Math.max(0, MobPresets.size() - visibleRows());
        if (scrollRow > maxStart) {
            scrollRow = maxStart;
        }
        if (scrollRow < 0) {
            scrollRow = 0;
        }
    }

    private void refreshButtons() {
        boolean hasSel = MobPresets.get(selected) != null;
        boolean naming = isNaming();
        applyBtn.enabled = hasSel && !naming;
        overwriteBtn.enabled = hasSel && !naming;
        renameBtn.enabled = hasSel && !naming;
        deleteBtn.enabled = hasSel && !naming;
        saveNewBtn.displayString = naming
                ? (namingMode == MODE_RENAME ? "确认改名" : "确认保存")
                : "保存为方案";
        for (int i = 0; i < rowButtons.size(); i++) {
            int index = scrollRow + i;
            GuiButton row = rowButtons.get(i);
            row.displayString = rowLabel(index);
            row.enabled = index < MobPresets.size();
        }
    }

    /* ================= 绘制 ================= */

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        // 别的客户端改过方案列表：先重建行按钮，再画，避免画到已经错位的数据
        syncIfExternallyChanged();

        this.drawDefaultBackground();
        int cx = this.width / 2;
        this.drawCenteredString(this.fontRenderer,
                TextFormatting.GOLD + "怪物方案", cx, 8, 0xFFFFFF);
        this.drawCenteredString(this.fontRenderer,
                "点一行选中 · 滚轮翻页 · 应用=把方案切到工作区",
                cx, 20, 0xAAAAAA);

        // 当前工作区横幅
        String currentName = MobPresets.current();
        String header = TextFormatting.AQUA + "当前方案: "
                + (currentName.isEmpty()
                    ? TextFormatting.YELLOW + "（未保存的改动）"
                    : TextFormatting.WHITE + currentName)
                + TextFormatting.GRAY + "   " + MobPresets.describeCurrent()
                + " · 类型 " + EntityTracker.categoryName();
        this.drawCenteredString(this.fontRenderer, header, cx, 36, 0xFFFFFF);

        // 列表背景与滚动条（左侧多留 8px 给选中竖条）
        drawRect(listX - 8, listTop - 2, listX + LIST_W + 2, listBottom, 0x60000000);
        if (MobPresets.size() == 0) {
            this.drawCenteredString(this.fontRenderer,
                    TextFormatting.GRAY + "还没有方案，点「保存为方案」把当前白名单存起来",
                    cx, listTop + 20, 0xFFFFFF);
        }
        int maxStart = Math.max(0, MobPresets.size() - visibleRows());
        if (maxStart > 0) {
            int barX = listX + LIST_W + 3;
            int barH = listBottom - listTop;
            drawRect(barX, listTop, barX + 3, listBottom, 0x60FFFFFF);
            int thumbH = Math.max(16, barH * visibleRows() / MobPresets.size());
            int thumbY = listTop + (barH - thumbH) * scrollRow / maxStart;
            drawRect(barX, thumbY, barX + 3, thumbY + thumbH, 0xFFFFD700);
        }

        // 按钮（方案行 + 操作按钮）先画，下面这些覆盖层才不会被它盖住
        super.drawScreen(mouseX, mouseY, partialTicks);

        drawSelectionMarks();

        if (isNaming()) {
            this.fontRenderer.drawStringWithShadow(
                    "方案名:", listX, nameFieldY() + 5, 0xAAAAAA);
            nameField.drawTextBox();
            // 命名中优先显示报错（重名/空名字），没有报错才显示操作提示
            if (status.isEmpty()) {
                this.drawCenteredString(this.fontRenderer,
                        TextFormatting.GRAY + (namingMode == MODE_RENAME
                                ? "回车确认改名 · Esc 取消"
                                : "回车确认保存 · Esc 取消"),
                        cx, statusY(), 0xFFFFFF);
            } else {
                this.drawCenteredString(this.fontRenderer, status, cx, statusY(), 0xFFFFFF);
            }
        } else if (!status.isEmpty()) {
            this.drawCenteredString(this.fontRenderer, status, cx, statusY(), 0xFFFFFF);
        }

        // 选中项详情
        MobPresets.Preset sel = MobPresets.get(selected);
        if (sel != null && !isNaming()) {
            String preview = sel.whitelist.isEmpty() ? "（空）" : MobNames.preview(sel.whitelist, 12);
            this.fontRenderer.drawStringWithShadow(
                    TextFormatting.GRAY + "内容: " + TextFormatting.WHITE + preview,
                    listX, previewY(), 0xFFFFFF);
        }
    }

    /** 选中行：左侧一条金竖条；刚应用的那行：绿色描边闪一下 */
    private void drawSelectionMarks() {
        int visible = visibleRows();
        if (selected >= scrollRow && selected < scrollRow + visible && MobPresets.get(selected) != null) {
            int y = listTop + (selected - scrollRow) * ROW_H;
            drawRect(listX - 6, y, listX - 2, y + ROW_H - 2, 0xFFFFD700);
        }
        if (flashIndex >= 0 && System.currentTimeMillis() < flashUntilMs) {
            int i = flashIndex - scrollRow;
            if (i >= 0 && i < visible) {
                int y = listTop + i * ROW_H;
                int x2 = listX + LIST_W;
                int y2 = y + ROW_H - 2;
                drawRect(listX - 1, y - 1, x2 + 1, y, 0xFF55FF55);
                drawRect(listX - 1, y2, x2 + 1, y2 + 1, 0xFF55FF55);
                drawRect(listX - 1, y, listX, y2, 0xFF55FF55);
                drawRect(x2, y, x2 + 1, y2, 0xFF55FF55);
            }
        } else if (flashIndex >= 0) {
            flashIndex = -1;
        }
    }

    /**
     * 多开同步：另一个客户端存/改名/删除方案之后，本界面的行按钮和选中项都要跟着变。
     * 只重建行按钮，不动输入框和选中集合，正在改名时也不会被打断。
     */
    private void syncIfExternallyChanged() {
        int v = MobPresets.version();
        if (v == shownVersion) {
            return;
        }
        shownVersion = v;
        String keepName = null;
        MobPresets.Preset sel = MobPresets.get(selected);
        if (sel != null) {
            keepName = sel.name;
        }
        removeRowButtons();
        clampScroll();
        rebuildRows();
        if (keepName != null) {
            int i = MobPresets.indexOf(keepName);
            if (i >= 0) {
                selected = i;
            }
        }
        if (selected >= MobPresets.size()) {
            selected = MobPresets.size() - 1;
        }
        if (selected < 0 && !MobPresets.list().isEmpty()) {
            selected = 0;
        }
        revealSelected();
        refreshButtons();
        if (MobPresets.consumeExternalChange()) {
            status = TextFormatting.AQUA + "已同步另一个客户端的方案改动";
            flashIndex = -1;
        }
    }

    /* ================= 交互 ================= */

    @Override
    protected void actionPerformed(GuiButton button) {
        if (button.id >= 100 && button.id < 200) {
            int index = scrollRow + (button.id - 100);
            if (index < MobPresets.size()) {
                selected = index;
                namingMode = MODE_NONE;
                status = "";
                refreshButtons();
            }
            return;
        }
        switch (button.id) {
            case 1:
                applySelected();
                break;
            case 2:
                if (isNaming()) {
                    commitNaming();
                } else {
                    namingMode = MODE_NEW;
                    status = "";
                    buildNameField(MobPresets.uniqueName("方案"));
                    refreshButtons();
                }
                break;
            case 3:
                overwriteSelected();
                break;
            case 4:
                startRename();
                break;
            case 5:
                deleteSelected();
                break;
            case 0:
                goBack();
                break;
            default:
                break;
        }
    }

    private void applySelected() {
        MobPresets.Preset preset = MobPresets.get(selected);
        if (preset == null) {
            return;
        }
        String name = preset.name;
        MobPresets.apply(selected);
        // 方案界面是「直接生效」的入口，这里立刻落盘，退出游戏也不会丢
        Config.save();
        // 应用过程中可能刚好合并了别的客户端的改动，按下标会错位，按名字重新定位
        int idx = MobPresets.indexOf(name);
        if (idx >= 0) {
            selected = idx;
        }
        flashIndex = idx;
        flashUntilMs = System.currentTimeMillis() + FLASH_MS;
        status = TextFormatting.GREEN + "✔ 已应用「" + name + "」· 追踪白名单已切换";
        revealSelected();
        refreshButtons();
    }

    private void commitNaming() {
        String name = nameField.getText().trim();
        if (namingMode == MODE_RENAME) {
            commitRename(name);
            return;
        }
        // 新建：把当前工作区存成新方案
        if (MobPresets.nameTaken(name, -1)) {
            status = TextFormatting.RED + "已有同名方案，换个名字";
            return;
        }
        String finalName = name.isEmpty() ? MobPresets.uniqueName("方案") : name;
        MobPresets.create(finalName, Config.customWhitelist, Config.mobCategory, Config.maxTargets);
        Config.save();
        namingMode = MODE_NONE;
        selected = MobPresets.indexOf(finalName);
        revealSelected();
        refreshButtons();
        status = TextFormatting.GREEN + "✔ 已保存方案: " + finalName;
    }

    /**
     * 改名：只改那个方案的名字，内容一个字都不动。
     * 以前这里错走了「新建」，于是改名会顺手把当前工作区存成新方案 ——
     * 选中未应用的方案改名时，等于用别人的内容覆盖出一个新方案，看起来必须「先应用才能改」。
     */
    private void commitRename(String name) {
        MobPresets.Preset preset = MobPresets.get(selected);
        if (preset == null) {
            namingMode = MODE_NONE;
            refreshButtons();
            return;
        }
        String oldName = preset.name;
        if (name.isEmpty()) {
            status = TextFormatting.RED + "名字不能为空";
            return;
        }
        if (name.equalsIgnoreCase(oldName)) {
            namingMode = MODE_NONE;
            refreshButtons();
            status = TextFormatting.YELLOW + "名字没有变化";
            return;
        }
        if (MobPresets.nameTaken(name, selected)) {
            status = TextFormatting.RED + "已有同名方案，换个名字";
            return;
        }
        if (!MobPresets.rename(selected, name)) {
            status = TextFormatting.RED + "改名失败：名字为空或已被占用";
            return;
        }
        namingMode = MODE_NONE;
        int idx = MobPresets.indexOf(name);
        if (idx >= 0) {
            selected = idx;
        }
        revealSelected();
        refreshButtons();
        status = TextFormatting.GREEN + "✔ 已改名: " + oldName + " → " + name;
    }

    private void overwriteSelected() {
        MobPresets.Preset preset = MobPresets.get(selected);
        if (preset == null) {
            return;
        }
        String name = preset.name;
        MobPresets.overwrite(selected, Config.customWhitelist, Config.mobCategory, Config.maxTargets);
        Config.save();
        int idx = MobPresets.indexOf(name);
        if (idx >= 0) {
            selected = idx;
        }
        flashIndex = idx;
        flashUntilMs = System.currentTimeMillis() + FLASH_MS;
        status = TextFormatting.GREEN + "✔ 已用当前白名单覆盖「" + name + "」";
        refreshButtons();
    }

    private void startRename() {
        MobPresets.Preset preset = MobPresets.get(selected);
        if (preset == null) {
            return;
        }
        namingMode = MODE_RENAME;
        status = "";
        buildNameField(preset.name);
        refreshButtons();
    }

    private void deleteSelected() {
        MobPresets.Preset preset = MobPresets.get(selected);
        if (preset == null) {
            return;
        }
        String name = preset.name;
        MobPresets.delete(selected);
        if (selected >= MobPresets.size()) {
            selected = MobPresets.size() - 1;
        }
        namingMode = MODE_NONE;
        status = TextFormatting.YELLOW + "已删除: " + name;
        clampScroll();
        refreshButtons();
    }

    /** 让选中的方案滚动到可见区域（新建/翻页后调用） */
    private void revealSelected() {
        if (selected < 0) {
            return;
        }
        if (selected < scrollRow) {
            scrollRow = selected;
        } else if (selected >= scrollRow + visibleRows()) {
            scrollRow = selected - visibleRows() + 1;
        }
        clampScroll();
    }

    @Override
    public void handleMouseInput() throws IOException {
        super.handleMouseInput();
        int dw = Mouse.getEventDWheel();
        if (dw == 0) {
            return;
        }
        int maxStart = Math.max(0, MobPresets.size() - visibleRows());
        scrollRow += dw > 0 ? -1 : 1;
        if (scrollRow < 0) {
            scrollRow = 0;
        }
        if (scrollRow > maxStart) {
            scrollRow = maxStart;
        }
        refreshButtons();
    }

    @Override
    protected void keyTyped(char typedChar, int keyCode) throws IOException {
        if (isNaming()) {
            if (keyCode == Keyboard.KEY_RETURN) {
                commitNaming();
                return;
            }
            if (keyCode == Keyboard.KEY_ESCAPE) {
                // Esc 退出命名态，而不是关掉整个界面
                namingMode = MODE_NONE;
                status = "";
                refreshButtons();
                return;
            }
            nameField.textboxKeyTyped(typedChar, keyCode);
            return;
        }
        if (keyCode == Keyboard.KEY_ESCAPE) {
            goBack();
            return;
        }
        super.keyTyped(typedChar, keyCode);
    }

    /** 回上一级。父界面是配置界面时顺手刷新它的白名单输入框，免得还显示旧内容 */
    private void goBack() {
        MobPresets.syncCurrent();
        if (parent instanceof GuiConfigScreen) {
            ((GuiConfigScreen) parent).pullFromConfig();
        }
        this.mc.displayGuiScreen(parent);
    }

    @Override
    protected void mouseClicked(int mouseX, int mouseY, int mouseButton) throws IOException {
        if (isNaming()) {
            nameField.mouseClicked(mouseX, mouseY, mouseButton);
        }
        super.mouseClicked(mouseX, mouseY, mouseButton);
    }
}
