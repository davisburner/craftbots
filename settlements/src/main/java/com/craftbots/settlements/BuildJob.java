package com.craftbots.settlements;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.entity.Villager;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Brick item (Phase 6): builds the settlement's construction sites. It works one layer at a
 * time from the bottom: fetch the blocks that layer needs from storage, clear anything in
 * the way, place blocks within reach, repeat.
 */
public final class BuildJob implements Job {

    private static final int FETCH = 0, BUILD = 1;
    private static final double PLACE_REACH = 4.5;

    private final SettlementsPlugin plugin;
    private final WorkerBrain brain;

    public BuildJob(SettlementsPlugin plugin, WorkerBrain brain) {
        this.plugin = plugin;
        this.brain = brain;
    }

    @Override public String id() { return "build"; }
    @Override public String description() { return "build construction sites"; }
    @Override public String verb() { return "Building"; }
    @Override public Tag<Material> toolTag() { return null; }
    @Override public boolean collectsDrops() { return false; }
    @Override public int idleSeconds() { return 10; }
    @Override public double reach() { return 4.0; }

    @Override
    public boolean equipped(WorkerBrain brain, Villager v) {
        return WorkerBrain.hasItem(v, Material.BRICK);
    }

    @Override
    public String missing(Villager v, Worker w) {
        if (plugin.settlements().get(w.settlement) == null) return "to belong to a settlement (/worker join), whose sites it builds";
        return null;
    }

    @Override
    public boolean wantsItem(Worker w, Material m) {
        return false;
    }

    @Override
    public int keepFor(Worker w, SettlementsPlugin plugin, Material m) {
        if (m == Material.BRICK) return 1;
        return w.buildMaterials.contains(m) ? Integer.MAX_VALUE : 0;
    }

    private Site currentSite(Worker w) {
        Settlement s = plugin.settlements().get(w.settlement);
        if (s == null) return null;
        for (Site site : s.sites) if (!site.done) return site;
        return null;
    }

    /** The lowest layer that still has work. */
    private static List<Site.Task> lowestLayer(List<Site.Task> pending) {
        List<Site.Task> out = new ArrayList<>();
        if (pending.isEmpty()) return out;
        int y = pending.get(0).block().getY();
        for (Site.Task t : pending) {
            if (t.block().getY() != y) break;
            out.add(t);
        }
        return out;
    }

    private static boolean canDo(Villager v, Site.Task t) {
        return t.isClear() || t.cost() == null || Storage.count(v.getInventory(), m -> m == t.cost()) > 0;
    }

    @Override
    public Block findTarget(Villager v, Worker w) {
        Site site = currentSite(w);
        if (site == null) {
            w.buildMaterials.clear();
            return null;
        }
        Blueprint bp = plugin.blueprints().get(site.blueprint);
        if (bp == null) {
            plugin.reporter().report(w, EventReporter.Kind.PROBLEM, "BLUEPRINT_MISSING",
                    "The blueprint \"" + site.blueprint + "\" for site #" + site.id + " is gone.", v.getLocation());
            return null;
        }
        List<Site.Task> pending = site.pending(bp);
        if (pending.isEmpty()) {
            site.done = true;
            Settlement st = plugin.settlements().get(w.settlement);
            if (st != null) for (Material m : site.ordered) st.orders.remove(m);
            if (st != null && site.buildingType != null) {
                // Register the finished building (Phase 7).
                int[] rs = bp.rotatedSize(site.rotation);
                String name = site.blueprint + "-" + site.id;
                Building b = new Building(name, site.buildingType, new WorkArea(site.world, site.minX, site.minY, site.minZ,
                        site.minX + rs[0] - 1, site.minY + bp.sizeY - 1, site.minZ + rs[1] - 1));
                st.buildings.put(name.toLowerCase(), b);
                plugin.reporter().report(w, EventReporter.Kind.INFO, "BUILDING_REGISTERED",
                        "Registered " + name + " as a " + site.buildingType.id() + ".", v.getLocation());
            }
            site.ordered.clear();
            plugin.settlements().markDirty();
            w.buildMaterials.clear();
            plugin.reporter().report(w, EventReporter.Kind.TASK_COMPLETE, "SITE_COMPLETE",
                    "Finished building " + site.blueprint + " (site #" + site.id + ").", v.getLocation());
            return null;
        }
        // Remember every material the rest of the site needs, so it isn't handed in by mistake.
        w.buildMaterials.clear();
        for (Site.Task t : pending) if (t.cost() != null) w.buildMaterials.add(t.cost());

        List<Site.Task> layer = lowestLayer(pending);
        Location here = v.getLocation();
        Site.Task best = null;
        double bestD = Double.MAX_VALUE;
        for (Site.Task t : layer) {
            if (w.skipped.contains(t.block()) || !canDo(v, t)) continue;
            double d = t.block().getLocation().add(0.5, 0, 0.5).distanceSquared(here);
            if (d < bestD) {
                bestD = d;
                best = t;
            }
        }
        if (best != null) {
            w.mode = BUILD;
            return best.block();
        }
        // Need materials for this layer (fetch some for the layers above too, while we're there).
        Map<Material, Integer> need = new LinkedHashMap<>();
        for (Site.Task t : layer) if (t.cost() != null && !w.skipped.contains(t.block())) need.merge(t.cost(), 1, Integer::sum);
        if (need.isEmpty()) {
            // Only unreachable blocks left on this layer: forget them and try again later.
            w.skipped.clear();
            return null;
        }
        Block src = Storage.mostOf(Storage.sources(w), need::containsKey);
        if (src == null) {
            List<String> list = new ArrayList<>();
            need.forEach((m, n) -> list.add(n + " " + Items.pretty(m)));
            plugin.reporter().report(w, EventReporter.Kind.PROBLEM, "MISSING_MATERIALS",
                    "Site #" + site.id + " (" + site.blueprint + ") needs " + String.join(", ", list)
                            + " in storage. Tip: /settle site order " + site.id + " makes them orders.", v.getLocation());
            return null;
        }
        w.mode = FETCH;
        return src;
    }

    /**
     * Where to stand to place a block: on the ground outside the building if that is within
     * reach, otherwise on its floor. Never on top of walls, so it doesn't end up on the roof.
     */
    @Override
    public Location standSpot(Worker w, Block target) {
        if (w.mode == FETCH) return WorkerBrain.standSpotNear(target);
        Site site = currentSite(w);
        Blueprint bp = site == null ? null : plugin.blueprints().get(site.blueprint);
        if (bp == null) return WorkerBrain.standSpotNear(target);
        int[] rs = bp.rotatedSize(site.rotation);
        Location c = target.getLocation().add(0.5, 0.5, 0.5);
        Location outside = null, inside = null;
        double bestOut = Double.MAX_VALUE, bestIn = Double.MAX_VALUE;
        for (int dx = -5; dx <= 5; dx++) {
            for (int dz = -5; dz <= 5; dz++) {
                int x = target.getX() + dx, z = target.getZ() + dz;
                boolean in = x >= site.minX && x < site.minX + rs[0] && z >= site.minZ && z < site.minZ + rs[1];
                for (int y = site.minY - 1; y <= site.minY + 1; y++) {
                    if (in && y != site.minY + 1) continue; // inside: only standing on its floor
                    Block feet = target.getWorld().getBlockAt(x, y, z);
                    if (!WorkerBrain.isStandable(feet)) continue;
                    double d = feet.getLocation().add(0.5, 1.6, 0.5).distance(c);
                    if (d > PLACE_REACH - 0.3) continue;
                    if (in && d < bestIn) {
                        bestIn = d;
                        inside = feet.getLocation().add(0.5, 0, 0.5);
                    } else if (!in && d < bestOut) {
                        bestOut = d;
                        outside = feet.getLocation().add(0.5, 0, 0.5);
                    }
                }
            }
        }
        if (outside != null) return outside;
        if (inside != null) return inside;
        return WorkerBrain.standSpotNear(target);
    }

    @Override
    public boolean inReach(Villager v, Block target) {
        if (Storage.inv(target) != null) return WorkerBrain.isNear(v, target, 2.5, 3.0); // fetching
        return v.getLocation().add(0, 1.6, 0).distance(target.getLocation().add(0.5, 0.5, 0.5)) <= PLACE_REACH - 0.2;
    }

    @Override
    public boolean arrive(Villager v, Worker w) {
        if (w.mode == FETCH) return Storage.inv(w.target) != null;
        return true;
    }

    @Override
    public Step work(Villager v, Worker w, ItemStack hand) {
        if (w.mode == FETCH) {
            fetch(v, w);
            return Step.DONE;
        }
        if (++w.progress < 2) return Step.CONTINUE;
        w.progress = 0;
        Site site = currentSite(w);
        Blueprint bp = site == null ? null : plugin.blueprints().get(site.blueprint);
        if (bp == null) return Step.DONE;
        List<Site.Task> layer = lowestLayer(site.pending(bp));
        Location eye = v.getLocation().add(0, 1.6, 0);
        Block feet = v.getLocation().getBlock();
        int done = 0;
        for (Site.Task t : layer) {
            if (done >= 2) break;
            Block b = t.block();
            if (b.getLocation().add(0.5, 0.5, 0.5).distance(eye) > PLACE_REACH) continue;
            if (!canDo(v, t)) continue;
            if (t.isClear()) {
                clear(v, b);
            } else {
                if (b.equals(feet) || b.equals(feet.getRelative(0, 1, 0))) {
                    if (t.data().getMaterial().isSolid()) {
                        // Standing where a block goes: step aside and place it next time.
                        Location spot = WorkerBrain.standSpotNear(b.getRelative(0, b.equals(feet) ? 0 : -1, 0));
                        if (spot != null && !spot.getBlock().equals(feet)) v.teleport(spot.setDirection(v.getLocation().getDirection()));
                        continue;
                    }
                }
                if (!b.getType().isAir() && !b.isLiquid()) clear(v, b);
                if (t.cost() != null) Storage.remove(v.getInventory(), t.cost(), 1);
                b.setBlockData(t.data(), false);
                b.getWorld().playSound(b.getLocation(), b.getBlockData().getSoundGroup().getPlaceSound(), 1f, 1f);
            }
            v.lookAt(b.getLocation().add(0.5, 0.5, 0.5));
            v.swingMainHand();
            done++;
        }
        return done == 0 ? Step.DONE : Step.CONTINUE;
    }

    private void clear(Villager v, Block b) {
        for (ItemStack drop : b.getDrops()) {
            for (ItemStack rest : v.getInventory().addItem(drop).values()) b.getWorld().dropItemNaturally(b.getLocation(), rest);
        }
        b.getWorld().playSound(b.getLocation(), b.getBlockData().getSoundGroup().getBreakSound(), 1f, 1f);
        b.setType(Material.AIR, false);
    }

    private void fetch(Villager v, Worker w) {
        Inventory from = Storage.inv(w.target);
        if (from == null) return;
        brain.animateLid(w.target);
        Site site = currentSite(w);
        Blueprint bp = site == null ? null : plugin.blueprints().get(site.blueprint);
        if (bp == null) return;
        // Current layer first, then what the layers above need, while there is room.
        List<Site.Task> pending = site.pending(bp);
        Map<Material, Integer> need = new LinkedHashMap<>();
        for (Site.Task t : lowestLayer(pending)) if (t.cost() != null) need.merge(t.cost(), 1, Integer::sum);
        for (Site.Task t : pending) if (t.cost() != null) need.merge(t.cost(), 1, Integer::sum);
        for (Map.Entry<Material, Integer> e : need.entrySet()) {
            if (v.getInventory().firstEmpty() == -1 && Storage.count(v.getInventory(), m -> m == e.getKey()) == 0) break;
            int have = Storage.count(v.getInventory(), m -> m == e.getKey());
            int want = Math.min(64, e.getValue()) - have;
            if (want > 0) Storage.move(from, v.getInventory(), m -> m == e.getKey(), want);
        }
        v.getWorld().playSound(v.getLocation(), Sound.ITEM_BUNDLE_INSERT, 0.6f, 1f);
    }
}
