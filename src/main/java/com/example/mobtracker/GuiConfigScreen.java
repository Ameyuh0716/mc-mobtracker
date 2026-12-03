package com.example.mobtracker;

import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraftforge.fml.client.config.GuiSlider;
import org.lwjgl.input.Keyboard;

import java.io.IOException;

/**
 * 配置界面（按 O 打开）。所有设置改完点“保存并关闭”写入配置文件。
 * 实时生效：改动直接写回 Config 静态字段，渲染/Tick 下一帧就会用到。
 */
public class GuiConfigScreen extends GuiScreen {
    private final GuiScreen parent;

    /** 打开界面时的配置快照，「取消」时整体回滚 */
    private final Snapshot snapshot;
    /** 是否已经走过保存 / 取消流程，防止 onGuiClosed 重复处理 */
    private boolean finished;
    /** 正在打开子界面（生物选择器）时不要落盘，否则「取消」会失效 */
    private boolean suppressSaveOnClose;

    private GuiSlider anchorRadiusSlider;
    private GuiButton categoryBtn;
    private GuiTextField whitelistField;
    private GuiButton pickerBtn; // 打开可视化生物选择器
    private int whitelistLabelY; // 白名单提示文字单独占一行，避免压在上方按钮上
    private GuiButton boxBtn;
    private GuiButton lineBtn;
    private GuiButton hudBtn;
    private GuiButton colorBtn;
    private GuiButton maxTargetsBtn;
    private GuiButton stopDistBtn;
    private GuiButton autoFollowBtn;
    private GuiButton autoJumpBtn;
    private GuiButton freeLookBtn;
    private GuiButton anchorBtn;
    private GuiButton setAnchorBtn;
    private GuiButton saveBtn;
    private GuiButton cancelBtn;

    private static final String[] COLORS = {
            "青色", "红色", "绿色", "黄色", "洋红", "白色"
    };
    private static final int[] COLOR_VALUES = {
            0x00FFFF, 0xFF3333, 0x33FF33, 0xFFFF33, 0xFF33FF, 0xFFFFFF
    };
    private static final double[] STOP_DISTANCES = {
            1.0D, 1.2D, 1.5D, 1.8D, 2.0D, 2.5D, 3.0D, 4.0D
    };

    public GuiConfigScreen(GuiScreen parent) {
        this.parent = parent;
        this.snapshot = new Snapshot();
    }

    @Override
    public void initGui() {
        // 改窗口大小时 GuiScreen 只会重调 initGui，不会自动清空按钮；
        // 不清会让按钮越积越多，配置界面打开越久越卡。
        this.buttonList.clear();
        // 从子界面（生物选择器）返回时会重新 init：恢复正常的关闭行为
        suppressSaveOnClose = false;
        int cx = this.width / 2;
        int y = 40;

        anchorRadiusSlider = new GuiSlider(0, cx - 150, y, 300, 20,
                "锚点半径: ", " 格", 1.0D, 128.0D, Config.trackingRadius, false, true);
        this.buttonList.add(anchorRadiusSlider);
        y += 24;

        categoryBtn = new GuiButton(1, cx - 150, y, 300, 20,
                "怪物类型: " + EntityTracker.categoryName());
        this.buttonList.add(categoryBtn);
        // 说明文字基线需在按钮底边(y+20)之下至少一行字高(~10px)，再留几像素空隙：
        // 按钮底=84，文字基线=98(占89~98)，输入框顶=110，三者互不重叠
        y += 46;

        whitelistLabelY = y - 12;
        whitelistField = new GuiTextField(2, this.fontRenderer, cx - 150, y, 192, 20);
        whitelistField.setMaxStringLength(256);
        whitelistField.setText(Config.customWhitelist);
        pickerBtn = new GuiButton(13, cx + 50, y, 100, 20, "选择生物▸");
        this.buttonList.add(pickerBtn);
        y += 28;

        boxBtn = new GuiButton(3, cx - 150, y, 145, 20,
                "追踪框: " + onOff(Config.renderBox));
        lineBtn = new GuiButton(4, cx + 5, y, 145, 20,
                "连线: " + onOff(Config.renderLine));
        this.buttonList.add(boxBtn);
        this.buttonList.add(lineBtn);
        y += 24;

        hudBtn = new GuiButton(5, cx - 150, y, 145, 20,
                "信息HUD: " + onOff(Config.showHud));
        colorBtn = new GuiButton(6, cx + 5, y, 145, 20,
                "框颜色: " + colorName(Config.boxColor));
        this.buttonList.add(hudBtn);
        this.buttonList.add(colorBtn);
        y += 24;

        maxTargetsBtn = new GuiButton(7, cx - 150, y, 145, 20,
                "最大目标: " + Config.maxTargets);
        stopDistBtn = new GuiButton(10, cx + 5, y, 145, 20,
                "停距: " + Config.followStopDistance + "格");
        this.buttonList.add(maxTargetsBtn);
        this.buttonList.add(stopDistBtn);
        y += 24;

        autoFollowBtn = new GuiButton(11, cx - 150, y, 145, 20,
                "自动跟随: " + onOff(Config.autoFollow));
        autoJumpBtn = new GuiButton(12, cx + 5, y, 145, 20,
                "自动跳跃: " + onOff(Config.autoJump));
        this.buttonList.add(autoFollowBtn);
        this.buttonList.add(autoJumpBtn);
        y += 24;

        freeLookBtn = new GuiButton(14, cx - 150, y, 300, 20,
                "跟随视角: " + freeLookName());
        this.buttonList.add(freeLookBtn);
        y += 24;

        anchorBtn = new GuiButton(15, cx - 150, y, 145, 20,
                "锚点模式: " + onOff(Config.anchorMode));
        setAnchorBtn = new GuiButton(16, cx + 5, y, 145, 20, "以当前位置为锚点");
        this.buttonList.add(anchorBtn);
        this.buttonList.add(setAnchorBtn);
        y += 30;

        saveBtn = new GuiButton(8, cx - 150, y, 145, 20, "保存并关闭");
        cancelBtn = new GuiButton(9, cx + 5, y, 145, 20, "取消");
        this.buttonList.add(saveBtn);
        this.buttonList.add(cancelBtn);
    }

    @Override
    protected void actionPerformed(GuiButton button) {
        switch (button.id) {
            case 1:
                Config.mobCategory = (Config.mobCategory + 1) % 4;
                categoryBtn.displayString = "怪物类型: " + EntityTracker.categoryName();
                break;
            case 3:
                Config.renderBox = !Config.renderBox;
                boxBtn.displayString = "追踪框: " + onOff(Config.renderBox);
                break;
            case 4:
                Config.renderLine = !Config.renderLine;
                lineBtn.displayString = "连线: " + onOff(Config.renderLine);
                break;
            case 5:
                Config.showHud = !Config.showHud;
                hudBtn.displayString = "信息HUD: " + onOff(Config.showHud);
                break;
            case 6:
                Config.boxColor = nextColor(Config.boxColor);
                colorBtn.displayString = "框颜色: " + colorName(Config.boxColor);
                break;
            case 7:
                Config.maxTargets = Config.maxTargets >= 128 ? 8 : Config.maxTargets + 8;
                maxTargetsBtn.displayString = "最大目标: " + Config.maxTargets;
                break;
            case 10:
                Config.followStopDistance = nextStopDistance(Config.followStopDistance);
                stopDistBtn.displayString = "停距: " + Config.followStopDistance + "格";
                break;
            case 11:
                Config.autoFollow = !Config.autoFollow;
                autoFollowBtn.displayString = "自动跟随: " + onOff(Config.autoFollow);
                break;
            case 12:
                Config.autoJump = !Config.autoJump;
                autoJumpBtn.displayString = "自动跳跃: " + onOff(Config.autoJump);
                break;
            case 14:
                Config.followFreeLook = (Config.followFreeLook + 1) % 3;
                freeLookBtn.displayString = "跟随视角: " + freeLookName();
                break;
            case 15:
                Config.anchorMode = !Config.anchorMode;
                if (!Config.anchorMode) {
                    AnchorManager.clearAnchor();
                } else if (this.mc.player != null && !AnchorManager.hasAnchor) {
                    AnchorManager.setAnchor(this.mc.player);
                }
                anchorBtn.displayString = "锚点模式: " + onOff(Config.anchorMode);
                break;
            case 16:
                if (this.mc.player == null) {
                    setAnchorBtn.displayString = "玩家未就绪";
                    break;
                }
                // 先把滑条值同步进来，再以玩家当前位置设锚点；
                // 点这个按钮本身就表示要用锚点模式，顺手打开开关
                applyWidgetValues();
                Config.anchorMode = true;
                anchorBtn.displayString = "锚点模式: 开";
                AnchorManager.setAnchor(this.mc.player);
                setAnchorBtn.displayString = "锚点已设置";
                break;
            case 13:
                // 打开可视化选择器前先把手输内容与滑条值写回，避免返回时被 initGui 冲掉
                applyWidgetValues();
                // 切换界面会触发本界面的 onGuiClosed，这里必须跳过落盘
                suppressSaveOnClose = true;
                this.mc.displayGuiScreen(new GuiMobSelector(this));
                break;
            case 8:
                applyAndClose();
                break;
            case 9:
                cancelAndClose();
                break;
            default:
                break;
        }
    }

    private void applyAndClose() {
        finished = true;
        applyWidgetValues();
        Config.save();
        this.mc.displayGuiScreen(parent);
    }

    /** 取消：把实时生效的配置整体还原成打开界面时的值，不写文件 */
    private void cancelAndClose() {
        finished = true;
        snapshot.restore();
        this.mc.displayGuiScreen(parent);
    }

    /** 把输入框 / 滑条的当前值同步到 Config（此时还没落盘） */
    private void applyWidgetValues() {
        Config.trackingRadius = Math.max(1.0D, Math.round(anchorRadiusSlider.getValue()));
        Config.customWhitelist = whitelistField.getText().trim();
    }

    @Override
    protected void keyTyped(char typedChar, int keyCode) throws IOException {
        whitelistField.textboxKeyTyped(typedChar, keyCode);
        if (keyCode == Keyboard.KEY_RETURN) {
            applyAndClose();
        } else if (keyCode == Keyboard.KEY_ESCAPE) {
            cancelAndClose();
        } else {
            super.keyTyped(typedChar, keyCode);
        }
    }

    @Override
    protected void mouseClicked(int mouseX, int mouseY, int mouseButton) throws IOException {
        whitelistField.mouseClicked(mouseX, mouseY, mouseButton);
        super.mouseClicked(mouseX, mouseY, mouseButton);
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        this.drawDefaultBackground();
        this.drawCenteredString(this.fontRenderer, "怪物追踪 配置", this.width / 2, 16, 0xFFFFFF);
        this.drawCenteredString(this.fontRenderer,
                "按键: G = 开关追踪, O = 配置, H = 设锚点, J = 回锚点（可改键）",
                this.width / 2, 28, 0xAAAAAA);
        this.fontRenderer.drawStringWithShadow(
                "白名单(逗号分隔, 注册名/中文名均可, 不区分大小写):",
                this.width / 2 - 150, whitelistLabelY, 0xAAAAAA);
        whitelistField.drawTextBox();
        super.drawScreen(mouseX, mouseY, partialTicks);
    }

    @Override
    public void onGuiClosed() {
        // 去开子界面时不落盘；其余绕过按钮的关闭路径才把界面上已生效的值写回文件
        if (suppressSaveOnClose || finished) {
            return;
        }
        finished = true;
        applyWidgetValues();
        Config.save();
    }

    private static String onOff(boolean value) {
        return value ? "开" : "关";
    }

    private static String freeLookName() {
        switch (Config.followFreeLook) {
            case 1:
                return "始终自由(不转镜头)";
            case 2:
                return "始终跟随(转镜头)";
            default:
                return "随Baritone设置";
        }
    }

    private static double nextStopDistance(double current) {
        for (int i = 0; i < STOP_DISTANCES.length; i++) {
            if (Double.compare(STOP_DISTANCES[i], current) == 0) {
                return STOP_DISTANCES[(i + 1) % STOP_DISTANCES.length];
            }
        }
        return STOP_DISTANCES[0];
    }

    private static int nextColor(int current) {
        for (int i = 0; i < COLOR_VALUES.length; i++) {
            if (COLOR_VALUES[i] == current) {
                return COLOR_VALUES[(i + 1) % COLOR_VALUES.length];
            }
        }
        return COLOR_VALUES[0];
    }

    private static String colorName(int color) {
        for (int i = 0; i < COLOR_VALUES.length; i++) {
            if (COLOR_VALUES[i] == color) {
                return COLORS[i];
            }
        }
        return "自定义";
    }

    /** 配置快照：GUI 里的改动是实时写回静态字段的，所以取消时必须整体还原 */
    private static final class Snapshot {
        private final double trackingRadius = Config.trackingRadius;
        private final int mobCategory = Config.mobCategory;
        private final String customWhitelist = Config.customWhitelist;
        private final boolean renderBox = Config.renderBox;
        private final boolean renderLine = Config.renderLine;
        private final boolean showHud = Config.showHud;
        private final int boxColor = Config.boxColor;
        private final int maxTargets = Config.maxTargets;
        private final boolean autoFollow = Config.autoFollow;
        private final double followStopDistance = Config.followStopDistance;
        private final boolean autoJump = Config.autoJump;
        private final double followRotationSpeed = Config.followRotationSpeed;
        private final int followFreeLook = Config.followFreeLook;
        private final boolean anchorMode = Config.anchorMode;

        private void restore() {
            Config.trackingRadius = trackingRadius;
            Config.mobCategory = mobCategory;
            Config.customWhitelist = customWhitelist;
            Config.renderBox = renderBox;
            Config.renderLine = renderLine;
            Config.showHud = showHud;
            Config.boxColor = boxColor;
            Config.maxTargets = maxTargets;
            Config.autoFollow = autoFollow;
            Config.followStopDistance = followStopDistance;
            Config.autoJump = autoJump;
            Config.followRotationSpeed = followRotationSpeed;
            Config.followFreeLook = followFreeLook;
            Config.anchorMode = anchorMode;
        }
    }
}
