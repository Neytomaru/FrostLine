package dev.fabricextension.frostline.core;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.BanList;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ModerationCommand implements CommandExecutor, TabCompleter {
    private static final Pattern DURATION = Pattern.compile("(?i)^(\\d+)(s|m|h|d|w)$");
    private final FrostlineCorePlugin plugin;
    private final WarningStore warnings;

    ModerationCommand(FrostlineCorePlugin plugin, WarningStore warnings) {
        this.plugin = plugin;
        this.warnings = warnings;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        return switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "frules" -> showRules(sender, args);
            case "fwarn" -> warn(sender, args);
            case "fwarnings" -> listWarnings(sender, args);
            case "fban" -> ban(sender, args);
            case "funban" -> unban(sender, args);
            default -> false;
        };
    }

    private boolean showRules(CommandSender sender, String[] args) {
        String key = args.length > 0 && args[0].equalsIgnoreCase("chat") ? "chat-rules" : "rules";
        sender.sendMessage(Component.text("Server " + (key.equals("rules") ? "rules" : "chat rules") + ":", NamedTextColor.GOLD));
        List<String> rules = plugin.getConfig().getStringList(key);
        for (int index = 0; index < rules.size(); index++) {
            sender.sendMessage(Component.text((index + 1) + ". " + rules.get(index), NamedTextColor.YELLOW));
        }
        return true;
    }

    private boolean warn(CommandSender sender, String[] args) {
        if (args.length < 2) {
            return false;
        }
        OfflinePlayer target = resolve(args[0]);
        if (target == null) {
            reply(sender, "Player not found. They must have joined this server before.", NamedTextColor.RED);
            return true;
        }
        String reason = join(args, 1);
        String name = safeName(target, args[0]);
        warnings.add(target.getUniqueId(), name, reason, sender.getName());
        reply(sender, "Warning recorded for " + name + ": " + reason, NamedTextColor.GREEN);
        if (target.isOnline()) {
            target.getPlayer().sendMessage(Component.text("You received a warning: " + reason, NamedTextColor.RED));
        }
        return true;
    }

    private boolean listWarnings(CommandSender sender, String[] args) {
        if (args.length != 1) {
            return false;
        }
        OfflinePlayer target = resolve(args[0]);
        if (target == null) {
            reply(sender, "Player not found. They must have joined this server before.", NamedTextColor.RED);
            return true;
        }
        List<String> entries = warnings.get(target.getUniqueId());
        reply(sender, safeName(target, args[0]) + " has " + entries.size() + " warning(s).", NamedTextColor.GOLD);
        for (String entry : entries) {
            sender.sendMessage(Component.text("- " + entry, NamedTextColor.YELLOW));
        }
        return true;
    }

    private boolean ban(CommandSender sender, String[] args) {
        if (args.length < 2) {
            return false;
        }
        OfflinePlayer target = resolve(args[0]);
        if (target == null) {
            reply(sender, "Player not found. They must have joined this server before.", NamedTextColor.RED);
            return true;
        }

        int reasonIndex = 1;
        Date expires = null;
        if (args.length > 2) {
            Duration parsed = parseDuration(args[1]);
            if (parsed != null) {
                expires = Date.from(java.time.Instant.now().plus(parsed));
                reasonIndex = 2;
            }
        }
        String reason = join(args, reasonIndex);
        String name = safeName(target, args[0]);
        Bukkit.getBanList(BanList.Type.NAME).addBan(name, reason, expires, sender.getName());
        if (target.isOnline()) {
            target.getPlayer().kickPlayer("Banned: " + reason);
        }
        String durationText = expires == null ? "permanently" : "until " + expires.toInstant();
        reply(sender, name + " was banned " + durationText + ". Reason: " + reason, NamedTextColor.GREEN);
        return true;
    }

    private boolean unban(CommandSender sender, String[] args) {
        if (args.length != 1) {
            return false;
        }
        OfflinePlayer target = resolve(args[0]);
        String name = target == null ? args[0] : safeName(target, args[0]);
        Bukkit.getBanList(BanList.Type.NAME).pardon(name);
        reply(sender, "Removed the name ban for " + name + ".", NamedTextColor.GREEN);
        return true;
    }

    private OfflinePlayer resolve(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) {
            return online;
        }
        UUID cachedId = Bukkit.getPlayerUniqueId(name);
        if (cachedId == null) {
            for (OfflinePlayer offline : Bukkit.getOfflinePlayers()) {
                if (name.equalsIgnoreCase(offline.getName())) {
                    return offline;
                }
            }
            return null;
        }
        return Bukkit.getOfflinePlayer(cachedId);
    }

    private String safeName(OfflinePlayer player, String fallback) {
        return player.getName() == null ? fallback : player.getName();
    }

    private Duration parseDuration(String input) {
        Matcher matcher = DURATION.matcher(input);
        if (!matcher.matches()) {
            return null;
        }
        long amount;
        try {
            amount = Long.parseLong(matcher.group(1));
        } catch (NumberFormatException exception) {
            return null;
        }
        if (amount <= 0 || amount > 365_000) {
            return null;
        }
        long multiplier = switch (matcher.group(2).toLowerCase(Locale.ROOT)) {
            case "s" -> 1;
            case "m" -> 60;
            case "h" -> 3_600;
            case "d" -> 86_400;
            case "w" -> 604_800;
            default -> throw new IllegalStateException("Unknown duration unit");
        };
        try {
            return Duration.ofSeconds(Math.multiplyExact(amount, multiplier));
        } catch (ArithmeticException exception) {
            return null;
        }
    }

    private String join(String[] args, int start) {
        StringBuilder result = new StringBuilder();
        for (int index = start; index < args.length; index++) {
            if (!result.isEmpty()) {
                result.append(' ');
            }
            result.append(args[index]);
        }
        return result.toString();
    }

    private void reply(CommandSender sender, String message, NamedTextColor color) {
        sender.sendMessage(Component.text(message, color));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length != 1 || !List.of("fwarn", "fwarnings", "fban", "funban").contains(command.getName().toLowerCase(Locale.ROOT))) {
            return List.of();
        }
        String prefix = args[0].toLowerCase(Locale.ROOT);
        List<String> names = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.getName().toLowerCase(Locale.ROOT).startsWith(prefix)) {
                names.add(player.getName());
            }
        }
        return names;
    }
}
