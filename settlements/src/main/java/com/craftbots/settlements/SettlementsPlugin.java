package com.craftbots.settlements;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.plugin.java.JavaPlugin;

import org.bukkit.Tag;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

public final class SettlementsPlugin extends JavaPlugin {

    private static SettlementsPlugin instance;
    private WorkerRegistry registry;
    private SettlementRegistry settlements;
    private Blueprints blueprints;
    private EquipListener equipListener;

    public EquipListener equipListener() {
        return equipListener;
    }
    private SettleCommand settleCommand;
    private final Map<UUID, Location[]> selections2 = new HashMap<>();
    private EventReporter reporter;
    private WorkerBrain brain;
    private final Map<UUID, UUID> selections = new HashMap<>();

    @Override
    public void onEnable() {
        instance = this;
        saveDefaultConfig();
        settlements = new SettlementRegistry(this);
        blueprints = new Blueprints(this);
        settlements.load();
        registry = new WorkerRegistry(this);
        reporter = new EventReporter(this);
        brain = new WorkerBrain(this);
        registry.load();

        WorkerCommand cmd = new WorkerCommand(this);
        PluginCommand pc = getCommand("worker");
        if (pc != null) {
            pc.setExecutor(cmd);
            pc.setTabCompleter(cmd);
        }
        api = new ApiCommand(this);
        SettleCommand settle = new SettleCommand(this);
        settleCommand = settle;
        PluginCommand sc = getCommand("settle");
        if (sc != null) {
            sc.setExecutor(settle);
            sc.setTabCompleter(settle);
        }
        equipListener = new EquipListener(this);
        getServer().getPluginManager().registerEvents(equipListener, this);
        getServer().getPluginManager().registerEvents(new WandListener(this), this);

        Bukkit.getScheduler().runTaskTimer(this, () -> {
            for (Worker w : registry.all().toArray(new Worker[0])) {
                try {
                    brain.tick(w);
                } catch (Exception e) {
                    getLogger().log(Level.WARNING, "Error while running worker " + w.name, e);
                }
            }
        }, 40L, WorkerBrain.CYCLE_TICKS);

        Bukkit.getScheduler().runTaskTimer(this, () -> {
            registry.saveIfDirty();
            settlements.saveIfDirty();
        }, 200L, 200L);
        getLogger().info("Settlements enabled. Sneak + right-click a villager with a tool or chest to hire a worker.");
    }

    @Override
    public void onDisable() {
        if (registry == null) return;
        for (Worker w : registry.all()) {
            Entity e = Bukkit.getEntity(w.id);
            if (e instanceof Villager v) v.getPathfinder().stopPathfinding();
        }
        registry.save();
        if (settlements != null) settlements.save();
    }

    public static SettlementsPlugin instance() {
        return instance;
    }

    public SettleCommand settleCommand() {
        return settleCommand;
    }

    public Blueprints blueprints() {
        return blueprints;
    }

    public SettlementRegistry settlements() {
        return settlements;
    }

    /** A player's /settle pos1 and pos2 corners. */
    public Location[] selection(Player p) {
        return selections2.computeIfAbsent(p.getUniqueId(), k -> new Location[2]);
    }

    public void setSelection(Player p, boolean first, Location l) {
        selection(p)[first ? 0 : 1] = l;
    }

    public WorkerRegistry registry() {
        return registry;
    }

    public EventReporter reporter() {
        return reporter;
    }

    public WorkerBrain brain() {
        return brain;
    }

    /** "harvest trees, farm crops" etc., from the items the villager carries. */
    public String describeJobs(Villager v) {
        List<String> out = new ArrayList<>();
        for (Job j : brain.equippedJobs(v)) out.add(j.description());
        if (WorkerBrain.has(v, m -> Tag.ITEMS_SAPLINGS.isTagged(m))) out.add("replant trees");
        if (WorkerBrain.has(v, Items::isSeed)) out.add("plant crops");
        return out.isEmpty() ? "nothing yet" : String.join(", ", out);
    }

    private ApiCommand api;

    public ApiCommand api() {
        return api;
    }

    public void select(Player p, Worker w) {
        if (w == null) selections.remove(p.getUniqueId());
        else selections.put(p.getUniqueId(), w.id);
    }

    public Worker selected(Player p) {
        UUID id = selections.get(p.getUniqueId());
        return id == null ? null : registry.get(id);
    }
}
