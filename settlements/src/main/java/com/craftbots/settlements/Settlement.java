package com.craftbots.settlements;

import org.bukkit.Location;
import org.bukkit.block.Block;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * A settlement (brief section 05/Phase 3): a square boundary around a center, with
 * named work zones and named storage containers inside it. Workers belong to one.
 */
public final class Settlement {

    public record Zone(String name, ZoneType type, WorkArea area) {}

    public final String name;
    public final String world;
    public final int centerX;
    public final int centerZ;
    public int radius;
    public UUID owner;
    public String manager;          // player (usually CraftBot) that gets SETTLE_EVENT lines
    public final Map<String, Zone> zones = new LinkedHashMap<>();
    public final Map<String, Location> storages = new LinkedHashMap<>();
    public Location meetingPoint; // the bell it was founded at, if any
    /** Production orders (Phase 5): keep at least this many of each item in storage. */
    public final Map<org.bukkit.Material, Integer> orders = new LinkedHashMap<>();
    /** Construction sites (Phase 6), in the order they were placed. */
    public final java.util.List<Site> sites = new java.util.ArrayList<>();
    public int nextSiteId = 1;

    /** Registered buildings (Phase 7), by lower-case name. */
    public final Map<String, Building> buildings = new LinkedHashMap<>();

    public Building building(String n) {
        return n == null ? null : buildings.get(n.toLowerCase());
    }

    public java.util.List<Building> buildings(BuildingType type) {
        java.util.List<Building> out = new java.util.ArrayList<>();
        for (Building b : buildings.values()) if (b.type == type) out.add(b);
        return out;
    }

    /** The lumberyard or farm linked to a zone, if any. */
    public Building buildingForZone(String zoneName) {
        if (zoneName == null) return null;
        for (Building b : buildings.values()) if (zoneName.equalsIgnoreCase(b.zone)) return b;
        return null;
    }

    public Site site(int id) {
        for (Site s : sites) if (s.id == id) return s;
        return null;
    }

    public Settlement(String name, String world, int centerX, int centerZ, int radius) {
        this.name = name;
        this.world = world;
        this.centerX = centerX;
        this.centerZ = centerZ;
        this.radius = radius;
    }

    public boolean contains(Location l) {
        return l.getWorld() != null && l.getWorld().getName().equals(world)
                && Math.abs(l.getBlockX() - centerX) <= radius && Math.abs(l.getBlockZ() - centerZ) <= radius;
    }

    public boolean contains(Block b) {
        return contains(b.getLocation());
    }

    public boolean contains(WorkArea a) {
        return a.world().equals(world)
                && a.minX() >= centerX - radius && a.maxX() <= centerX + radius
                && a.minZ() >= centerZ - radius && a.maxZ() <= centerZ + radius;
    }

    public Zone zone(String zoneName) {
        for (Zone z : zones.values()) if (z.name().equalsIgnoreCase(zoneName)) return z;
        return null;
    }

    public String storageName(Location l) {
        for (Map.Entry<String, Location> e : storages.entrySet()) {
            if (e.getValue().getBlock().equals(l.getBlock())) return e.getKey();
        }
        return null;
    }

    public Location storage(String storageName) {
        for (Map.Entry<String, Location> e : storages.entrySet()) {
            if (e.getKey().equalsIgnoreCase(storageName)) return e.getValue();
        }
        return null;
    }

    public String describe() {
        return name + " (" + world + ", center " + centerX + " " + centerZ + ", " + (radius * 2 + 1) + " x " + (radius * 2 + 1) + ")";
    }
}
