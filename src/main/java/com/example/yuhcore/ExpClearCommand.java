package com.example.yuhcore;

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
        // 只清统计数值，绝不触碰人物真实经验（命令名容易被 /clear 的肌肉记忆误解）
        XpMeter.reset();
        sender.sendMessage(new TextComponentString(
                "\u00A7a[YuhCore] \u00A7r经验统计已清零（不影响人物真实等级/经验）"));
    }
}
