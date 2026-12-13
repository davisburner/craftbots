package com.craftbots.settlements;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;

/**
 * An authorized work area: every column between two corners. Height runs from
 * 4 blocks below the lower corner to 48 blocks above the higher one, so whole
 * trees fit even if the corners were marked on the ground.
 */
public record WorkArea(String world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {

    public static final int BELOW = 4;
    public static final int ABOVE = 48;

    public static WorkArea of(Location a, Location b) {
        return new WorkArea(a.getWorld().getName(),
                Math.min(a.getBlockX(), b.getBlockX()),
                Math.min(a.getBlockY(), b.getBlockY()) - BELOW,
                Math.min(a.getBlockZ(), b.getBlockZ()),
                Math.max(a.getBlockX(), b.getBlockX()),
                Math.max(a.getBlockY(), b.getBlockY()) + ABOVE,
                Math.max(a.getBlockZ(), b.getBlockZ()));
    }

    public boolean contains(Block b) {
        return b.getWorld().getName().equals(world)
                && b.getX() >= minX && b.getX() <= maxX
                && b.getY() >= minY && b.getY() <= maxY
                && b.getZ() >= minZ && b.getZ() <= maxZ;
    }

    /** Same as contains, but ignores height. Used for picking up items. */
    public boolean containsColumn(Location l, int margin) {
        return l.getWorld() != null && l.getWorld().getName().equals(world)
                && l.getBlockX() >= minX - margin && l.getBlockX() <= maxX + margin
                && l.getBlockZ() >= minZ - margin && l.getBlockZ() <= maxZ + margin;
    }

    /** The exact box between the two corners (no extra height). Miners and diggers use this. */
    public boolean containsExact(Block b) {
        return contains(b) && b.getY() >= exactMinY() && b.getY() <= exactMaxY();
    }

    public int exactMinY() {
        return minY + BELOW;
    }

    public int exactMaxY() {
        return maxY - ABOVE;
    }

    /** Top of the ground layer that tree and crop scans look at. */
    public int groundTop() {
        return exactMaxY() + 12;
    }

    public long columns() {
        return (long) (maxX - minX + 1) * (maxZ - minZ + 1);
    }

    public String describe() {
        return String.format("%s (%d,%d) to (%d,%d), %d x %d", world, minX, minZ, maxX, maxZ,
                maxX - minX + 1, maxZ - minZ + 1);
    }

    public Location center(World w) {
        return new Location(w, (minX + maxX) / 2.0 + 0.5, minY + BELOW, (minZ + maxZ) / 2.0 + 0.5);
    }
}
