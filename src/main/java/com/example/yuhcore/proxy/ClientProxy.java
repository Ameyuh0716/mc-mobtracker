package com.example.yuhcore.proxy;

import com.example.yuhcore.AutoFollow;
import com.example.yuhcore.Config;
import com.example.yuhcore.DamageMeter;
import com.example.yuhcore.EntityTracker;
import com.example.yuhcore.ExpClearCommand;
import com.example.yuhcore.KeyBindings;
import com.example.yuhcore.RenderHandler;
import com.example.yuhcore.XpMeter;
import com.example.yuhcore.YuhCore;
import com.example.yuhcore.clicker.Clicker;
import net.minecraftforge.client.ClientCommandHandler;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.client.event.ConfigChangedEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

/**
 * 客户端事件注册的唯一入口。
 *
 * 顺序即注册顺序：键位 → 连点器 → 追踪 → 跟随 → HUD → 经验 → 每秒伤害 → 配置热重载。
 * Clicker 自己订阅 ClientTick（与 EntityTracker 的 END 相位不同，且不受「追踪是否开启」影响）。
 * DamageMeter 的采集也在 ClientTick(END)：它必须早于 RenderHandler 读值，注册顺位紧跟 XpMeter。
 */
public class ClientProxy extends CommonProxy {
    @Override
    public void init() {
        KeyBindings.register();
        MinecraftForge.EVENT_BUS.register(new KeyBindings());
        MinecraftForge.EVENT_BUS.register(Clicker.INSTANCE);
        MinecraftForge.EVENT_BUS.register(new EntityTracker());
        MinecraftForge.EVENT_BUS.register(new AutoFollow());
        MinecraftForge.EVENT_BUS.register(new RenderHandler());
        MinecraftForge.EVENT_BUS.register(new XpMeter());
        MinecraftForge.EVENT_BUS.register(new DamageMeter());
        MinecraftForge.EVENT_BUS.register(new ConfigListener());
        ClientCommandHandler.instance.registerCommand(new ExpClearCommand());

        // 配置文件里的连点器设置要推给状态机（Config.init 在 preInit，早于本方法）
        Clicker.INSTANCE.applyConfig(Config.clickIntervalTicks,
                Config.clickIntervalIndex, Config.clickerShowHud);
    }

    /** 配置界面改完落盘后热重载；全模组只保留这一个 ConfigChanged 监听 */
    private static final class ConfigListener {
        @SubscribeEvent
        public void onConfigChanged(ConfigChangedEvent.OnConfigChangedEvent event) {
            if (!YuhCore.MODID.equals(event.getModID())) {
                return;
            }
            Config.load();
            Clicker.INSTANCE.applyConfig(Config.clickIntervalTicks,
                    Config.clickIntervalIndex, Config.clickerShowHud);
        }
    }
}
