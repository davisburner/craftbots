package com.craftbots.settlements;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

/** Keeps every worker in plugins/Settlements/workers.yml so jobs survive restarts. */
public final class WorkerRegistry {

    private final SettlementsPlugin plugin;
    private final File file;
    private final Map<UUID, Worker> workers = new LinkedHashMap<>();
    private boolean dirty;

    public WorkerRegistry(SettlementsPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "workers.yml");
    }

    public Collection<Worker> all() {
        return workers.values();
    }

    public Worker get(UUID id) {
        return workers.get(id);
    }

    public Worker byName(String name) {
        for (Worker w : workers.values()) {
            if (w.name.equalsIgnoreCase(name)) return w;
        }
        return null;
    }

    public Worker add(UUID id, String name, UUID owner) {
        Worker w = new Worker(id, name);
        w.owner = owner;
        workers.put(id, w);
        markDirty();
        return w;
    }

    public void remove(UUID id) {
        workers.remove(id);
        markDirty();
    }

    public String nextName() {
        int n = 1;
        while (byName("Worker" + n) != null) n++;
        return "Worker" + n;
    }

    public void markDirty() {
        dirty = true;
    }

    public void saveIfDirty() {
        if (dirty) save();
    }

    public void load() {
        workers.clear();
        if (!file.exists()) return;
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection root = yml.getConfigurationSection("workers");
        if (root == null) return;
        for (String key : root.getKeys(false)) {
            try {
                ConfigurationSection s = root.getConfigurationSection(key);
                if (s == null) continue;
                Worker w = new Worker(UUID.fromString(key), s.getString("name", "Worker"));
                String owner = s.getString("owner");
                w.owner = owner == null ? null : UUID.fromString(owner);
                w.enabled = s.getBoolean("enabled", false);
                ConfigurationSection a = s.getConfigurationSection("area");
                if (a != null) {
                    w.area = new WorkArea(a.getString("world"), a.getInt("minX"), a.getInt("minY"), a.getInt("minZ"),
                            a.getInt("maxX"), a.getInt("maxY"), a.getInt("maxZ"));
                }
                ConfigurationSection c = s.getConfigurationSection("chest");
                if (c != null) {
                    World world = Bukkit.getWorld(c.getString("world", ""));
                    if (world != null) w.chest = new Location(world, c.getInt("x"), c.getInt("y"), c.getInt("z"));
                }
                ConfigurationSection pk = s.getConfigurationSection("pickup");
                if (pk != null) {
                    World world = Bukkit.getWorld(pk.getString("world", ""));
                    if (world != null) w.pickup = new Location(world, pk.getInt("x"), pk.getInt("y"), pk.getInt("z"));
                }
                w.handBackup = s.getItemStack("hand-backup", s.getItemStack("axe-backup"));
                w.settlement = s.getString("settlement");
                w.zones.addAll(s.getStringList("zones"));
                w.home = SettlementRegistry.loc(s.getConfigurationSection("home"), null);
                w.workstation = SettlementRegistry.loc(s.getConfigurationSection("workstation"), null);
                w.skills.addAll(s.getStringList("skills"));
                workers.put(w.id, w);
            } catch (Exception e) {
                plugin.getLogger().log(Level.WARNING, "Skipping broken worker entry " + key, e);
            }
        }
        plugin.getLogger().info("Loaded " + workers.size() + " worker(s).");
    }

    public void save() {
        YamlConfiguration yml = new YamlConfiguration();
        for (Worker w : workers.values()) {
            String p = "workers." + w.id + ".";
            yml.set(p + "name", w.name);
            yml.set(p + "owner", w.owner == null ? null : w.owner.toString());
            yml.set(p + "enabled", w.enabled);
            if (w.area != null) {
                WorkArea a = w.area;
                yml.set(p + "area.world", a.world());
                yml.set(p + "area.minX", a.minX());
                yml.set(p + "area.minY", a.minY());
                yml.set(p + "area.minZ", a.minZ());
                yml.set(p + "area.maxX", a.maxX());
                yml.set(p + "area.maxY", a.maxY());
                yml.set(p + "area.maxZ", a.maxZ());
            }
            if (w.chest != null && w.chest.getWorld() != null) {
                yml.set(p + "chest.world", w.chest.getWorld().getName());
                yml.set(p + "chest.x", w.chest.getBlockX());
                yml.set(p + "chest.y", w.chest.getBlockY());
                yml.set(p + "chest.z", w.chest.getBlockZ());
            }
            if (w.pickup != null && w.pickup.getWorld() != null) {
                yml.set(p + "pickup.world", w.pickup.getWorld().getName());
                yml.set(p + "pickup.x", w.pickup.getBlockX());
                yml.set(p + "pickup.y", w.pickup.getBlockY());
                yml.set(p + "pickup.z", w.pickup.getBlockZ());
            }
            yml.set(p + "settlement", w.settlement);
            yml.set(p + "zones", w.zones.isEmpty() ? null : w.zones);
            SettlementRegistry.putLoc(yml, p + "home", w.home);
            SettlementRegistry.putLoc(yml, p + "workstation", w.workstation);
            yml.set(p + "skills", w.skills.isEmpty() ? null : new ArrayList<>(w.skills));
            ItemStack hand = w.handBackup;
            yml.set(p + "hand-backup", hand == null || hand.isEmpty() ? null : hand);
        }
        try {
            plugin.getDataFolder().mkdirs();
            yml.save(file);
            dirty = false;
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not save workers.yml", e);
        }
    }
}
