package com.craftbots.settlements;

import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.Furnace;
import org.bukkit.entity.Villager;
import org.bukkit.inventory.FurnaceInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Furnace item (Phase 5): runs the furnace that is its workstation. It brings things to
 * smelt (everything smeltable in its pickup chest, plus inputs for the settlement's orders,
 * like raw iron for an iron ingot order) and fuel, then collects the output and delivers it.
 * The real furnace does the cooking.
 */
public final class SmeltJob implements Job {

    private static final int FETCH = 0, LOAD = 1, TAKE = 2;

    private final SettlementsPlugin plugin;
    private final WorkerBrain brain;

    public SmeltJob(SettlementsPlugin plugin, WorkerBrain brain) {
        this.plugin = plugin;
        this.brain = brain;
    }

    @Override public String id() { return "smelt"; }
    @Override public String description() { return "run a furnace"; }
    @Override public String verb() { return "Smelting"; }
    @Override public Tag<Material> toolTag() { return null; }
    @Override public boolean depositEagerly() { return true; }
    @Override public boolean collectsDrops() { return false; }
    @Override public int idleSeconds() { return 10; }

    @Override
    public boolean equipped(WorkerBrain brain, Villager v) {
        return WorkerBrain.hasItem(v, Material.FURNACE);
    }

    @Override
    public String missing(Villager v, Worker w) {
        if (furnace(w) == null) return "a furnace: set one as its workstation (look at it and type /worker workstation) or put one in a workshop";
        if (w.pickup == null && plugin.settlements().get(w.settlement) == null)
            return "a pickup chest with things to smelt (/worker pickup), or a settlement with orders";
        return null;
    }

    @Override
    public boolean wantsItem(Worker w, Material m) {
        return false;
    }

    @Override
    public int keepFor(Worker w, SettlementsPlugin plugin, Material m) {
        if (m == Material.FURNACE) return 1;
        if (!w.keepTypes.contains(m)) return 0;
        return Recipes.fuelRank(m) >= 0 && m != w.smeltInput ? 16 : Integer.MAX_VALUE;
    }

    /** Its workstation furnace, else one of the furnaces in the settlement's workshops (shared out among smelters). */
    Block furnace(Worker w) {
        if (w.workstation != null && w.workstation.getWorld() != null) {
            Block b = w.workstation.getBlock();
            if (b.getState() instanceof Furnace) return b;
        }
        Settlement s = plugin.settlements().get(w.settlement);
        if (s == null) return null;
        List<Block> all = new java.util.ArrayList<>();
        for (Building b : s.buildings(BuildingType.WORKSHOP)) all.addAll(b.furnaces());
        if (all.isEmpty()) return null;
        List<Worker> smelters = new java.util.ArrayList<>();
        for (Worker o : plugin.registry().all()) {
            if (s.name.equalsIgnoreCase(o.settlement) && o.workstation == null
                    && org.bukkit.Bukkit.getEntity(o.id) instanceof Villager ov && WorkerBrain.hasItem(ov, Material.FURNACE)) smelters.add(o);
        }
        smelters.sort(java.util.Comparator.comparing(o -> o.name));
        int i = Math.max(0, smelters.indexOf(w));
        return all.get(i % all.size());
    }

    private static FurnaceInventory fi(Block b) {
        return b != null && b.getState() instanceof Furnace f ? f.getInventory() : null;
    }

    private Material carriedInput(Villager v, Worker w) {
        if (w.smeltInput != null && Storage.count(v.getInventory(), m -> m == w.smeltInput) > 0) return w.smeltInput;
        return null;
    }

    private Material carriedFuel(Villager v, Worker w) {
        Material best = null;
        int rank = 99;
        for (ItemStack it : v.getInventory().getContents()) {
            if (Items.isEmpty(it) || it.getType() == w.smeltInput || !w.keepTypes.contains(it.getType())) continue;
            int r = Recipes.fuelRank(it.getType());
            if (r >= 0 && r < rank) {
                rank = r;
                best = it.getType();
            }
        }
        return best;
    }

    @Override
    public Block findTarget(Villager v, Worker w) {
        Block f = furnace(w);
        FurnaceInventory fi = fi(f);
        if (fi == null) return null;
        if (!Items.isEmpty(fi.getResult())) {
            w.mode = TAKE;
            return f;
        }
        Material input = carriedInput(v, w);
        Material fuel = carriedFuel(v, w);
        ItemStack smelting = fi.getSmelting();
        boolean fuelEmpty = Items.isEmpty(fi.getFuel());
        if (input != null) {
            boolean slotFree = Items.isEmpty(smelting) || (smelting.getType() == input && smelting.getAmount() < smelting.getMaxStackSize());
            if (!slotFree) return null; // still cooking the last batch
            if (!fuelEmpty || fuel != null) {
                w.mode = LOAD;
                return f;
            }
            // Need fuel first.
            Block src = fuelSource(w, input);
            if (src == null) {
                plugin.reporter().report(w, EventReporter.Kind.PROBLEM, "NO_FUEL",
                        "I have " + Items.pretty(input) + " to smelt but no fuel. Put coal, charcoal, planks or logs in storage.", v.getLocation());
                return null;
            }
            w.mode = FETCH;
            return src;
        }
        if (fuelEmpty && fuel != null && !Items.isEmpty(smelting)) {
            w.mode = LOAD;
            return f;
        }
        if (!Items.isEmpty(smelting)) return null; // busy; come back later
        // Pick something to smelt.
        Material next = null;
        Block src = null;
        if (w.pickup != null) {
            Inventory pin = Storage.inv(w.pickup.getBlock());
            if (pin != null) {
                for (ItemStack it : pin.getContents()) {
                    if (!Items.isEmpty(it) && Recipes.smeltable(it.getType())) {
                        next = it.getType();
                        src = w.pickup.getBlock();
                        break;
                    }
                }
            }
        }
        Settlement s = plugin.settlements().get(w.settlement);
        if (next == null && s != null && !s.orders.isEmpty()) {
            List<Block> sources = Storage.sources(w);
            Map<Material, Integer> stock = Storage.count(sources);
            for (Map.Entry<Material, Integer> o : s.orders.entrySet()) {
                if (stock.getOrDefault(o.getKey(), 0) >= o.getValue()) continue;
                for (Material in : Recipes.smeltInputsFor(o.getKey())) {
                    int spare = stock.getOrDefault(in, 0) - s.orders.getOrDefault(in, 0);
                    if (spare <= 0) continue;
                    Block b = Storage.mostOf(sources, m -> m == in);
                    if (b != null) {
                        next = in;
                        src = b;
                        break;
                    }
                }
                if (next != null) break;
            }
        }
        if (next == null) return null;
        if (w.smeltInput != null) w.keepTypes.remove(w.smeltInput); // keep fuel, forget the old input
        w.smeltInput = next;
        w.keepTypes.add(next);
        w.mode = FETCH;
        return src;
    }

    private Block fuelSource(Worker w, Material input) {
        List<Block> sources = Storage.sources(w);
        for (int rank = 0; rank <= 3; rank++) {
            final int r = rank;
            Block b = Storage.mostOf(sources, m -> m != input && Recipes.fuelRank(m) == r);
            if (b != null) return b;
        }
        return null;
    }

    @Override
    public boolean arrive(Villager v, Worker w) {
        if (w.mode == FETCH) return Storage.inv(w.target) != null;
        return fi(w.target) != null;
    }

    @Override
    public Step work(Villager v, Worker w, ItemStack hand) {
        v.lookAt(w.target.getLocation().add(0.5, 0.5, 0.5));
        switch (w.mode) {
            case FETCH -> fetch(v, w);
            case LOAD -> load(v, w);
            case TAKE -> take(v, w);
            default -> { }
        }
        return Step.DONE;
    }

    private void fetch(Villager v, Worker w) {
        Inventory from = Storage.inv(w.target);
        if (from == null) return;
        brain.animateLid(w.target);
        Material input = w.smeltInput;
        if (input != null && carriedInput(v, w) == null) {
            int max = 64;
            if (w.target.getLocation().equals(w.pickup == null ? null : w.pickup.getBlock().getLocation())) {
                Storage.move(from, v.getInventory(), m -> m == input, max);
            } else {
                // Order input from shared storage: leave what other orders reserve.
                Settlement s = plugin.settlements().get(w.settlement);
                int reserve = s == null ? 0 : s.orders.getOrDefault(input, 0);
                int spare = Math.max(0, Storage.count(Storage.sources(w)).getOrDefault(input, 0) - reserve);
                Storage.move(from, v.getInventory(), m -> m == input, Math.min(max, spare));
            }
        }
        if (carriedFuel(v, w) == null) {
            for (int rank = 0; rank <= 3; rank++) {
                final int r = rank;
                Predicate<Material> isFuel = m -> m != input && Recipes.fuelRank(m) == r;
                int got = Storage.move(from, v.getInventory(), isFuel, 16);
                if (got > 0) {
                    for (ItemStack it : v.getInventory().getContents()) {
                        if (!Items.isEmpty(it) && isFuel.test(it.getType())) w.keepTypes.add(it.getType());
                    }
                    break;
                }
            }
        }
    }

    private void load(Villager v, Worker w) {
        FurnaceInventory fi = fi(w.target);
        if (fi == null) return;
        Inventory mine = v.getInventory();
        Material input = carriedInput(v, w);
        if (input != null) {
            ItemStack cur = fi.getSmelting();
            int room = Items.isEmpty(cur) ? 64 : (cur.getType() == input ? cur.getMaxStackSize() - cur.getAmount() : 0);
            int n = Storage.remove(mine, input, room);
            if (n > 0) fi.setSmelting(new ItemStack(input, (Items.isEmpty(cur) ? 0 : cur.getAmount()) + n));
        }
        Material fuel = carriedFuel(v, w);
        if (fuel != null) {
            ItemStack cur = fi.getFuel();
            if (Items.isEmpty(cur) || cur.getType() == fuel) {
                int room = Items.isEmpty(cur) ? 64 : cur.getMaxStackSize() - cur.getAmount();
                int n = Storage.remove(mine, fuel, Math.min(room, 16));
                if (n > 0) fi.setFuel(new ItemStack(fuel, (Items.isEmpty(cur) ? 0 : cur.getAmount()) + n));
            }
        }
        v.swingMainHand();
        v.getWorld().playSound(w.target.getLocation(), Sound.BLOCK_FURNACE_FIRE_CRACKLE, 0.8f, 1.0f);
    }

    private void take(Villager v, Worker w) {
        FurnaceInventory fi = fi(w.target);
        if (fi == null) return;
        ItemStack out = fi.getResult();
        if (Items.isEmpty(out)) return;
        int before = out.getAmount();
        int leftover = v.getInventory().addItem(out.clone()).values().stream().mapToInt(ItemStack::getAmount).sum();
        if (leftover == 0) fi.setResult(null);
        else {
            out.setAmount(leftover);
            fi.setResult(out);
        }
        int got = before - leftover;
        if (got > 0) {
            plugin.reporter().report(w, EventReporter.Kind.INFO, "SMELTED",
                    "Took " + got + " " + Items.pretty(out.getType()) + " from the furnace.", w.target.getLocation());
        }
    }
}
