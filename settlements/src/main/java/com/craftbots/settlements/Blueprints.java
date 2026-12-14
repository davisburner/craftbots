package com.craftbots.settlements;

import java.io.File;
import java.util.Map;
import java.util.TreeMap;

/** Saved blueprints, one file each in plugins/Settlements/blueprints. */
public final class Blueprints {

    private final File folder;
    private final Map<String, Blueprint> cache = new TreeMap<>();

    public Blueprints(SettlementsPlugin plugin) {
        this.folder = new File(plugin.getDataFolder(), "blueprints");
    }

    public static boolean validName(String n) {
        return n.matches("[A-Za-z0-9_-]{1,32}");
    }

    public Blueprint get(String name) {
        if (name == null || !validName(name)) return null;
        String key = name.toLowerCase();
        Blueprint bp = cache.get(key);
        if (bp != null) return bp;
        File f = new File(folder, key + ".yml");
        if (!f.exists()) return null;
        bp = Blueprint.load(f);
        if (bp != null) cache.put(key, bp);
        return bp;
    }

    public void save(Blueprint bp) throws java.io.IOException {
        bp.save(new File(folder, bp.name.toLowerCase() + ".yml"));
        cache.put(bp.name.toLowerCase(), bp);
    }

    public boolean delete(String name) {
        cache.remove(name.toLowerCase());
        return new File(folder, name.toLowerCase() + ".yml").delete();
    }

    public java.util.List<String> names() {
        java.util.List<String> out = new java.util.ArrayList<>();
        File[] files = folder.listFiles((d, n) -> n.endsWith(".yml"));
        if (files != null) for (File f : files) out.add(f.getName().substring(0, f.getName().length() - 4));
        java.util.Collections.sort(out);
        return out;
    }
}
