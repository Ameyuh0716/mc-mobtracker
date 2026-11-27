package com.example.mobtracker.proxy;

import com.example.mobtracker.AutoFollow;
import com.example.mobtracker.EntityTracker;
import com.example.mobtracker.KeyBindings;
import com.example.mobtracker.RenderHandler;
import net.minecraftforge.common.MinecraftForge;

public class ClientProxy extends CommonProxy {
    @Override
    public void init() {
        KeyBindings.register();
        MinecraftForge.EVENT_BUS.register(new KeyBindings());
        MinecraftForge.EVENT_BUS.register(new EntityTracker());
        MinecraftForge.EVENT_BUS.register(new AutoFollow());
        MinecraftForge.EVENT_BUS.register(new RenderHandler());
    }
}
