package com.example.yuhcore;

import com.example.yuhcore.clicker.Clicker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.resources.I18n;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.text.TextFormatting;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import org.lwjgl.opengl.GL11;

import java.util.Locale;

/**
 * 渲染层：在世界坐标里画追踪框和连线，在 HUD 上显示目标信息。
 */
public class RenderHandler {

    private static final java.text.DecimalFormat XP_FMT = new java.text.DecimalFormat("#,##0.##");

    /**
     * DPS 用两位小数、必须补尾零（"0.00"），与经验行的 "#,##0.##" 不同。
     * DecimalFormatSymbols 必须 pin Locale.ROOT：否则德语区会输出 "1.200,50"。
     * 非线程安全，但只在渲染线程用（ClientTick 侧不做格式化）。
     */
    private static final java.text.DecimalFormat DPS_FMT =
            new java.text.DecimalFormat("0.00", new java.text.DecimalFormatSymbols(Locale.ROOT));

    /** 连点器状态行的颜色：沿用旧连点器的红，便于一眼区分「连点器激活」与「追踪信息」 */
    private static final int CLICKER_COLOR = 0xFF5555;

    @SubscribeEvent
    public void onRenderWorldLast(RenderWorldLastEvent event) {
        if (!EntityTracker.enabled || EntityTracker.tracked.isEmpty()) {
            return;
        }
        if (!Config.renderBox && !Config.renderLine) {
            return;
        }

        EntityPlayer player = Minecraft.getMinecraft().player;
        if (player == null) {
            return;
        }

        float partialTicks = event.getPartialTicks();
        double px = player.lastTickPosX + (player.posX - player.lastTickPosX) * partialTicks;
        double py = player.lastTickPosY + (player.posY - player.lastTickPosY) * partialTicks;
        double pz = player.lastTickPosZ + (player.posZ - player.lastTickPosZ) * partialTicks;

        float r = ((Config.boxColor >> 16) & 0xFF) / 255.0F;
        float g = ((Config.boxColor >> 8) & 0xFF) / 255.0F;
        float b = (Config.boxColor & 0xFF) / 255.0F;

        GlStateManager.pushMatrix();
        GlStateManager.disableTexture2D();
        GlStateManager.enableBlend();
        GlStateManager.disableDepth();
        GlStateManager.tryBlendFuncSeparate(
                GlStateManager.SourceFactor.SRC_ALPHA,
                GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                GlStateManager.SourceFactor.ONE,
                GlStateManager.DestFactor.ZERO);
        GlStateManager.glLineWidth(2.0F);

        Tessellator tessellator = Tessellator.getInstance();
        BufferBuilder buffer = tessellator.getBuffer();

        // 连线
        if (Config.renderLine) {
            buffer.begin(GL11.GL_LINES, DefaultVertexFormats.POSITION_COLOR);
            for (EntityLivingBase target : EntityTracker.tracked) {
                if (target.isDead) {
                    continue;
                }
                double tx = target.lastTickPosX + (target.posX - target.lastTickPosX) * partialTicks;
                double ty = target.lastTickPosY + (target.posY - target.lastTickPosY) * partialTicks + target.height * 0.5D;
                double tz = target.lastTickPosZ + (target.posZ - target.lastTickPosZ) * partialTicks;
                addVertex(buffer, 0.0D, player.eyeHeight, 0.0D, 0.25F, 0.85F, 0.85F, 0.35F);
                addVertex(buffer, tx - px, ty - py, tz - pz, r, g, b, 0.75F);
            }
            tessellator.draw();
        }

        // 追踪框（用插值后的实体包围盒）
        if (Config.renderBox) {
            buffer.begin(GL11.GL_LINES, DefaultVertexFormats.POSITION_COLOR);
            for (EntityLivingBase target : EntityTracker.tracked) {
                if (target.isDead) {
                    continue;
                }
                double tx = target.lastTickPosX + (target.posX - target.lastTickPosX) * partialTicks;
                double ty = target.lastTickPosY + (target.posY - target.lastTickPosY) * partialTicks;
                double tz = target.lastTickPosZ + (target.posZ - target.lastTickPosZ) * partialTicks;
                // 直接把插值偏移传进去，避免每个目标每帧创建两个 AxisAlignedBB
                drawBox(buffer, target.getEntityBoundingBox(),
                        tx - target.posX - px, ty - target.posY - py, tz - target.posZ - pz,
                        r, g, b, 0.9F);
            }
            tessellator.draw();
        }

        GlStateManager.enableDepth();
        GlStateManager.disableBlend();
        GlStateManager.enableTexture2D();
        GlStateManager.popMatrix();
    }

    /** 在 HUD 左上角列出当前目标 */
    @SubscribeEvent
    public void onRenderOverlay(RenderGameOverlayEvent.Text event) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.player == null || mc.fontRenderer == null) {
            return;
        }
        if (mc.gameSettings.hideGUI) {
            return;
        }

        int y = 8;
        // 高度钳制：HUD 最坏情况 8+11+11+11+44+11+88(+64 诊断) ≈ 248px，
        // 而 GUI Scale 4 在 720p 下 ScaledHeight 只有 180 —— 不钳制就会画到屏幕外。
        int maxY = event.getResolution().getScaledHeight() - 12;
        boolean tracking = EntityTracker.enabled;
        y = drawStatusLine(mc, y, tracking);

        if (Config.xpHud) {
            y = drawXpLine(mc, y);
        }

        // 每秒伤害行紧跟在经验行之后、连点器块之前，共用同一个 y 游标
        if (Config.dmgHud) {
            y = drawDamageLine(mc, y);
        }

        // 连点器状态块必须画在「追踪是否开启」的早退之前：
        // 用户很可能只开连点、不开追踪，关掉追踪时这几行仍然要可见。
        y = drawClickerBlock(mc, y);

        if (!tracking) {
            return;
        }

        if (Config.showHud) {
            String header = TextFormatting.GRAY
                    + String.valueOf(EntityTracker.tracked.size()) + " 个目标 · "
                    + (Config.anchorMode && AnchorManager.hasAnchor ? "锚点半径 " : "半径 ")
                    + (int) Config.trackingRadius + " 格"
                    + (AutoFollow.following
                    ? TextFormatting.GREEN + " · "
                        + (AutoFollow.swimming ? "水下游泳跟随"
                            : (AutoFollow.usingBaritone
                                ? (AnchorManager.isReturning() ? "Baritone回锚中" : "Baritone寻路中")
                                : (AnchorManager.isReturning() ? "直线回锚中" : "简易跟随中")))
                        + (AutoFollow.freeLookActive && !AutoFollow.usingBaritone
                            ? TextFormatting.AQUA + " [自由视角]" : "")
                    : TextFormatting.RED + " · 仅显示");
            if (Config.anchorMode && AnchorManager.hasAnchor
                    && AnchorManager.anchorDimension == mc.player.dimension) {
                header += TextFormatting.GOLD + " · 锚点 "
                        + fmt1(AnchorManager.distanceToAnchor(mc.player)) + "格";
                if (AnchorManager.isReturning()) {
                    header += TextFormatting.YELLOW + " [回锚点中: "
                            + AnchorManager.returnReason + "]";
                }
            }
            mc.fontRenderer.drawStringWithShadow(header, 8, y, 0xFFFFFF);
            y += 12;

            int shown = 0;
            for (EntityLivingBase target : EntityTracker.tracked) {
                if (target.isDead || shown >= 8) {
                    continue;
                }
                if (y > maxY) {
                    break;
                }
                double dist = mc.player.getDistance(target);
                String hp = Math.round(target.getHealth()) + "/" + Math.round(target.getMaxHealth());
                String mark = (Config.anchorMode && AnchorManager.lockedTarget == target)
                        ? TextFormatting.GREEN + "[锁] " : "";
                String line = mark + TextFormatting.WHITE + EntityTracker.displayName(target)
                        + TextFormatting.GRAY + "  " + fmt1(dist) + "m  HP " + hp;
                mc.fontRenderer.drawStringWithShadow(line, 8, y, 0xFFFFFF);
                y += 11;
                shown++;
            }

            // 诊断：白名单模式下没匹配到任何目标时，列出附近扫到的生物，方便排查名字问题
            if (Config.mobCategory == 3 && EntityTracker.tracked.isEmpty()
                    && !EntityTracker.nearbyNames.isEmpty()) {
                y += 4;
                if (y > maxY) {
                    // 标题行本身也要钳制：它先画后 y += 11，不判就会画到屏幕外
                    return;
                }
                mc.fontRenderer.drawStringWithShadow(
                        TextFormatting.YELLOW + "[诊断] 附近有 " + EntityTracker.nearbyNames.size()
                                + " 种生物，但白名单没匹配上：",
                        8, y, 0xFFFFFF);
                y += 11;
                int diag = 0;
                for (java.util.Map.Entry<String, String> e : EntityTracker.nearbyNames.entrySet()) {
                    if (diag >= 6 || y > maxY) {
                        break;
                    }
                    mc.fontRenderer.drawStringWithShadow(
                            TextFormatting.GRAY + "  " + e.getValue() + " (" + e.getKey() + ")",
                            8, y, 0xFFFFFF);
                    y += 10;
                    diag++;
                }
            }
        } else {
            mc.fontRenderer.drawStringWithShadow(TextFormatting.GRAY
                    + (AutoFollow.following
                        ? TextFormatting.GREEN + (AutoFollow.swimming ? "[水下游泳跟随]"
                            : (AutoFollow.usingBaritone
                                ? (AnchorManager.isReturning() ? "[Baritone回锚]" : "[Baritone寻路]")
                                : (AnchorManager.isReturning() ? "[直线回锚]" : "[简易跟随]")))
                            + (AutoFollow.freeLookActive && !AutoFollow.usingBaritone
                                ? TextFormatting.AQUA + " [自由视角]" : "")
                        : TextFormatting.RED + "[仅显示]"),
                    8, y, 0xFFFFFF);
        }
    }

    /** 状态行：始终绘制，未启用时明确提示 */
    private int drawStatusLine(Minecraft mc, int y, boolean tracking) {
        String line;
        if (tracking) {
            line = TextFormatting.AQUA + "[追踪中]" + TextFormatting.GRAY + " · "
                    + (int) Config.trackingRadius + " 格";
        } else {
            line = TextFormatting.DARK_GRAY + "[未启用追踪]" + TextFormatting.DARK_GRAY
                    + " 按 " + keyHint() + " 开启";
        }
        mc.fontRenderer.drawStringWithShadow(line, 8, y, 0xFFFFFF);
        return y + 11;
    }

    /** 经验行：每分钟经验，累计值持续保留，只有 /expclear 与每服务器首次进服才清零 */
    private int drawXpLine(Minecraft mc, int y) {
        if (!XpMeter.isFresh()) {
            // 空数据用 0xAAAAAA：0x555555 在洞穴/夜晚几乎看不见，首次进服会像「mod 坏了」
            mc.fontRenderer.drawStringWithShadow("每分钟经验: 无数据", 8, y, 0xAAAAAA);
            return y + 11;
        }
        String line = TextFormatting.GRAY + "每分钟经验: "
                + TextFormatting.GREEN + XP_FMT.format(XpMeter.getRatePerMinute());
        // 括号按符号渲染：掉级时分子归零，还挂着 (+7) 会自相矛盾；负数显示成 (-30) 才是诚实的
        long gain = XpMeter.getLastGain();
        if (gain != 0L) {
            line += (gain > 0L ? TextFormatting.GREEN : TextFormatting.RED)
                    + "  (" + (gain > 0L ? "+" : "") + gain + ")";
        }
        mc.fontRenderer.drawStringWithShadow(line, 8, y, 0xFFFFFF);
        return y + 11;
    }

    /**
     * 每秒伤害行：格式严格照甲方原话「每秒钟伤害: 12.34（+8）」——
     * 标签用半角冒号，括号用全角（）（与经验行的半角不要互相改），数值两位小数，
     * 括号里是最近一次命中伤害（四舍五入取整）。
     *
     * 整行颜色走 drawStringWithShadow 的颜色参数，不往字符串里塞 § 前缀：
     * 两者同时存在时 § 码会盖掉颜色参数，反而使 Config.dmgHudColor 失效。
     */
    private int drawDamageLine(Minecraft mc, int y) {
        if (!DamageMeter.isFresh()) {
            // 同经验行：空数据用 0xAAAAAA
            mc.fontRenderer.drawStringWithShadow("每秒钟伤害: 无数据", 8, y, 0xAAAAAA);
            return y + 11;
        }
        String line = "每秒钟伤害: " + DPS_FMT.format(DamageMeter.getDamagePerSecond())
                + "（+" + DamageMeter.getLastHitDamage() + "）";
        mc.fontRenderer.drawStringWithShadow(line, 8, y, Config.dmgHudColor);
        return y + 11;
    }

    /**
     * 连点器状态块：最多 4 行，只在开启时占行。
     * 全部走同一个 y 游标、同一 x=8，绝不另起坐标，否则一定会和状态行/经验行/目标列表叠字。
     */
    private int drawClickerBlock(Minecraft mc, int y) {
        Clicker clicker = Clicker.INSTANCE;
        if (!clicker.isHudEnabled() || !clicker.isAnyActive()) {
            return y;
        }
        String label = clicker.currentLabel();
        if (clicker.isAutoLeft()) {
            mc.fontRenderer.drawStringWithShadow(
                    tr("yuhcore.click.hud.left", "自动左键"), 8, y, CLICKER_COLOR);
            y += 11;
        }
        if (clicker.isAutoRight()) {
            mc.fontRenderer.drawStringWithShadow(
                    tr("yuhcore.click.hud.right", "自动右键"), 8, y, CLICKER_COLOR);
            y += 11;
        }
        if (clicker.isHoldRight()) {
            mc.fontRenderer.drawStringWithShadow(
                    tr("yuhcore.click.hud.hold", "长按右键"), 8, y, CLICKER_COLOR);
            y += 11;
        }
        if (clicker.isAutoLeft() || clicker.isAutoRight()) {
            mc.fontRenderer.drawStringWithShadow(
                    tr("yuhcore.click.hud.interval", "间隔 %s", label), 8, y, CLICKER_COLOR);
            y += 11;
        }
        return y;
    }

    /**
     * 查得到翻译就用翻译，查不到就用内置中文。
     * 1.12.2 里 mod 的语言文件靠 mod 自身资源包加载，一旦 pack.mcmeta 缺失或被判无效包，
     * I18n 会原样返回键名——那会把裸键直接画到屏幕上，所以这里必须兜底。
     */
    private static String tr(String key, String fallback, Object... args) {
        String s = I18n.format(key, args);
        if (s == null || s.isEmpty() || s.equals(key)) {
            s = fallback;
        }
        return args.length > 0 ? String.format(s, args) : s;
    }

    private static String keyHint() {
        try {
            if (KeyBindings.toggleKey != null
                    && KeyBindings.toggleKey.getKeyCode() != org.lwjgl.input.Keyboard.KEY_NONE) {
                String name = KeyBindings.toggleKey.getDisplayName();
                // 语言文件生效后 getDisplayName() 会返回「开关怪物追踪」这种整句，
                // 塞进「按 X 开启」里太长；超过 6 个字符就退回物理键名（Insert 等）。
                if (name != null && name.length() <= 6) {
                    return name;
                }
                return org.lwjgl.input.Keyboard.getKeyName(KeyBindings.toggleKey.getKeyCode());
            }
        } catch (Throwable ignored) {
        }
        return "Insert";
    }

    /**
     * 1 位小数格式化。HUD 每帧要格式化多次，String.format 每次都要解析格式串，
     * 在高帧率下是稳定的分配来源；这里直接算。
     */
    private static String fmt1(double v) {
        return String.valueOf(Math.round(v * 10.0D) / 10.0D);
    }

    private static void addVertex(BufferBuilder buffer, double x, double y, double z,
                                  float r, float g, float b, float a) {
        buffer.pos(x, y, z).color(r, g, b, a).endVertex();
    }

    /** 画一个长方体线框（12 条边）；ox/oy/oz 为相机空间平移量，不新建包围盒 */
    private static void drawBox(BufferBuilder buffer, AxisAlignedBB bb,
                                double ox, double oy, double oz,
                                float r, float g, float b, float a) {
        double x1 = bb.minX + ox, y1 = bb.minY + oy, z1 = bb.minZ + oz;
        double x2 = bb.maxX + ox, y2 = bb.maxY + oy, z2 = bb.maxZ + oz;

        // 底面 4 条
        line(buffer, x1, y1, z1, x2, y1, z1, r, g, b, a);
        line(buffer, x2, y1, z1, x2, y1, z2, r, g, b, a);
        line(buffer, x2, y1, z2, x1, y1, z2, r, g, b, a);
        line(buffer, x1, y1, z2, x1, y1, z1, r, g, b, a);
        // 顶面 4 条
        line(buffer, x1, y2, z1, x2, y2, z1, r, g, b, a);
        line(buffer, x2, y2, z1, x2, y2, z2, r, g, b, a);
        line(buffer, x2, y2, z2, x1, y2, z2, r, g, b, a);
        line(buffer, x1, y2, z2, x1, y2, z1, r, g, b, a);
        // 竖直 4 条
        line(buffer, x1, y1, z1, x1, y2, z1, r, g, b, a);
        line(buffer, x2, y1, z1, x2, y2, z1, r, g, b, a);
        line(buffer, x2, y1, z2, x2, y2, z2, r, g, b, a);
        line(buffer, x1, y1, z2, x1, y2, z2, r, g, b, a);
    }

    private static void line(BufferBuilder buffer,
                             double x1, double y1, double z1,
                             double x2, double y2, double z2,
                             float r, float g, float b, float a) {
        addVertex(buffer, x1, y1, z1, r, g, b, a);
        addVertex(buffer, x2, y2, z2, r, g, b, a);
    }
}
