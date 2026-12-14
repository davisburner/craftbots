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

    /** Its workstation crafting table, else the nearest one in a workshop, else its delivery chest. */
    private Block station(Worker w) {
        if (w.workstation != null && w.workstation.getBlock().getType() == Material.CRAFTING_TABLE) return w.workstation.getBlock();
        Settlement s = plugin.settlements().get(w.settlement);
        if (s != null) {
            org.bukkit.Location here = org.bukkit.Bukkit.getEntity(w.id) instanceof Villager v ? v.getLocation() : null;
            Block best = null;
            double bestD = Double.MAX_VALUE;
            for (Building b : s.buildings(BuildingType.WORKSHOP)) {
                for (Block t : b.tables()) {
                    double d = here == null || here.getWorld() != t.getWorld() ? 0 : t.getLocation().distanceSquared(here);
                    if (d < bestD) {
                        bestD = d;
                        best = t;
                    }
                }
            }
            if (best != null) return best;
        }
        org.bukkit.Location to = brain.deliveryFor(w);
        return to == null ? null : to.getBlock();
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
            w.craft = null; // couldn't gather even one craft's worth; leftovers get delivered
            if (!w.fetchedFrom.isEmpty()) {
                w.fetchedFrom.clear();
                w.nextScan.put(id(), System.currentTimeMillis() + 30_000L);
                plugin.reporter().report(w, EventReporter.Kind.PROBLEM, "CRAFT_STUCK",
                        "I couldn't carry enough to craft " + Items.pretty(plan.output())
                                + (v.getInventory().firstEmpty() == -1 ? " (my inventory is full)" : "")
                                + ". I'll try again in 30 seconds.", v.getLocation());
                return null;
            }
        }
        if (s.orders.isEmpty()) return null;
        if (v.getInventory().firstEmpty() == -1) {
            plugin.reporter().report(w, EventReporter.Kind.PROBLEM, "CRAFT_STUCK",
                    "My inventory is full, so I can't fetch ingredients.", v.getLocation());
            return null;
        }
        Map<Material, Integer> stock = Storage.count(sources);
        Recipes.CraftPlan plan = Recipes.planCraft(s.orders, stock);
        if (plan == null) {
            java.util.List<String> stuck = new java.util.ArrayList<>();
            for (Map.Entry<Material, Integer> o : s.orders.entrySet()) {
                if (stock.getOrDefault(o.getKey(), 0) < o.getValue() && Recipes.craftable(o.getKey())
                        && Recipes.smeltInputsFor(o.getKey()).isEmpty()) stuck.add(Items.pretty(o.getKey()));
            }
            if (!stuck.isEmpty()) {
                plugin.reporter().report(w, EventReporter.Kind.PROBLEM, "CANT_CRAFT",
                        "Not enough ingredients in storage for: " + String.join(", ", stuck)
                                + ". (Items that have their own order are only used above that amount.)", v.getLocation());
            }
            return null;
        }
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
        // CRAFT: up to 8 crafts per second, so a stack of planks becomes sticks in a few seconds.
        if (++w.progress < 2) return Step.CONTINUE;
        w.progress = 0;
        int n = Math.min(Math.min(8, plan.batches()), canCraft(v, plan));
        if (n < 1) return finish(v, w);
        ItemStack out = Items.markProduct(new ItemStack(plan.output()));
        int maxStack = out.getMaxStackSize();
        int crafted = 0;
        for (int i = 0; i < n; i++) {
            // Stop if the result would not fit (unstackable tools need a free slot each).
            ItemStack probe = out.clone();
            probe.setAmount(plan.perCraft());
            if (!fits(v.getInventory(), probe, maxStack)) {
                if (crafted == 0 && w.actionsThisTrip == 0) w.craftProblem = "my inventory is full";
                break;
            }
            for (Map.Entry<Material, Integer> e : plan.perBatch().entrySet()) {
                Storage.remove(v.getInventory(), e.getKey(), e.getValue());
            }
            v.getInventory().addItem(probe);
            crafted++;
        }
        if (crafted == 0) return finish(v, w);
        v.swingMainHand();
        v.getWorld().playSound(v.getLocation(), Sound.ENTITY_VILLAGER_WORK_TOOLSMITH, 0.6f, 1.0f);
        w.actionsThisTrip += crafted * plan.perCraft();
        w.craft = new Recipes.CraftPlan(plan.output(), plan.perCraft(), plan.perBatch(), plan.batches() - crafted, plan.forOrder());
        if (w.craft.batches() <= 0 || crafted < n) return finish(v, w);
        return Step.CONTINUE;
    }

    /** Would this stack fit in the inventory? */
    private static boolean fits(Inventory inv, ItemStack stack, int maxStack) {
        int room = 0;
        for (ItemStack it : inv.getStorageContents()) {
            if (Items.isEmpty(it)) room += maxStack;
            else if (it.isSimilar(stack)) room += Math.max(0, maxStack - it.getAmount());
            if (room >= stack.getAmount()) return true;
        }
        return false;
    }

    private Step finish(Villager v, Worker w) {
        Recipes.CraftPlan plan = w.craft;
        int made = w.actionsThisTrip;
        w.craft = null;
        w.fetchedFrom.clear();
        if (made == 0) {
            // Nothing got made this trip: wait instead of fetching and returning the same items over and over.
            w.nextScan.put(id(), System.currentTimeMillis() + 30_000L);
            String why = w.craftProblem != null ? w.craftProblem : "I couldn't get all the ingredients";
            plugin.reporter().report(w, EventReporter.Kind.PROBLEM, "CRAFT_STUCK",
                    "I couldn't craft " + (plan == null ? "anything" : Items.pretty(plan.output())) + ": " + why
                            + ". I'll try again in 30 seconds.", v.getLocation());
        }
        w.craftProblem = null;
        if (plan != null && made > 0) {
            String why = plan.forOrder() != plan.output() ? " (toward the order for " + Items.pretty(plan.forOrder()) + ")" : "";
            plugin.reporter().report(w, EventReporter.Kind.INFO, "CRAFTED",
                    "Crafted " + made + " " + Items.pretty(plan.output()) + why + ".", v.getLocation());
        }
        return Step.DONE;
    }
}
