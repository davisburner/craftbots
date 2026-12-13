package com.craftbots.settlements;

import com.google.gson.JsonObject;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

/**
 * Every worker report goes to three places:
 *  - the server console,
 *  - plugins/Settlements/events.jsonl (one JSON object per line; a manager AI
 *    can read this later in Phase 4),
 *  - the worker's owner in chat, when they are online.
 */
public final class EventReporter {

    public enum Kind { INFO, TASK_COMPLETE, PROBLEM }

    private final SettlementsPlugin plugin;
    private final File file;

    public EventReporter(SettlementsPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "events.jsonl");
    }

    public void report(Worker w, Kind kind, String type, String message, Location where) {
        // Problems are re-checked every half second; only report each one once in a row.
        boolean dedupe = kind == Kind.PROBLEM || type.equals("AREA_CLEARED");
        boolean repeat = message.equals(w.lastReport);
        w.lastReport = message;
        if (dedupe && repeat) return;

        plugin.getLogger().info("[" + w.name + "] " + type + ": " + message);

        JsonObject json = new JsonObject();
        json.addProperty("time", Instant.now().toString());
        json.addProperty("worker", w.name);
        json.addProperty("worker_id", w.id.toString());
        json.addProperty("kind", kind.name());
        json.addProperty("type", type);
        json.addProperty("state", w.state.name());
        json.addProperty("message", message);
        if (where != null && where.getWorld() != null) {
            json.addProperty("world", where.getWorld().getName());
            json.addProperty("x", where.getBlockX());
            json.addProperty("y", where.getBlockY());
            json.addProperty("z", where.getBlockZ());
        }
        try {
            plugin.getDataFolder().mkdirs();
            try (Writer out = new FileWriter(file, StandardCharsets.UTF_8, true)) {
                out.write(json + "\n");
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Could not write events.jsonl: " + e.getMessage());
        }

        if (kind != Kind.INFO && plugin.getConfig().getBoolean("chat-reports", true) && w.owner != null) {
            Player p = Bukkit.getPlayer(w.owner);
            if (p != null) {
                NamedTextColor color = kind == Kind.PROBLEM ? NamedTextColor.RED : NamedTextColor.GREEN;
                p.sendMessage(Component.text("[" + w.name + "] ", NamedTextColor.GOLD)
                        .append(Component.text(message, color)));
            }
        }
    }
}
