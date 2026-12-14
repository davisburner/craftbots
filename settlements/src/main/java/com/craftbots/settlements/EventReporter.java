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
    /** Recent reports for /settle api events. */
    public record Logged(long seq, String settlement, JsonObject json) {}
    private final java.util.ArrayDeque<Logged> recent = new java.util.ArrayDeque<>();
    private long seq;
    private final java.util.Map<String, Long> toManager = new java.util.HashMap<>();
    /** Finished-task reports worth pushing to the manager; the rest are in /settle api events. */
    private static final java.util.Set<String> MANAGER_NEWS = java.util.Set.of(
            "SITE_COMPLETE", "BUILDING_REGISTERED", "MOVED_IN", "TOOL_BROKE");
    private static final int KEEP = 500;

    public java.util.List<Logged> since(String settlement, long after) {
        java.util.List<Logged> out = new java.util.ArrayList<>();
        for (Logged l : recent) if (l.seq() > after && (settlement == null || settlement.equalsIgnoreCase(l.settlement()))) out.add(l);
        return out;
    }

    public long lastSeq() {
        return seq;
    }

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
        json.addProperty("seq", ++seq);
        if (w.settlement != null) json.addProperty("settlement", w.settlement);
        recent.addLast(new Logged(seq, w.settlement, json));
        while (recent.size() > KEEP) recent.removeFirst();
        if (w.settlement != null && (kind == Kind.PROBLEM || MANAGER_NEWS.contains(type))) {
            Settlement s = plugin.settlements().get(w.settlement);
            Player m = s == null || s.manager == null ? null : Bukkit.getPlayerExact(s.manager);
            // The same problem from the same worker goes to the manager at most every 5 minutes.
            long now = System.currentTimeMillis();
            String key = w.id + "|" + message;
            Long last = toManager.get(key);
            if (m != null && (last == null || now - last > 5 * 60_000L)) {
                toManager.put(key, now);
                if (toManager.size() > 1000) toManager.clear();
                m.sendMessage(Component.text("SETTLE_EVENT " + json));
            }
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
