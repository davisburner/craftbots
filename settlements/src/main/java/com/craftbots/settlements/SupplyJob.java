package com.craftbots.settlements;

import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.entity.Villager;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.function.Predicate;

/**
 * Restocking (Phase 5): a worker whose tool broke, or who ran out of seeds or saplings,
 * walks to storage and takes what it needs. Not unlocked by an item; the brain starts it.
 */
public final class SupplyJob implements Job {

    public record Want(String label, Predicate<Material> match, int amount) {}

    private final SettlementsPlugin plugin;
    private final WorkerBrain brain;

    public SupplyJob(SettlementsPlugin plugin, WorkerBrain brain) {
        this.plugin = plugin;
        this.brain = brain;
    }

    @Override public String id() { return "supply"; }
    @Override public String description() { return "fetch supplies from storage"; }
    @Override public String verb() { return "Fetching"; }
    @Override public Tag<Material> toolTag() { return null; }
    @Override public boolean equipped(WorkerBrain brain, Villager v) { return false; }
    @Override public String missing(Villager v, Worker w) { return null; }
    @Override public boolean wantsItem(Worker w, Material m) { return false; }
    @Override public boolean collectsDrops() { return false; }
    @Override public Block findTarget(Villager v, Worker w) { return null; }

    @Override
    public boolean arrive(Villager v, Worker w) {
        return Storage.inv(w.target) != null;
    }

    @Override
    public Step work(Villager v, Worker w, ItemStack hand) {
        Inventory from = Storage.inv(w.target);
        if (from == null) return Step.DONE;
        v.lookAt(w.target.getLocation().add(0.5, 0.5, 0.5));
        brain.animateLid(w.target);
        StringBuilder sb = new StringBuilder();
        for (Want want : w.wants) {
            int moved = Storage.move(from, v.getInventory(), want.match(), want.amount());
            if (moved > 0) sb.append(sb.length() == 0 ? "" : ", ").append(moved).append(' ').append(want.label());
        }
        w.wants = java.util.List.of();
        if (sb.length() > 0) {
            plugin.reporter().report(w, EventReporter.Kind.INFO, "RESTOCKED",
                    "Took " + sb + " from storage at " + Items.xyz(w.target) + ".", w.target.getLocation());
        } else {
            w.nextScan.put(id(), System.currentTimeMillis() + 30_000L);
        }
        return Step.DONE;
    }
}
