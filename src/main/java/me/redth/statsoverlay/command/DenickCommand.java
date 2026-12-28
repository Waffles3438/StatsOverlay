package me.redth.statsoverlay.command;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import me.redth.statsoverlay.denick.AuroraAPI.Counter;
import me.redth.statsoverlay.denick.Denicker;
import me.redth.statsoverlay.denick.SkinDenick;
import me.redth.statsoverlay.util.ClientTasks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.network.PlayerInfo;
import net.minecraft.text.Formatting;
import org.polyfrost.oneconfig.api.commands.v1.CommandManager;

import java.util.concurrent.CompletableFuture;

/** /dn &lt;username&gt; skin-denicks a tab-list player; /dn fk|bb &lt;n&gt; looks up one counter on Aurora. */
public final class DenickCommand {
    private DenickCommand() {
    }

    public static void register() {
        CommandManager.INSTANCE.register(CommandManager.literal("dn")
                .executes(context -> {
                    ClientTasks.chat("§fUsage: /dn <username>, /dn fk <final kills>, /dn bb <beds broken>");
                    return 1;
                })
                // Brigadier prefers a matching literal, so "/dn fk 120" never reaches the username branch.
                .then(CommandManager.literal("fk")
                        .then(CommandManager.INSTANCE.argument("number", IntegerArgumentType.integer(0))
                                .executes(context -> lookup(Counter.FINALS, IntegerArgumentType.getInteger(context, "number")))))
                .then(CommandManager.literal("bb")
                        .then(CommandManager.INSTANCE.argument("number", IntegerArgumentType.integer(0))
                                .executes(context -> lookup(Counter.BEDS, IntegerArgumentType.getInteger(context, "number")))))
                .then(CommandManager.INSTANCE.argument("username", StringArgumentType.word())
                        .suggests((context, builder) -> suggestNicks(builder))
                        .executes(context -> {
                            Denicker.INSTANCE.denickNow(StringArgumentType.getString(context, "username"));
                            return 1;
                        })));
    }

    private static int lookup(Counter counter, int number) {
        Denicker.INSTANCE.lookupNumber(counter, number);
        return 1;
    }

    private static CompletableFuture<Suggestions> suggestNicks(SuggestionsBuilder builder) {
        Minecraft client = Minecraft.getInstance();
        var network = client.getNetworkHandler();
        if (client.world != null && network != null) {
            String prefix = builder.getRemaining();
            for (PlayerInfo info : network.getOnlinePlayers()) {
                // Replay tab lists name players like "U5DT§r"; the chat box would keep the "r".
                String name = Formatting.strip(info.getProfile().getName());
                if (name != null && SkinDenick.isNicked(info.getProfile())
                        && name.regionMatches(true, 0, prefix, 0, prefix.length())) {
                    builder.suggest(name);
                }
            }
        }
        return builder.buildFuture();
    }
}
