package com.craftbots.settlements;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.entity.Villager;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Axe: cut natural trees in the area. Saplings: replant them. */
public final class LumberJob implements Job {

    private static final int MAX_TREE_LOGS = 200;

    private final SettlementsPlugin plugin;
    private final WorkerBrain brain;

    public LumberJob(SettlementsPlugin plugin, WorkerBrain brain) {
        this.plugin = plugin;
        this.brain = brain;
    }

    @Override public String id() { return "lumber"; }
    @Override public String description() { return "harvest trees"; }
    @Override public String verb() { return "Chopping"; }
    @Override public Tag<Material> toolTag() { return Tag.ITEMS_AXES; }

    @Override
    public boolean wantsItem(Worker w, Material m) {
        return Tag.ITEMS_LOGS.isTagged(m) || Tag.ITEMS_SAPLINGS.isTagged(m) || m == Material.APPLE || m == Material.STICK;
    }

    @Override
    public int keepAmount(SettlementsPlugin plugin, Material m) {
        return Tag.ITEMS_SAPLINGS.isTagged(m) ? plugin.getConfig().getInt("keep-saplings", 16) : 0;
    }

    @Override
    public Block findTarget(Villager v, Worker w) {
        WorkArea a = w.areaFor(this);
        World world = Bukkit.getWorld(a.world());
        if (world == null || !world.equals(v.getWorld())) return null;
        Location here = v.getLocation();
        List<Block> candidates = new ArrayList<>();
        for (int x = a.minX(); x <= a.maxX(); x++) {
            for (int z = a.minZ(); z <= a.maxZ(); z++) {
                if (!world.isChunkLoaded(x >> 4, z >> 4)) continue; // never force-load chunks
                for (int y = a.minY(); y <= a.groundTop(); y++) {
                    Block b = world.getBlockAt(x, y, z);
                    if (Tag.LOGS.isTagged(b.getType())
                            && Tag.DIRT.isTagged(b.getRelative(BlockFace.DOWN).getType())
                            && !w.skipped.contains(b)) {
                        candidates.add(b);
                        break;
                    }
                }
            }
        }
        candidates.sort(Comparator.comparingDouble(b -> b.getLocation().add(0.5, 0, 0.5).distanceSquared(here)));
        boolean naturalOnly = plugin.getConfig().getBoolean("natural-trees-only", true);
        int checked = 0;
        for (Block b : candidates) {
            if (!naturalOnly) return b;
            if (scanTree(b, a).naturalLeaves >= 3) return b;
            if (++checked >= 25) break;
        }
        return null;
    }

    @Override
    public boolean arrive(Villager v, Worker w) {
        if (!Tag.LOGS.isTagged(w.target.getType())) return false;
        TreeScan tree = scanTree(w.target, w.areaFor(this));
        if (tree.logs.isEmpty()) return false;
        w.queue.clear();
        w.queue.addAll(tree.logs);
        w.replantSapling = saplingFor(w.target.getType());
        return true;
    }

    @Override
    public Step work(Villager v, Worker w, ItemStack axe) {
        Block log = w.queue.peekFirst();
        if (log == null) {
            w.replantSpot = w.target;
            return Step.DONE;
        }
        if (!Tag.LOGS.isTagged(log.getType()) || !w.areaFor(this).contains(log)) {
            w.queue.pollFirst(); // already gone, or outside the authorized area
            return Step.CONTINUE;
        }
        v.lookAt(log.getLocation().add(0.5, 0.5, 0.5));
        v.swingMainHand();
        w.progress++;
        // About 0.5 s (gold/netherite) to 3 s (wood) per log. Tuning guess.
        int cycles = Math.max(1, (int) Math.ceil(12.0 / Items.tierSpeed(axe.getType())));
        if (w.progress < cycles) return Step.CONTINUE;
        w.progress = 0;
        w.queue.pollFirst();
        log.breakNaturally(axe, true); // real drops, particles and sound
        w.actionsThisTrip++;
        if (!brain.wearTool(v, w)) return Step.CONTINUE; // state already changed
        return Step.CONTINUE;
    }

    @Override
    public void afterCollect(Villager v, Worker w) {
        Block spot = w.replantSpot;
        w.replantSpot = null;
        if (spot == null || !plugin.getConfig().getBoolean("replant", true)) return;
        if (!spot.getType().isAir() || !Tag.DIRT.isTagged(spot.getRelative(BlockFace.DOWN).getType())) return;
        Material sapling = WorkerBrain.takeOne(v, Tag.ITEMS_SAPLINGS::isTagged, w.replantSapling);
        if (sapling == null) return;
        spot.setType(sapling);
        v.swingMainHand();
        plugin.reporter().report(w, EventReporter.Kind.INFO, "REPLANTED", "Planted a " + Items.pretty(sapling) + ".", spot.getLocation());
    }

    // ------------------------------------------------------------------ tree scanning

    private record TreeScan(List<Block> logs, int naturalLeaves) {}

    /** All connected logs (diagonals count) inside the area, bottom first, plus a count of natural leaves. */
    private TreeScan scanTree(Block base, WorkArea area) {
        List<Block> logs = new ArrayList<>();
        Set<Block> seen = new HashSet<>();
        Set<Block> leaves = new HashSet<>();
        ArrayDeque<Block> queue = new ArrayDeque<>();
        queue.add(base);
        seen.add(base);
        while (!queue.isEmpty() && logs.size() < MAX_TREE_LOGS) {
            Block b = queue.poll();
            logs.add(b);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0) continue;
                        Block n = b.getRelative(dx, dy, dz);
                        if (Tag.LOGS.isTagged(n.getType())) {
                            if (area.contains(n) && seen.add(n)) queue.add(n);
                        } else if (Tag.LEAVES.isTagged(n.getType())
                                && !(n.getBlockData() instanceof Leaves l && l.isPersistent())) {
                            leaves.add(n);
                        }
                    }
                }
            }
        }
        logs.sort(Comparator.comparingInt(Block::getY));
        return new TreeScan(logs, leaves.size());
    }

    private static Material saplingFor(Material log) {
        String name = log.name();
        if (name.startsWith("STRIPPED_")) name = name.substring("STRIPPED_".length());
        if (name.equals("MANGROVE_LOG")) return Material.MANGROVE_PROPAGULE;
        if (!name.endsWith("_LOG")) return null;
        return Material.matchMaterial(name.replace("_LOG", "_SAPLING"));
    }
}
