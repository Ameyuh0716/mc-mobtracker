package com.example.mobtracker;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.resources.I18n;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Enchantments;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.TextFormatting;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.registry.EntityEntry;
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

    private static final int COLS = 9;
    private static final int CELL = 36;
    // 标题/副标题/搜索框/网格各自独立占位，避免文字压框、点击穿透
    private static final int TITLE_Y = 8;
    private static final int SUBTITLE_Y = 19;
    private static final int SEARCH_Y = 35;
    private static final int GRID_TOP = 67;

    private GuiTextField searchField;
    private GuiButton saveBtn;
    private GuiButton cancelBtn;
    private GuiButton clearBtn;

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

    public GuiMobSelector(GuiScreen parent) {
        this.parent = parent;
    }

    @Override
    public void initGui() {
        buildEntityList();

        // 从当前白名单预填选中项：能映射到注册名的标记为选中，
        // 映射不到的（如手输的中文名/类名）放进 passthrough 原样保留，避免丢失
        selected.clear();
        passthrough.clear();
        if (Config.customWhitelist != null) {
            for (String part : Config.customWhitelist.split("[,，]")) {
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
                return displayName(a).compareToIgnoreCase(displayName(b));
            }
        });
    }

    private void applyFilter(String query) {
        filtered.clear();
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        for (String id : allEntities) {
            if (q.isEmpty()
                    || id.toLowerCase(Locale.ROOT).contains(q)
                    || displayName(id).toLowerCase(Locale.ROOT).contains(q)) {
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
                    || displayName(id).toLowerCase(Locale.ROOT).equals(s)) {
                return id;
            }
        }
        return null;
    }

    /** 取生物的本地化显示名：中文客户端显示“鸡”“牛”，找不到翻译时退回注册名 */
    private static String displayName(String id) {
        try {
            ResourceLocation rl = new ResourceLocation(id);
            EntityEntry entry = ForgeRegistries.ENTITIES.getValue(rl);
            if (entry != null) {
                String key = entry.getName();
                if (key != null && !key.isEmpty()) {
                    String translated = I18n.format(key);
                    if (translated != null && !translated.isEmpty() && !translated.equals(key)) {
                        return translated;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        int colon = id.lastIndexOf(':');
        return colon >= 0 ? id.substring(colon + 1) : id;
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
        this.drawDefaultBackground();
        this.drawCenteredString(this.fontRenderer,
                TextFormatting.GOLD + "选择要追踪的生物", this.width / 2, TITLE_Y, 0xFFFFFF);
        this.drawCenteredString(this.fontRenderer,
                "点击蛋选择/取消 · 滚轮翻页 · 悬停看名字 · 已选 " + selected.size() + " 种",
                this.width / 2, SUBTITLE_Y, 0xAAAAAA);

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
                        && mouseY >= y && mouseY < y + CELL - 2;
                if (hovered) {
                    hoverIndex = index;
                }

                // 格子底色：选中=深金，悬停=深灰，普通=黑
                int bg = isSelected ? 0x80551000 : (hovered ? 0x80404040 : 0x60000000);
                drawRect(x, y, x + CELL - 2, y + CELL - 2, bg);

                // 选中画金色边框
                if (isSelected) {
                    drawRect(x, y, x + CELL - 2, y + 1, 0xFFFFD700);
                    drawRect(x, y + CELL - 3, x + CELL - 2, y + CELL - 2, 0xFFFFD700);
                    drawRect(x, y, x + 1, y + CELL - 2, 0xFFFFD700);
                    drawRect(x + CELL - 3, y, x + CELL - 2, y + CELL - 2, 0xFFFFD700);
                }

                // 刷怪蛋图标：选中项附魔产生光效
                ItemStack egg = makeEgg(id, isSelected);
                mc.getRenderItem().renderItemAndEffectIntoGUI(egg, x + 10, y + 9);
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
            List<String> tip = new ArrayList<String>();
            tip.add(TextFormatting.YELLOW + displayName(id));
            tip.add(TextFormatting.GRAY + id);
            tip.add(sel ? TextFormatting.GREEN + "已选中 · 点击取消"
                        : TextFormatting.AQUA + "点击选中此生物");
            this.drawHoveringText(tip, mouseX, mouseY);
        }

        super.drawScreen(mouseX, mouseY, partialTicks);
    }

    /** 造一个刷怪蛋 ItemStack，id 决定颜色和贴图；选中时加附魔触发光效 */
    private static ItemStack makeEgg(String entityId, boolean enchanted) {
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
        if (mouseX < left || mouseX >= right || mouseY < GRID_TOP || mouseY >= bottom) {
            return;
        }
        int col = (mouseX - left) / CELL;
        int row = (mouseY - GRID_TOP) / CELL;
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
            this.mc.displayGuiScreen(parent);
        }
    }

    @Override
    protected void actionPerformed(GuiButton button) {
        switch (button.id) {
            case 0:
                saveAndClose();
                break;
            case 1:
                this.mc.displayGuiScreen(parent);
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
        // 这里只改内存，不写盘：最终由配置界面的「保存并关闭」落盘，「取消」才能整体回滚
        this.mc.displayGuiScreen(parent);
    }
}
