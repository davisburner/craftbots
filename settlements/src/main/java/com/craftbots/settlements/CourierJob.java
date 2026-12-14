package com.craftbots.settlements;

import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.entity.Villager;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.Map;

/**
 * Chest (or barrel) item: carry everything from a pickup container (/worker pickup)
 * to the delivery chest (/worker chest). Needs no work area.
 */
public final class CourierJob implements Job {

    private final SettlementsPlugin plugin;
    private final WorkerBrain brain;

    public CourierJob(SettlementsPlugin plugin, WorkerBrain brain) {
        this.plugin = plugin;
        this.brain = brain;
    }

    @Override public String id() { return "haul"; }
    @Override public String description() { return "carry items between chests"; }
    @Override public String verb() { return "Loading"; }
    @Override public Tag<Material> toolTag() { return null; }
    @Override public boolean depositEagerly() { return true; }
    @Override public boolean collectsDrops() { return false; }
    @Override public int idleSeconds() { return 10; }

    @Override
    public boolean equipped(WorkerBrain brain, Villager v) {
        return WorkerBrain.hasItem(v, Material.CHEST, Material.BARREL);
    }

    /** Without a pickup chest: the chests of the settlement's lumberyards and farms (Phase 7). */
    private java.util.List<Block> workplaceChests(Worker w) {
        java.util.List<Block> out = new java.util.ArrayList<>();
        Settlement s = plugin.settlements().get(w.settlement);
        if (s == null || s.buildings(BuildingType.WAREHOUSE).isEmpty()) return out;
        for (Building b : s.buildings.values()) {
            if (b.type == BuildingType.LUMBERYARD || b.type == BuildingType.FARM) out.addAll(b.containers());
        }
        return out;
    }

    private static boolean hasGoods(Block b) {
        if (!(b.getState() instanceof Container c)) return false;
        for (ItemStack it : c.getInventory().getContents()) {
            if (!Items.isEmpty(it) && !Items.isTool(it.getType())) return true;
        }
        return false;
    }

    @Override
    public String missing(Villager v, Worker w) {
        if (w.pickup == null) {
            if (!workplaceChests(w).isEmpty()) return null;
            return "a pickup chest (/worker pickup), or a warehouse plus a lumberyard or farm with chests";
        }
        if (w.chest != null && w.pickup.getBlock().equals(w.chest.getBlock())) return "a pickup chest that isn't its delivery chest";
        return null;
    }

    @Override
    public boolean wantsItem(Worker w, Material m) {
        return false;
    }

    @Override
    public int keepAmount(SettlementsPlugin plugin, Material m) {
        return m == Material.CHEST || m == Material.BARREL ? 1 : 0;
    }

    @Override
    public Block findTarget(Villager v, Worker w) {
        if (w.pickup == null) {
            if (v.getInventory().firstEmpty() == -1) return null;
            Block best = null;
            double bestD = Double.MAX_VALUE;
            for (Block c : workplaceChests(w)) {
                if (!hasGoods(c)) continue;
                double d = c.getLocation().distanceSquared(v.getLocation());
                if (d < bestD) {
                    bestD = d;
                    best = c;
                }
            }
            return best;
        }
        Block b = w.pickup.getBlock();
        if (!(b.getState() instanceof Container c)) return null;
        boolean any = false;
        for (ItemStack it : c.getInventory().getContents()) {
            if (!Items.isEmpty(it) && !Items.isTool(it.getType())) {
                any = true;
                break;
            }
        }
        if (!any) return null;
        if (v.getInventory().firstEmpty() == -1) return null;
        return b;
    }

    @Override
    public boolean arrive(Villager v, Worker w) {
        return w.target.getState() instanceof Container;
    }

    @Override
    public Step work(Villager v, Worker w, ItemStack hand) {
        if (!(w.target.getState() instanceof Container c)) return Step.DONE;
        v.lookAt(w.target.getLocation().add(0.5, 0.5, 0.5));
        brain.animateLid(w.target);
        Inventory from = c.getInventory();
        Inventory mine = v.getInventory();
        int taken = 0;
        for (int i = 0; i < from.getSize(); i++) {
            ItemStack it = from.getItem(i);
            if (Items.isEmpty(it) || Items.isTool(it.getType())) continue; // tools would change its jobs
            Map<Integer, ItemStack> left = mine.addItem(it.clone());
            int leftover = left.values().stream().mapToInt(ItemStack::getAmount).sum();
            taken += it.getAmount() - leftover;
            if (leftover == 0) {
                from.setItem(i, null);
            } else {
                it.setAmount(leftover);
                from.setItem(i, it);
                break; // we're full
            }
        }
        if (taken > 0) {
            plugin.reporter().report(w, EventReporter.Kind.INFO, "PICKED_UP",
                    "Picked up " + taken + " items from " + Items.xyz(w.target) + ".", w.target.getLocation());
        }
        return Step.DONE;
    }
}
