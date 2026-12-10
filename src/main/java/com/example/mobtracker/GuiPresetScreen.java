package com.example.mobtracker;

import net.minecraft.client.Minecraft;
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
 * 入口：配置界面的「方案▸」、按键 P（默认）、以及生物选择器里的方案下拉。
 */
public class GuiPresetScreen extends GuiScreen {
    private final GuiScreen parent;

    private static final int ROW_H = 22;
    private static final int LIST_W = 190;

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
    /** 正落在「保存为方案」按钮上时，下方出现名字输入框 */
    private boolean naming;
    private String status = "";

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

    /* ================= 命名输入框 ================= */

    private int fieldY() {
        return this.height - 104 + 6 + 42;
    }

    /** 名字输入框每次都重建，避免二次点击把光标放到奇怪的位置 */
    private void buildNameField(String text) {
        nameField = newNameField();
        nameField.setText(text);
        nameField.setFocused(true);
        nameField.setCursorPositionEnd();
    }

    private GuiTextField newNameField() {
        GuiTextField field = new GuiTextField(9, this.fontRenderer, listX + 2, fieldY(), 186, 18);
        field.setMaxStringLength(MobPresets.MAX_NAME);
        return field;
    }

    @Override
    public void initGui() {
        this.buttonList.clear();
        rowButtons.clear();

        int cx = this.width / 2;
        listX = cx - LIST_W / 2;
        listTop = 66;
        listBottom = this.height - 104;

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
        if (naming) {
            buildNameField(MobPresets.uniqueName("方案"));
        }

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

    private String rowLabel(int index) {
        MobPresets.Preset preset = MobPresets.get(index);
        if (preset == null) {
            return "";
        }
        String prefix = preset.name.equals(MobPresets.current())
                ? TextFormatting.GOLD + "● " : TextFormatting.WHITE + "  ";
        // 132 是去掉前缀后按钮里能放下的粗略像素宽度，超出就截断，免得文字顶到边框
        String name = this.fontRenderer.trimStringToWidth(preset.name, 132);
        return prefix + name + TextFormatting.GRAY + "  " + preset.count() + "种";
    }

    private int visibleRows() {
        return Math.max(1, (this.height - 104 - 66) / ROW_H);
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
        MobPresets.Preset sel = MobPresets.get(selected);
        boolean hasSel = sel != null;
        applyBtn.enabled = hasSel;
        overwriteBtn.enabled = hasSel;
        renameBtn.enabled = hasSel;
        deleteBtn.enabled = hasSel;
        saveNewBtn.displayString = naming ? "确认保存" : "保存为方案";
        overwriteBtn.enabled = hasSel && !naming;
        renameBtn.enabled = hasSel && !naming;
        deleteBtn.enabled = hasSel && !naming;
        applyBtn.enabled = hasSel && !naming;
        for (int i = 0; i < rowButtons.size(); i++) {
            int index = scrollRow + i;
            rowButtons.get(i).displayString = rowLabel(index);
            rowButtons.get(i).enabled = index < MobPresets.size();
        }
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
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

        // 列表背景与滚动条
        drawRect(listX - 2, listTop - 2, listX + LIST_W + 2, listBottom, 0x60000000);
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

        if (naming) {
            this.fontRenderer.drawStringWithShadow(
                    "方案名:", listX + 2, nameField.y - 11, 0xAAAAAA);
            nameField.drawTextBox();
            this.drawCenteredString(this.fontRenderer,
                    TextFormatting.GRAY + "回车确认 · Esc 取消",
                    cx, nameField.y + 24, 0xFFFFFF);
        }

        if (!status.isEmpty()) {
            this.drawCenteredString(this.fontRenderer, status, cx, nameField.y + 24, 0xFFFFFF);
        }

        // 选中项详情
        MobPresets.Preset sel = MobPresets.get(selected);
        if (sel != null && !naming) {
            String preview = sel.whitelist.isEmpty() ? "（空）" : MobNames.preview(sel.whitelist, 12);
            this.fontRenderer.drawStringWithShadow(
                    TextFormatting.GRAY + "内容: " + TextFormatting.WHITE + preview,
                    listX, this.height - 44, 0xFFFFFF);
        }

        super.drawScreen(mouseX, mouseY, partialTicks);
    }

    @Override
    protected void actionPerformed(GuiButton button) {
        if (button.id >= 100 && button.id < 200) {
            int index = scrollRow + (button.id - 100);
            if (index < MobPresets.size()) {
                selected = index;
                naming = false;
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
                if (naming) {
                    commitNaming();
                } else {
                    naming = true;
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
        MobPresets.apply(selected);
        // 方案界面是「直接生效」的入口，这里立刻落盘，退出游戏也不会丢
        Config.save();
        status = TextFormatting.GREEN + "已应用: " + preset.name;
        refreshButtons();
    }

    private void commitNaming() {
        String name = nameField.getText().trim();
        if (MobPresets.nameTaken(name, -1)) {
            status = TextFormatting.RED + "已有同名方案，换个名字";
            return;
        }
        String finalName = name.isEmpty() ? MobPresets.uniqueName("方案") : name;
        MobPresets.create(finalName, Config.customWhitelist, Config.mobCategory, Config.maxTargets);
        Config.save();
        naming = false;
        selected = MobPresets.indexOf(finalName);
        revealSelected();
        status = TextFormatting.GREEN + "已保存方案: " + finalName;
        refreshButtons();
    }

    private void overwriteSelected() {
        MobPresets.Preset preset = MobPresets.get(selected);
        if (preset == null) {
            return;
        }
        MobPresets.overwrite(selected, Config.customWhitelist, Config.mobCategory, Config.maxTargets);
        Config.save();
        status = TextFormatting.GREEN + "已用当前白名单覆盖: " + preset.name;
        refreshButtons();
    }

    private void startRename() {
        MobPresets.Preset preset = MobPresets.get(selected);
        if (preset == null) {
            return;
        }
        naming = true;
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
        if (naming) {
            if (keyCode == Keyboard.KEY_RETURN) {
                commitNaming();
                return;
            }
            if (keyCode == Keyboard.KEY_ESCAPE) {
                // Esc 退出命名态，而不是关掉整个界面
                naming = false;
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
        if (naming) {
            nameField.mouseClicked(mouseX, mouseY, mouseButton);
        }
        super.mouseClicked(mouseX, mouseY, mouseButton);
    }
}
