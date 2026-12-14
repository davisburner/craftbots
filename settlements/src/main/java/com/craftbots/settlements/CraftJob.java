package com.craftbots.settlements;

import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.entity.Villager;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.Map;

/**
 * Crafting table item (Phase 5): makes what the settlement has orders for, out of what is
 * in storage. It fetches the ingredients, crafts at its workstation crafting table (or at
 * its delivery chest if it has none), and delivers the result. Missing ingredients are
 * crafted first, so logs become planks, planks become sticks, and so on.
 */
public final class CraftJob implements Job {

    private static final int FETCH = 0, CRAFT = 1;

    private final SettlementsPlugin plugin;
    private final WorkerBrain brain;

    public CraftJob(SettlementsPlugin plugin, WorkerBrain brain) {
        this.plugin = plugin;
        this.brain = brain;
    }

    @Override public String id() { return "craft"; }
    @Override public String description() { return "craft the settlement's orders"; }
    @Override public String verb() { return "Crafting"; }
    @Override public Tag<Material> toolTag() { return null; }
    @Override public boolean depositEagerly() { return true; }
    @Override public boolean collectsDrops() { return false; }
    @Override public int idleSeconds() { return 15; }
    @Override public double reach() { return 2.5; }

    @Override
    public boolean equipped(WorkerBrain brain, Villager v) {
        return WorkerBrain.hasItem(v, Material.CRAFTING_TABLE);
    }

    @Override
    public String missing(Villager v, Worker w) {
        if (plugin.settlements().get(w.settlement) == null) return "to belong to a settlement (/worker join), whose orders it crafts";
        return null;
    }

    @Override
    public boolean wantsItem(Worker w, Material m) {
        return false;
    }

    @Override
    public int keepFor(Worker w, SettlementsPlugin plugin, Material m) {
        if (m == Material.CRAFTING_TABLE) return 1;
        if (w.craft != null && w.craft.perBatch().containsKey(m)) return Integer.MAX_VALUE;
        return 0;
    }

    private static Block station(Worker w) {
        if (w.workstation != null && w.workstation.getBlock().getType() == Material.CRAFTING_TABLE) return w.workstation.getBlock();
        return w.chest == null ? null : w.chest.getBlock();
    }

    private static int canCraft(Villager v, Recipes.CraftPlan plan) {
        int n = Integer.MAX_VALUE;
        for (Map.Entry<Material, Integer> e : plan.perBatch().entrySet()) {
            n = Math.min(n, Storage.count(v.getInventory(), m -> m == e.getKey()) / e.getValue());
        }
        return n == Integer.MAX_VALUE ? 0 : n;
    }

    @Override
    public Block findTarget(Villager v, Worker w) {
        Settlement s = plugin.settlements().get(w.settlement);
        if (s == null || station(w) == null) return null;
        List<Block> sources = Storage.sources(w);
        if (w.craft != null) {
            Recipes.CraftPlan plan = w.craft;
            int have = canCraft(v, plan);
            if (have >= plan.batches()) {
                w.mode = CRAFT;
                w.actionsThisTrip = 0;
                return station(w);
            }
            Block more = null;
            for (Block b : sources) {
                if (w.fetchedFrom.contains(b)) continue;
                Inventory inv = Storage.inv(b);
                if (inv != null && Storage.count(inv, m -> plan.perBatch().containsKey(m)) > 0) {
                    more = b;
                    break;
                }
            }
            if (more != null) {
                w.mode = FETCH;
                return more;
            }
            if (have >= 1) {
                w.craft = new Recipes.CraftPlan(plan.output(), plan.perCraft(), plan.perBatch(), have, plan.forOrder());
                w.mode = CRAFT;
                w.actionsThisTrip = 0;
                return station(w);
            }
            w.craft = null; // ingredients vanished; leftovers get delivered
        }
        if (s.orders.isEmpty()) return null;
        Recipes.CraftPlan plan = Recipes.planCraft(s.orders, Storage.count(sources));
        if (plan == null) return null;
        w.craft = plan;
        w.fetchedFrom.clear();
        Block from = Storage.mostOf(sources, m -> plan.perBatch().containsKey(m));
        if (from == null) {
            w.craft = null;
            return null;
        }
        w.mode = FETCH;
        return from;
    }

    @Override
    public boolean arrive(Villager v, Worker w) {
        if (w.craft == null) return false;
        if (w.mode == FETCH) return Storage.inv(w.target) != null;
        return true;
    }

    @Override
    public Step work(Villager v, Worker w, ItemStack hand) {
        Recipes.CraftPlan plan = w.craft;
        if (plan == null) return Step.DONE;
        v.lookAt(w.target.getLocation().add(0.5, 0.5, 0.5));
        if (w.mode == FETCH) {
            Inventory from = Storage.inv(w.target);
            if (from != null) {
                brain.animateLid(w.target);
                for (Map.Entry<Material, Integer> e : plan.perBatch().entrySet()) {
                    int need = e.getValue() * plan.batches() - Storage.count(v.getInventory(), m -> m == e.getKey());
                    if (need > 0) Storage.move(from, v.getInventory(), m -> m == e.getKey(), need);
                }
            }
            w.fetchedFrom.add(w.target);
            return Step.DONE;
        }
        // CRAFT: one craft per second.
        if (++w.progress < 2) return Step.CONTINUE;
        w.progress = 0;
        if (canCraft(v, plan) < 1 || plan.batches() < 1) return finish(v, w);
        for (Map.Entry<Material, Integer> e : plan.perBatch().entrySet()) {
            Storage.remove(v.getInventory(), e.getKey(), e.getValue());
        }
        for (ItemStack rest : v.getInventory().addItem(new ItemStack(plan.output(), plan.perCraft())).values()) {
            v.getWorld().dropItem(v.getLocation(), rest);
        }
        v.swingMainHand();
        v.getWorld().playSound(v.getLocation(), Sound.ENTITY_VILLAGER_WORK_TOOLSMITH, 0.6f, 1.0f);
        w.actionsThisTrip += plan.perCraft();
        w.craft = new Recipes.CraftPlan(plan.output(), plan.perCraft(), plan.perBatch(), plan.batches() - 1, plan.forOrder());
        if (w.craft.batches() <= 0) return finish(v, w);
        return Step.CONTINUE;
    }

    private Step finish(Villager v, Worker w) {
        Recipes.CraftPlan plan = w.craft;
        int made = w.actionsThisTrip;
        w.craft = null;
        w.fetchedFrom.clear();
        if (plan != null && made > 0) {
            String why = plan.forOrder() != plan.output() ? " (toward the order for " + Items.pretty(plan.forOrder()) + ")" : "";
            plugin.reporter().report(w, EventReporter.Kind.INFO, "CRAFTED",
                    "Crafted " + made + " " + Items.pretty(plan.output()) + why + ".", v.getLocation());
        }
        return Step.DONE;
    }
}
