package com.craftbots.settlements;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.block.Furnace;
import org.bukkit.block.data.type.Bed;

import java.util.ArrayList;
import java.util.List;

/**
 * A registered building (Phase 7): a box in a settlement with a type. What it can do comes
 * from what is inside it (beds, chests, crafting tables, furnaces, a bell), so players
 * design the building freely. Contents are re-read from the world every few seconds.
 */
public final class Building {

    public final String name;
    public BuildingType type;
    public final WorkArea box;
    public String zone; // linked work zone (lumberyard, farm)

    // contents cache
    private long scannedAt;
    private final List<Block> beds = new ArrayList<>();
    private final List<Block> containers = new ArrayList<>();
    private final List<Block> tables = new ArrayList<>();
    private final List<Block> furnaces = new ArrayList<>();
    private Block bell;

    public Building(String name, BuildingType type, WorkArea box) {
        this.name = name;
        this.type = type;
        this.box = box;
    }

    private void scan() {
        long now = System.currentTimeMillis();
        if (now - scannedAt < 5000) return;
        scannedAt = now;
        beds.clear();
        containers.clear();
        tables.clear();
        furnaces.clear();
        bell = null;
        World w = org.bukkit.Bukkit.getWorld(box.world());
        if (w == null) return;
        for (int x = box.minX(); x <= box.maxX(); x++) {
            for (int z = box.minZ(); z <= box.maxZ(); z++) {
                if (!w.isChunkLoaded(x >> 4, z >> 4)) continue;
                for (int y = box.minY(); y <= box.maxY(); y++) {
                    Block b = w.getBlockAt(x, y, z);
                    Material m = b.getType();
                    if (m.isAir()) continue;
                    if (Tag.BEDS.isTagged(m)) {
                        if (b.getBlockData() instanceof Bed bd && bd.getPart() == Bed.Part.HEAD) beds.add(b);
                    } else if (m == Material.CRAFTING_TABLE) {
                        tables.add(b);
                    } else if (m == Material.BELL) {
                        bell = b;
                    } else if (b.getState() instanceof Furnace) {
                        if (m == Material.FURNACE) furnaces.add(b);
                    } else if (m == Material.CHEST || m == Material.TRAPPED_CHEST || m == Material.BARREL) {
                        if (b.getState() instanceof Container) containers.add(b);
                    }
                }
            }
        }
    }

    public void rescan() {
        scannedAt = 0;
    }

    public List<Block> beds() { scan(); return beds; }
    public List<Block> containers() { scan(); return containers; }
    public List<Block> tables() { scan(); return tables; }
    public List<Block> furnaces() { scan(); return furnaces; }
    public Block bell() { scan(); return bell; }

    public boolean contains(Location l) {
        return box.contains(l.getBlock());
    }

    /** A spot to wait at: the bell, else a crafting table, else the middle of the floor. */
    public Location gatherPoint(World w) {
        if (bell() != null) return bell.getLocation();
        if (!tables().isEmpty()) return tables.get(0).getLocation();
        return new Location(w, (box.minX() + box.maxX()) / 2, box.minY(), (box.minZ() + box.maxZ()) / 2);
    }

    public String describe() {
        return name + " (" + type.id() + "): " + box.minX() + " " + box.minY() + " " + box.minZ()
                + " to " + box.maxX() + " " + box.maxY() + " " + box.maxZ();
    }

    /** Contents summary, e.g. "2 beds, 3 chests". */
    public String contents() {
        List<String> out = new ArrayList<>();
        if (!beds().isEmpty()) out.add(beds.size() + " bed" + (beds.size() == 1 ? "" : "s"));
        if (!containers().isEmpty()) out.add(containers.size() + " chest" + (containers.size() == 1 ? "" : "s"));
        if (!tables().isEmpty()) out.add(tables.size() + " crafting table" + (tables.size() == 1 ? "" : "s"));
        if (!furnaces().isEmpty()) out.add(furnaces.size() + " furnace" + (furnaces.size() == 1 ? "" : "s"));
        if (bell() != null) out.add("a bell");
        return out.isEmpty() ? "empty" : String.join(", ", out);
    }
}
