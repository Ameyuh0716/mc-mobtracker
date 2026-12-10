package com.example.mobtracker;

import net.minecraft.command.CommandBase;
import net.minecraft.command.CommandException;
import net.minecraft.command.ICommandSender;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.text.TextComponentString;

public class ExpClearCommand extends CommandBase {

    @Override
    public String getName() {
        return "expclear";
    }

    @Override
    public String getUsage(ICommandSender sender) {
        return "/expclear  清零每分钟经验统计";
    }

    @Override
    public int getRequiredPermissionLevel() {
        return 0;
    }

    @Override
    public boolean checkPermission(MinecraftServer server, ICommandSender sender) {
        return true;
    }

    @Override
    public void execute(MinecraftServer server, ICommandSender sender, String[] args) throws CommandException {
        XpMeter.reset();
        sender.sendMessage(new TextComponentString("\u00A7a[MobTracker] \u00A7r经验统计已清零"));
    }
}
