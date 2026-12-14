package com.craftbots.settlements;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

/** Keeps settlements in plugins/Settlements/settlements.yml. */
public final class SettlementRegistry {

    private final SettlementsPlugin plugin;
    private final File file;
    private final Map<String, Settlement> settlements = new LinkedHashMap<>();
    private boolean dirty;

    public SettlementRegistry(SettlementsPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "settlements.yml");
    }

    public Collection<Settlement> all() {
        return settlements.values();
    }

    public Settlement get(String name) {
        if (name == null) return null;
        for (Settlement s : settlements.values()) if (s.name.equalsIgnoreCase(name)) return s;
        return null;
    }

    public Settlement at(Location l) {
        for (Settlement s : settlements.values()) if (s.contains(l)) return s;
        return null;
    }

    public void add(Settlement s) {
        settlements.put(s.name.toLowerCase(), s);
        markDirty();
    }

    public void remove(Settlement s) {
        settlements.remove(s.name.toLowerCase());
        markDirty();
    }

    public void markDirty() {
        dirty = true;
    }

    public void saveIfDirty() {
        if (dirty) save();
    }

    public void load() {
        settlements.clear();
        if (!file.exists()) return;
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection root = yml.getConfigurationSection("settlements");
        if (root == null) return;
        for (String key : root.getKeys(false)) {
            try {
                ConfigurationSection s = root.getConfigurationSection(key);
                if (s == null) continue;
                Settlement st = new Settlement(s.getString("name", key), s.getString("world", "world"),
                        s.getInt("centerX"), s.getInt("centerZ"), s.getInt("radius", 48));
                String owner = s.getString("owner");
                st.owner = owner == null ? null : UUID.fromString(owner);
                st.manager = s.getString("manager");
                World world = Bukkit.getWorld(st.world);
                st.meetingPoint = loc(s.getConfigurationSection("meeting-point"), world);
                ConfigurationSection zs = s.getConfigurationSection("zones");
                if (zs != null) {
                    for (String zk : zs.getKeys(false)) {
                        ConfigurationSection z = zs.getConfigurationSection(zk);
                        if (z == null) continue;
                        ZoneType type = ZoneType.parse(z.getString("type", ""));
                        if (type == null) continue;
                        WorkArea a = new WorkArea(st.world, z.getInt("minX"), z.getInt("minY"), z.getInt("minZ"),
                                z.getInt("maxX"), z.getInt("maxY"), z.getInt("maxZ"));
                        String zname = z.getString("name", zk);
                        st.zones.put(zname.toLowerCase(), new Settlement.Zone(zname, type, a));
                    }
                }
                ConfigurationSection ss = s.getConfigurationSection("storages");
                if (ss != null) {
                    for (String sk : ss.getKeys(false)) {
                        Location l = loc(ss.getConfigurationSection(sk), world);
                        if (l != null) st.storages.put(ss.getConfigurationSection(sk).getString("name", sk), l);
                    }
                }
                ConfigurationSection os = s.getConfigurationSection("orders");
                if (os != null) {
                    for (String ok : os.getKeys(false)) {
                        org.bukkit.Material m = org.bukkit.Material.matchMaterial(ok);
                        if (m != null && os.getInt(ok) > 0) st.orders.put(m, os.getInt(ok));
                    }
                }
                ConfigurationSection bs = s.getConfigurationSection("buildings");
                if (bs != null) {
                    for (String bk : bs.getKeys(false)) {
                        ConfigurationSection b = bs.getConfigurationSection(bk);
                        if (b == null) continue;
                        BuildingType type = BuildingType.parse(b.getString("type"));
                        if (type == null) continue;
                        Building bd = new Building(b.getString("name", bk), type, new WorkArea(st.world,
                                b.getInt("minX"), b.getInt("minY"), b.getInt("minZ"), b.getInt("maxX"), b.getInt("maxY"), b.getInt("maxZ")));
                        bd.zone = b.getString("zone");
                        st.buildings.put(bd.name.toLowerCase(), bd);
                    }
                }
                st.nextSiteId = s.getInt("next-site-id", 1);
                ConfigurationSection sts = s.getConfigurationSection("sites");
                if (sts != null) {
                    for (String sk : sts.getKeys(false)) {
                        ConfigurationSection x = sts.getConfigurationSection(sk);
                        if (x == null) continue;
                        Site site = new Site(x.getInt("id"), x.getString("blueprint"), st.world,
                                x.getInt("x"), x.getInt("y"), x.getInt("z"), x.getInt("rotation"));
                        site.done = x.getBoolean("done", false);
                        site.buildingType = BuildingType.parse(x.getString("building-type"));
                        for (String m : x.getStringList("ordered")) {
                            org.bukkit.Material mm = org.bukkit.Material.matchMaterial(m);
                            if (mm != null) site.ordered.add(mm);
                        }
                        st.sites.add(site);
                        st.nextSiteId = Math.max(st.nextSiteId, site.id + 1);
                    }
                }
                settlements.put(st.name.toLowerCase(), st);
            } catch (Exception e) {
                plugin.getLogger().log(Level.WARNING, "Skipping broken settlement entry " + key, e);
            }
        }
        plugin.getLogger().info("Loaded " + settlements.size() + " settlement(s).");
    }

    public void save() {
        YamlConfiguration yml = new YamlConfiguration();
        for (Settlement st : settlements.values()) {
            String p = "settlements." + st.name.toLowerCase() + ".";
            yml.set(p + "name", st.name);
            yml.set(p + "world", st.world);
            yml.set(p + "centerX", st.centerX);
            yml.set(p + "centerZ", st.centerZ);
            yml.set(p + "radius", st.radius);
            yml.set(p + "owner", st.owner == null ? null : st.owner.toString());
            yml.set(p + "manager", st.manager);
            putLoc(yml, p + "meeting-point", st.meetingPoint);
            for (Settlement.Zone z : st.zones.values()) {
                String zp = p + "zones." + z.name().toLowerCase() + ".";
                yml.set(zp + "name", z.name());
                yml.set(zp + "type", z.type().name());
                WorkArea a = z.area();
                yml.set(zp + "minX", a.minX());
                yml.set(zp + "minY", a.minY());
                yml.set(zp + "minZ", a.minZ());
                yml.set(zp + "maxX", a.maxX());
                yml.set(zp + "maxY", a.maxY());
                yml.set(zp + "maxZ", a.maxZ());
            }
            for (Map.Entry<String, Location> e : st.storages.entrySet()) {
                String sp = p + "storages." + e.getKey().toLowerCase();
                putLoc(yml, sp, e.getValue());
                yml.set(sp + ".name", e.getKey());
            }
            for (Map.Entry<org.bukkit.Material, Integer> e : st.orders.entrySet()) {
                yml.set(p + "orders." + e.getKey().name(), e.getValue());
            }
            for (Building b : st.buildings.values()) {
                String bp = p + "buildings." + b.name.toLowerCase() + ".";
                yml.set(bp + "name", b.name);
                yml.set(bp + "type", b.type.name());
                yml.set(bp + "zone", b.zone);
                yml.set(bp + "minX", b.box.minX());
                yml.set(bp + "minY", b.box.minY());
                yml.set(bp + "minZ", b.box.minZ());
                yml.set(bp + "maxX", b.box.maxX());
                yml.set(bp + "maxY", b.box.maxY());
                yml.set(bp + "maxZ", b.box.maxZ());
            }
            yml.set(p + "next-site-id", st.nextSiteId);
            for (Site site : st.sites) {
                String sp = p + "sites." + site.id + ".";
                yml.set(sp + "id", site.id);
                yml.set(sp + "blueprint", site.blueprint);
                yml.set(sp + "x", site.minX);
                yml.set(sp + "y", site.minY);
                yml.set(sp + "z", site.minZ);
                yml.set(sp + "rotation", site.rotation);
                yml.set(sp + "done", site.done);
                yml.set(sp + "building-type", site.buildingType == null ? null : site.buildingType.name());
                if (!site.ordered.isEmpty()) yml.set(sp + "ordered", site.ordered.stream().map(Enum::name).toList());
            }
        }
        try {
            plugin.getDataFolder().mkdirs();
            yml.save(file);
            dirty = false;
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not save settlements.yml", e);
        }
    }

    static Location loc(ConfigurationSection s, World fallback) {
        if (s == null) return null;
        World w = Bukkit.getWorld(s.getString("world", ""));
        if (w == null) w = fallback;
        if (w == null) return null;
        return new Location(w, s.getInt("x"), s.getInt("y"), s.getInt("z"));
    }

    static void putLoc(YamlConfiguration yml, String path, Location l) {
        if (l == null || l.getWorld() == null) return;
        yml.set(path + ".world", l.getWorld().getName());
        yml.set(path + ".x", l.getBlockX());
        yml.set(path + ".y", l.getBlockY());
        yml.set(path + ".z", l.getBlockZ());
    }
}
