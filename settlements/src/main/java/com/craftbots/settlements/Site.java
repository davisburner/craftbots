package com.craftbots.settlements;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * A construction site (Phase 6): a blueprint placed in the world at a corner, turned
 * some quarter turns. What is left to do is worked out from the world each time, so
 * players can help or break things and the builder just carries on.
 */
public final class Site {

    /** One thing left to do: place a block, or clear one that is in the way (data == null). */
    public record Task(Block block, BlockData data, Material cost) {
        public boolean isClear() {
            return data == null;
        }
    }

    public final int id;
    public final String blueprint;
    public final String world;
    public final int minX, minY, minZ;
    public final int rotation;
    public boolean done;
    /** Registered as this kind of building when finished (Phase 7), or null. */
    public BuildingType buildingType;
    /** Orders added by /settle site order, removed again when the site is finished. */
    public final java.util.Set<Material> ordered = new java.util.LinkedHashSet<>();

    public Site(int id, String blueprint, String world, int minX, int minY, int minZ, int rotation) {
        this.id = id;
        this.blueprint = blueprint;
        this.world = world;
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.rotation = rotation;
    }

    public World bukkitWorld() {
        return Bukkit.getWorld(world);
    }

    /** Everything still to do, lowest layer first, clearing before placing in each layer. */
    public List<Task> pending(Blueprint bp) {
        List<Task> out = new ArrayList<>();
        World w = bukkitWorld();
        if (w == null || bp == null) return out;
        int[] rs = bp.rotatedSize(rotation);
        Set<Long> filled = new HashSet<>();
        for (Blueprint.Entry e : bp.blocks) {
            int[] p = bp.rotate(e.x(), e.z(), rotation);
            int x = minX + p[0], y = minY + e.y(), z = minZ + p[1];
            filled.add(key(x, y, z));
            if (Blueprint.skipped(e.data())) continue;
            BlockData want = Blueprint.rotateData(e.data(), rotation);
            Block b = w.getBlockAt(x, y, z);
            if (b.getType() == want.getMaterial()) continue;
            if (!b.getType().isAir() && !b.isLiquid() && !b.isPassable()) {
                out.add(new Task(b, null, null)); // something solid in the way: clear it first
            }
            out.add(new Task(b, want, Blueprint.cost(want)));
        }
        // Clear the rest of the box (where the blueprint has air), except the ground layer below it.
        for (int y = minY; y < minY + bp.sizeY; y++) {
            for (int x = minX; x < minX + rs[0]; x++) {
                for (int z = minZ; z < minZ + rs[1]; z++) {
                    if (filled.contains(key(x, y, z))) continue;
                    Block b = w.getBlockAt(x, y, z);
                    if (b.getType().isAir() || b.isLiquid()) continue;
                    if (b.getType().getHardness() < 0 || b.getState() instanceof org.bukkit.block.TileState) continue;
                    out.add(new Task(b, null, null));
                }
            }
        }
        out.sort(Comparator.<Task>comparingInt(t -> t.block().getY()).thenComparing(t -> !t.isClear()));
        return out;
    }

    private static long key(int x, int y, int z) {
        return ((long) x & 0x3FFFFFF) << 38 | ((long) z & 0x3FFFFFF) << 12 | (y & 0xFFF);
    }

    public String describe(Blueprint bp) {
        int[] rs = bp == null ? new int[]{0, 0} : bp.rotatedSize(rotation);
        return "#" + id + " " + blueprint + " at " + minX + " " + minY + " " + minZ
                + (bp == null ? "" : " (" + rs[0] + " x " + bp.sizeY + " x " + rs[1] + ")");
    }
}
