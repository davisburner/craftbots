package com.craftbots.settlements;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The containers a worker may take supplies from: its settlement's named storage,
 * its own delivery chest and its pickup chest. Unloaded or broken ones are skipped,
 * and the two halves of a double chest count once.
 */
public final class Storage {

    private Storage() {}

    public static List<Block> sources(Worker w) {
        List<Location> locs = new ArrayList<>();
        Settlement s = SettlementsPlugin.instance().settlements().get(w.settlement);
        if (s != null) {
            locs.addAll(s.storages.values());
            locs.addAll(buildingContainers(s));
        }
        if (w.chest != null) locs.add(w.chest);
        if (w.pickup != null) locs.add(w.pickup);
        return loaded(locs);
    }

    /** Settlement storage only (plus the given extra chests). */
    public static List<Block> settlementSources(Settlement s, Location... extra) {
        List<Location> locs = new ArrayList<>(s.storages.values());
        locs.addAll(buildingContainers(s));
        for (Location l : extra) if (l != null) locs.add(l);
        return loaded(locs);
    }

    /** Chests in the settlement's buildings, except houses (those belong to the residents). */
    public static List<Location> buildingContainers(Settlement s) {
        List<Location> out = new ArrayList<>();
        for (Building b : s.buildings.values()) {
            if (b.type == BuildingType.HOUSE) continue;
            for (Block c : b.containers()) out.add(c.getLocation());
        }
        return out;
    }

    private static List<Block> loaded(List<Location> locs) {
        List<Block> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Location l : locs) {
            if (l == null || l.getWorld() == null) continue;
            if (!l.getWorld().isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4)) continue;
            Block b = l.getBlock();
            if (!(b.getState() instanceof Container c)) continue;
            Location il = c.getInventory().getLocation();
            String key = il == null ? b.toString()
                    : il.getWorld().getName() + ":" + Math.floor(il.getX()) + ":" + Math.floor(il.getY()) + ":" + Math.floor(il.getZ());
            if (seen.add(key)) out.add(b);
        }
        return out;
    }

    public static Inventory inv(Block b) {
        return b.getState() instanceof Container c ? c.getInventory() : null;
    }

    public static Map<Material, Integer> count(List<Block> blocks) {
        Map<Material, Integer> out = new HashMap<>();
        for (Block b : blocks) {
            Inventory inv = inv(b);
            if (inv == null) continue;
            for (ItemStack it : inv.getContents()) {
                if (!Items.isEmpty(it)) out.merge(it.getType(), it.getAmount(), Integer::sum);
            }
        }
        return out;
    }

    public static int count(Inventory inv, Predicate<Material> match) {
        int n = 0;
        for (ItemStack it : inv.getContents()) {
            if (!Items.isEmpty(it) && match.test(it.getType())) n += it.getAmount();
        }
        return n;
    }

    /** The container holding the most items that match, or null. */
    public static Block mostOf(List<Block> blocks, Predicate<Material> match) {
        Block best = null;
        int bestN = 0;
        for (Block b : blocks) {
            Inventory inv = inv(b);
            if (inv == null) continue;
            int n = count(inv, match);
            if (n > bestN) {
                bestN = n;
                best = b;
            }
        }
        return best;
    }

    /** Move up to max matching items from one inventory to another. Returns how many moved. */
    public static int move(Inventory from, Inventory to, Predicate<Material> match, int max) {
        int moved = 0;
        for (int i = 0; i < from.getSize() && moved < max; i++) {
            ItemStack it = from.getItem(i);
            if (Items.isEmpty(it) || !match.test(it.getType())) continue;
            int want = Math.min(it.getAmount(), max - moved);
            ItemStack offer = it.clone();
            offer.setAmount(want);
            int leftover = to.addItem(offer).values().stream().mapToInt(ItemStack::getAmount).sum();
            int done = want - leftover;
            if (done <= 0) break; // target full
            moved += done;
            int remain = it.getAmount() - done;
            if (remain <= 0) from.setItem(i, null);
            else {
                it.setAmount(remain);
                from.setItem(i, it);
            }
            if (leftover > 0) break;
        }
        return moved;
    }

    /** Remove up to n items of one type from an inventory. Returns how many were removed. */
    public static int remove(Inventory inv, Material m, int n) {
        int removed = 0;
        for (int i = 0; i < inv.getSize() && removed < n; i++) {
            ItemStack it = inv.getItem(i);
            if (Items.isEmpty(it) || it.getType() != m) continue;
            int take = Math.min(n - removed, it.getAmount());
            removed += take;
            int remain = it.getAmount() - take;
            if (remain <= 0) inv.setItem(i, null);
            else {
                it.setAmount(remain);
                inv.setItem(i, it);
            }
        }
        return removed;
    }
}
