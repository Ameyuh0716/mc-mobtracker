package com.example.mobtracker;

import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.SidedProxy;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import com.example.mobtracker.proxy.CommonProxy;

@Mod(modid = MobTracker.MODID, name = MobTracker.NAME, version = MobTracker.VERSION,
     acceptedMinecraftVersions = "[1.12.2]")
public class MobTracker {
    public static final String MODID = "mobtracker";
    public static final String NAME = "Mob Tracker";
    public static final String VERSION = "1.0.3";

    @Mod.Instance(MODID)
    public static MobTracker instance;

    @SidedProxy(clientSide = "com.example.mobtracker.proxy.ClientProxy",
                serverSide = "com.example.mobtracker.proxy.CommonProxy")
    public static CommonProxy proxy;

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        Config.init(event.getSuggestedConfigurationFile());
    }

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        proxy.init();
    }
}
