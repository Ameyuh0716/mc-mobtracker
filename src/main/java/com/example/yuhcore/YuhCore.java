package com.example.yuhcore;

import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.SidedProxy;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import com.example.yuhcore.proxy.CommonProxy;

/**
 * YuhCore 主类：只负责生命周期与配置初始化。
 *
 * 纯客户端模组：事件总线的注册统一放在 proxy.ClientProxy，主类不注册任何监听器，
 * 这样服务端分支（CommonProxy）永远碰不到 client-only 的类。
 */
@Mod(modid = YuhCore.MODID, name = YuhCore.NAME, version = YuhCore.VERSION,
     clientSideOnly = true, acceptedMinecraftVersions = "[1.12.2]")
public class YuhCore {
    public static final String MODID = "yuhcore";
    public static final String NAME = "YuhCore";
    // 必须与 build.gradle 的 version 同步：@Mod(version=...) 决定 FML 模组列表里显示什么，
    // 版本对不上时报 bug 的人说的版本号和 jar 名/ mcmod.info 都不是一个东西，排查会被带偏。
    public static final String VERSION = "2.2.0";

    @Mod.Instance(MODID)
    public static YuhCore instance;

    @SidedProxy(clientSide = "com.example.yuhcore.proxy.ClientProxy",
                serverSide = "com.example.yuhcore.proxy.CommonProxy")
    public static CommonProxy proxy;

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        // 配置路径由 FML 按 modid 给出：config/yuhcore.cfg
        Config.init(event.getSuggestedConfigurationFile());
    }

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        proxy.init();
    }
}
