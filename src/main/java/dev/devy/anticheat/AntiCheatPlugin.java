package dev.devy.anticheat;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

public final class AntiCheatPlugin extends JavaPlugin {

    private final Map<UUID, Map<String, Integer>> violations = new HashMap<>();
    private final Set<UUID> muted = new HashSet<>();
    private final Set<UUID> debugging = new HashSet<>();
    private ClientInfo clientInfo;

    private final Map<UUID, Map<String, int[]>> buffers = new HashMap<>();

    boolean enabled(String key) {
        return getConfig().getBoolean("checks." + key + ".enabled");
    }

    /** The bypass permission only counts when allow-bypass is on, so a "*" grant can't hide anyone. */
    boolean bypassed(Player player) {
        return getConfig().getBoolean("allow-bypass") && player.hasPermission("anticheat.bypass");
    }

    /**
     * One suspicious event. Alerts once checks.KEY.buffer of them happen,
     * each within 30 seconds of the one before.
     */
    void fail(Player player, String key, String name, String detail) {
        if (!enabled(key) || bypassed(player)) {
            return;
        }
        int now = Bukkit.getCurrentTick();
        int[] buffer = buffers.computeIfAbsent(player.getUniqueId(), id -> new HashMap<>())
                .computeIfAbsent(key, k -> new int[2]);
        if (now - buffer[1] > 600) {
            buffer[0] = 0;
        }
        buffer[1] = now;
        int needed = getConfig().getInt("checks." + key + ".buffer");
        buffer[0]++;
        debug(player.getName() + " " + key + " " + buffer[0] + "/" + needed + ": " + detail);
        if (buffer[0] >= needed) {
            buffer[0] = 0;
            flag(player, name, detail);
        }
    }

    void debug(String text) {
        for (UUID id : debugging) {
            Player staff = Bukkit.getPlayer(id);
            if (staff != null) {
                staff.sendMessage("[AC debug] " + text);
            }
        }
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getServer().getPluginManager().registerEvents(new TriggerBotListener(this), this);
        getServer().getPluginManager().registerEvents(new MovementListener(this), this);
        getServer().getPluginManager().registerEvents(new CombatListener(this), this);
        getServer().getPluginManager().registerEvents(new WorldListener(this), this);
        getServer().getPluginManager().registerEvents(new AntiXray(this), this);
        clientInfo = new ClientInfo(this);
        getServer().getPluginManager().registerEvents(clientInfo, this);
        getLogger().info("Checks are running. Use /ac test and /ac status <player> if alerts seem missing.");
    }

    void flag(Player suspect, String check, String detail) {
        int level = violations
                .computeIfAbsent(suspect.getUniqueId(), id -> new HashMap<>())
                .merge(check, 1, Integer::sum);

        String text = getConfig().getString("alerts.format", "%player% failed %check%")
                .replace("%player%", suspect.getName())
                .replace("%check%", check)
                .replace("%detail%", detail)
                .replace("%vl%", Integer.toString(level))
                .replace("%ping%", Integer.toString(suspect.getPing()));
        notifyStaff(text);
    }

    void notifyStaff(String text) {
        Component message = colored(text);
        for (Player staff : Bukkit.getOnlinePlayers()) {
            if (staff.hasPermission("anticheat.alerts") && !muted.contains(staff.getUniqueId())) {
                staff.sendMessage(message);
            }
        }
        if (getConfig().getBoolean("alerts.log-to-console")) {
            Bukkit.getConsoleSender().sendMessage(message);
        }
    }

    private static Component colored(String text) {
        return LegacyComponentSerializer.legacyAmpersand().deserialize(text);
    }

    void forget(UUID player) {
        violations.remove(player);
        buffers.remove(player);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String sub = args.length > 0 ? args[0].toLowerCase() : "";
        if (sub.equals("alerts") && sender instanceof Player player
                && player.hasPermission("anticheat.alerts")) {
            boolean nowOn = muted.remove(player.getUniqueId());
            if (!nowOn) {
                muted.add(player.getUniqueId());
            }
            player.sendMessage("AntiCheat alerts " + (nowOn ? "on" : "off"));
            return true;
        }
        if (sub.equals("client") && args.length > 1 && sender.hasPermission("anticheat.alerts")) {
            Player target = Bukkit.getPlayerExact(args[1]);
            if (target == null) {
                sender.sendMessage("That player is not online");
            } else {
                sender.sendMessage(colored(clientInfo.describe(target)));
            }
            return true;
        }
        if (sub.equals("test") && sender.hasPermission("anticheat.alerts")) {
            notifyStaff("&8[&cAC&8] &7Test alert from &f" + sender.getName());
            sender.sendMessage("Test sent. Staff with anticheat.alerts and alerts on should see it.");
            return true;
        }
        if (sub.equals("debug") && sender instanceof Player player
                && player.hasPermission("anticheat.admin")) {
            boolean on = debugging.add(player.getUniqueId());
            if (!on) {
                debugging.remove(player.getUniqueId());
            }
            player.sendMessage("AntiCheat debug " + (on ? "on" : "off"));
            return true;
        }
        if (sub.equals("status") && args.length > 1 && sender.hasPermission("anticheat.admin")) {
            Player target = Bukkit.getPlayerExact(args[1]);
            if (target == null) {
                sender.sendMessage("That player is not online");
                return true;
            }
            sender.sendMessage("Status of " + target.getName()
                    + ": bypass=" + bypassed(target)
                    + ", gamemode=" + target.getGameMode()
                    + ", allowFlight=" + target.getAllowFlight()
                    + ", TPS=" + String.format("%.1f", Bukkit.getTPS()[0])
                    + " (movement checks pause under 18)"
                    + ", players-only=" + getConfig().getBoolean("players-only"));
            return true;
        }
        if (sub.equals("reload") && sender.hasPermission("anticheat.admin")) {
            reloadConfig();
            sender.sendMessage("AntiCheat config reloaded");
            return true;
        }
        sender.sendMessage("Usage: /" + label + " <alerts|client|status|debug|test|reload>");
        return true;
    }
}
