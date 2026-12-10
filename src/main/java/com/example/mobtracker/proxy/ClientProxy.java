package com.example.mobtracker.proxy;

import com.example.mobtracker.AutoFollow;
import com.example.mobtracker.EntityTracker;
import com.example.mobtracker.ExpClearCommand;
import com.example.mobtracker.KeyBindings;
import com.example.mobtracker.RenderHandler;
import com.example.mobtracker.XpMeter;
import net.minecraftforge.client.ClientCommandHandler;
import net.minecraftforge.common.MinecraftForge;

public class ClientProxy extends CommonProxy {
    @Override
    public void init() {
        KeyBindings.register();
        MinecraftForge.EVENT_BUS.register(new KeyBindings());
        MinecraftForge.EVENT_BUS.register(new EntityTracker());
        MinecraftForge.EVENT_BUS.register(new AutoFollow());
        MinecraftForge.EVENT_BUS.register(new RenderHandler());
        MinecraftForge.EVENT_BUS.register(new XpMeter());
        ClientCommandHandler.instance.registerCommand(new ExpClearCommand());
    }
}
