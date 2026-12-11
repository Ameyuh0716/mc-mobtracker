package com.example.yuhcore;

import com.example.yuhcore.clicker.Clicker;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraftforge.fml.client.config.GuiSlider;
import org.lwjgl.input.Keyboard;

import java.io.IOException;
import java.util.Locale;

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
    /** 连点频率（秒，一位小数）的输入框 */
    private GuiTextField freqField;
    private int freqFieldY;
    private GuiButton pickerBtn; // 打开可视化生物选择器
    private GuiButton presetBtn; // 打开方案界面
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

    /** 上一次见到的方案列表版本，用来发现「别的客户端改了方案」并刷新按钮文案 */
    private int presetShownVersion = -1;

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
        // 子界面可能改过白名单/类型（比如刚应用了某个方案），重新对齐「当前方案」显示
        MobPresets.syncCurrent();
        int cx = this.width / 2;
        // 2.2.0 多了一行「连点频率」，而界面本来就没做滚动（720p + GUI Scale 2 只有 360 高），
        // 所以这里把起始位置从 40 收到 38、把方案行与锚点行的间隔收小，总高控制在 342 以内。
        int y = 38;

        anchorRadiusSlider = new GuiSlider(0, cx - 150, y, 300, 20,
                "锚点半径: ", " 格", 1.0D, 128.0D, Config.trackingRadius, false, true);
        this.buttonList.add(anchorRadiusSlider);
        y += 24;

        categoryBtn = new GuiButton(1, cx - 150, y, 300, 20,
                "怪物类型: " + EntityTracker.categoryName());
        this.buttonList.add(categoryBtn);
        // 说明文字基线需在按钮底边(y+20)之下至少一行字高(~10px)，再留几像素空隙：
        // 按钮底=y+20，文字基线=y+32(占 y+23~y+32)，输入框顶=y+44，三者互不重叠
        y += 44;

        whitelistLabelY = y - 12;
        whitelistField = new GuiTextField(2, this.fontRenderer, cx - 150, y, 192, 20);
        whitelistField.setMaxStringLength(256);
        whitelistField.setText(Config.customWhitelist);
        // 默认把焦点给白名单框：改之前 keyTyped 是无条件喂给它的（不看焦点），
        // 现在按焦点分发，不设默认焦点就会出现「打开界面直接打字什么都没发生」的回归。
        whitelistField.setFocused(true);
        pickerBtn = new GuiButton(13, cx + 50, y, 100, 20, "选择生物▸");
        this.buttonList.add(pickerBtn);
        y += 24;

        // 连点频率：甲方明确要「手动输入框」而不是滑块，所以这里用 GuiTextField。
        // 1.12.2 的 GuiTextField 没有 setValidator（那是 1.13+ 的 TextFieldWidget），
        // 过滤全部放在 keyTyped 里做（见 isFreqChar / enforceFreqFormat）。
        freqFieldY = y;
        freqField = new GuiTextField(18, this.fontRenderer, cx + 20, y, 70, 20);
        freqField.setMaxStringLength(5);
        freqField.setText(formatSeconds(Config.clickIntervalSeconds));
        y += 24;

        // 方案行：一行显示当前方案 + 入口。切换方案后白名单字段和类型按钮都会被改，
        // 所以进方案界面前要先保存草稿（见下面 case 17），否则返回时会被 initGui 冲掉。
        presetBtn = new GuiButton(17, cx - 150, y, 300, 20, presetLabel());
        this.buttonList.add(presetBtn);
        presetShownVersion = MobPresets.version();
        y += 24;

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
        y += 24;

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
                // 改了类型就不再属于原方案，方案行显示「未命名改动」
                MobPresets.noteCategoryChanged();
                presetBtn.displayString = presetLabel();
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
            case 17:
                // 方案界面是独立入口，可能整体替换白名单/类型。这里先把当前编辑内容当草稿
                // 写进 Config 并落盘，用户在方案界面里「保存为方案」才不会存到旧值；
                // 代价是点「取消」不再能回滚到打开配置界面之前的状态（同一个按钮上已提示）。
                applyWidgetValues();
                Config.save();
                pushClickerConfig();
                suppressSaveOnClose = true;
                this.mc.displayGuiScreen(new GuiPresetScreen(this));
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
        pushClickerConfig();
        this.mc.displayGuiScreen(parent);
    }

    /**
     * 本界面直接改 Config 静态字段并自己调 Config.save()，不会触发 Forge 的 ConfigChangedEvent，
     * 所以连点器必须在这里手动推一次，否则改完频率要重启游戏才生效。
     */
    private static void pushClickerConfig() {
        Clicker.INSTANCE.applyConfig(Config.clickIntervalSeconds,
                Config.clickMode, Config.clickerShowHud);
    }

    /** 方案按钮上的一行摘要：当前方案名 + 白名单概况 */
    private String presetLabel() {
        String name = MobPresets.current();
        String head = name.isEmpty() ? "未命名改动" : name;
        return "方案: " + head + "（" + MobPresets.size() + " 个）▸ 切换/保存";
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

        // 连点频率：只在提交时解析，边打字边写 Config 会把 "0" 这种中间态钳成 0.1s 立刻推下去。
        // 空串 / "." / "0." 一律视为「没填完」→ 保留当前值，并把框内文本重写回当前值。
        double parsed = parseFreqSeconds(freqField.getText());
        if (!Double.isNaN(parsed)) {
            Config.clickIntervalSeconds = Config.clampSeconds(parsed);
        }
        freqField.setText(formatSeconds(Config.clickIntervalSeconds));
    }

    /**
     * 解析输入框里的秒数。返回 NaN 表示「没填完/不合法」——
     * 调用方必须把它当成「不改动」，绝不能 fallback 到下限 0.1s（那等于把用户直接切成 10 CPS）。
     */
    private static double parseFreqSeconds(String text) {
        if (text == null) {
            return Double.NaN;
        }
        String trimmed = text.trim();
        if (trimmed.isEmpty() || ".".equals(trimmed) || trimmed.endsWith(".")) {
            return Double.NaN;
        }
        try {
            return Double.parseDouble(trimmed);
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    /** 一位小数；固定 Locale.ROOT，避免德语区把 1.0 写成 1,0 之后 parseDouble 又解析不回去 */
    private static String formatSeconds(double seconds) {
        return String.format(Locale.ROOT, "%.1f", seconds);
    }

    /** 方案界面改过白名单后回到本界面：用 Config 里的值覆盖输入框，否则会被旧文本冲掉 */
    public void pullFromConfig() {
        MobPresets.syncCurrent();
        if (whitelistField != null) {
            whitelistField.setText(Config.customWhitelist);
        }
        if (categoryBtn != null) {
            categoryBtn.displayString = "怪物类型: " + EntityTracker.categoryName();
        }
        if (maxTargetsBtn != null) {
            maxTargetsBtn.displayString = "最大目标: " + Config.maxTargets;
        }
        if (presetBtn != null) {
            presetBtn.displayString = presetLabel();
        }
    }

    /**
     * 两个输入框必须按焦点分发。
     *
     * 旧实现是无条件把输入喂给 whitelistField：多出频率框之后如果不改，会出现
     * 「两个框同时吃键、文字同时变化」，还会顺带触发 MobPresets.noteWhitelistChanged，
     * 把当前方案冲成「未命名改动」。
     */
    @Override
    protected void keyTyped(char typedChar, int keyCode) throws IOException {
        if (keyCode == Keyboard.KEY_RETURN) {
            applyAndClose();
            return;
        }
        if (keyCode == Keyboard.KEY_ESCAPE) {
            cancelAndClose();
            return;
        }

        if (whitelistField.isFocused()) {
            String before = whitelistField.getText();
            whitelistField.textboxKeyTyped(typedChar, keyCode);
            if (!before.equals(whitelistField.getText())) {
                // 手改白名单后同步「当前方案」显示（可能与某个方案完全一致，也可能变成未命名改动）
                Config.customWhitelist = whitelistField.getText().trim();
                MobPresets.noteWhitelistChanged();
                presetBtn.displayString = presetLabel();
            }
        } else if (freqField != null && freqField.isFocused()) {
            // 只放行 ASCII 数字与小数点：Character.isDigit('０') 返回 true，
            // 但 Double.parseDouble 只认 ASCII，放进去就是一个永远解析失败的坑。
            if (!isFreqControlKey(keyCode) && !isFreqChar(typedChar)) {
                return;
            }
            freqField.textboxKeyTyped(typedChar, keyCode);
            enforceFreqFormat();
            return;
        }
        super.keyTyped(typedChar, keyCode);
    }

    /** 编辑键必须放行，否则退格/删除会被当成非法字符吞掉 */
    private static boolean isFreqControlKey(int keyCode) {
        return keyCode == Keyboard.KEY_BACK || keyCode == Keyboard.KEY_DELETE
                || keyCode == Keyboard.KEY_LEFT || keyCode == Keyboard.KEY_RIGHT
                || keyCode == Keyboard.KEY_HOME || keyCode == Keyboard.KEY_END;
    }

    private static boolean isFreqChar(char c) {
        return (c >= '0' && c <= '9') || c == '.';
    }

    /**
     * 输入时就地整形：只允许一个小数点、小数最多 1 位、整数最多 3 位（对应 300 上限）。
     * 只约束形状、不做数值夹取 —— "0." / "0.5" 的中间态必须原样留着，否则用户永远打不出 0.5。
     */
    private void enforceFreqFormat() {
        String raw = freqField.getText();
        StringBuilder sb = new StringBuilder();
        boolean afterDot = false;
        int intDigits = 0;
        int decDigits = 0;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c >= '0' && c <= '9') {
                if (afterDot) {
                    if (decDigits >= 1) {
                        continue;
                    }
                    decDigits++;
                } else {
                    if (intDigits >= 3) {
                        continue;
                    }
                    intDigits++;
                }
                sb.append(c);
            } else if (c == '.' && !afterDot) {
                afterDot = true;
                sb.append(c);
            }
        }
        String fixed = sb.toString();
        if (!fixed.equals(raw)) {
            freqField.setText(fixed);
        }
    }

    @Override
    protected void mouseClicked(int mouseX, int mouseY, int mouseButton) throws IOException {
        // GuiTextField.mouseClicked 自己在框外会把 focused 置 false（canLoseFocus 默认 true），
        // 两个框都收到点击，焦点才能正确互斥。
        whitelistField.mouseClicked(mouseX, mouseY, mouseButton);
        if (freqField != null) {
            freqField.mouseClicked(mouseX, mouseY, mouseButton);
        }
        super.mouseClicked(mouseX, mouseY, mouseButton);
    }

    /** 从子界面（选择器 / 方案界面）返回时刷新控件，让新白名单立刻显示出来 */
    public void onReturnFromChild() {
        pullFromConfig();
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        // 多开同步：另一个客户端存/改名/删除方案后，这一行摘要要跟着变
        if (presetShownVersion != MobPresets.version()) {
            presetShownVersion = MobPresets.version();
            MobPresets.syncCurrent();
            if (presetBtn != null) {
                presetBtn.displayString = presetLabel();
            }
        }
        this.drawDefaultBackground();
        this.drawCenteredString(this.fontRenderer, "YuhCore 配置", this.width / 2, 16, 0xFFFFFF);
        this.drawCenteredString(this.fontRenderer,
                "按键: Insert = 开关追踪, Home = 设置, End = 设锚点, [ = 循环切换点击模式（可改键；连点频率在本界面输入）",
                this.width / 2, 28, 0xAAAAAA);
        this.fontRenderer.drawStringWithShadow(
                "白名单(逗号分隔, 注册名/中文名均可, 不区分大小写):",
                this.width / 2 - 150, whitelistLabelY, 0xAAAAAA);
        whitelistField.drawTextBox();
        if (freqField != null) {
            this.fontRenderer.drawStringWithShadow("连点频率(0.1-300.0 秒):",
                    this.width / 2 - 150, freqFieldY + 6, 0xAAAAAA);
            freqField.drawTextBox();
        }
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
        pushClickerConfig();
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
        // 连点器两项：本界面能改频率与模式，不拍进快照的话「取消」之后频率已经变了
        private final double clickIntervalSeconds = Config.clickIntervalSeconds;
        private final int clickMode = Config.clickMode;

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
            Config.clickIntervalSeconds = clickIntervalSeconds;
            Config.clickMode = clickMode;
            // 回滚后要把正在跑的状态机也拉回来，否则界面显示的是旧值、实际仍在用新节奏
            Clicker.INSTANCE.applyConfig(Config.clickIntervalSeconds,
                    Config.clickMode, Config.clickerShowHud);
        }
    }
}
