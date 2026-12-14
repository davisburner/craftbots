package com.craftbots.settlements;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.inventory.FurnaceRecipe;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.ShapelessRecipe;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads the server's own recipes (so it matches the Minecraft version) and plans what a
 * crafter should make next. Plain search, no language model.
 */
public final class Recipes {

    private Recipes() {}

    /** One crafting job: craft {@code output} {@code batches} times; each craft uses perBatch and makes perCraft. */
    public record CraftPlan(Material output, int perCraft, Map<Material, Integer> perBatch, int batches, Material forOrder) {}

    private static final int MAX_DEPTH = 3;
    /** One crafting-table recipe: its slots (each a list of allowed materials) and how many it makes. */
    private record Parsed(List<List<Material>> slots, int amount) {}

    private static final Map<Material, List<Parsed>> CRAFT_CACHE = new HashMap<>();
    private static Map<Material, Material> smeltResult;      // input -> output
    private static Map<Material, List<Material>> smeltInputs; // output -> inputs

    // ------------------------------------------------------------------ crafting

    /** Every crafting-table recipe for an item, as a list of slots, each slot a list of allowed materials. */
    private static List<Parsed> craftingFor(Material m) {
        return CRAFT_CACHE.computeIfAbsent(m, k -> {
            List<Parsed> out = new ArrayList<>();
            for (Recipe r : Bukkit.getRecipesFor(new ItemStack(k))) {
                if (r.getResult().getType() != k) continue;
                List<RecipeChoice> slots = new ArrayList<>();
                if (r instanceof ShapedRecipe sr) {
                    Map<Character, RecipeChoice> map = sr.getChoiceMap();
                    for (String row : sr.getShape()) {
                        for (char c : row.toCharArray()) {
                            RecipeChoice ch = map.get(c);
                            if (ch != null) slots.add(ch);
                        }
                    }
                } else if (r instanceof ShapelessRecipe sl) {
                    slots.addAll(sl.getChoiceList());
                } else {
                    continue;
                }
                List<List<Material>> parsed = new ArrayList<>();
                boolean ok = !slots.isEmpty();
                for (RecipeChoice ch : slots) {
                    if (!(ch instanceof RecipeChoice.MaterialChoice mc)) {
                        ok = false; // exact-item recipes (special components) are skipped
                        break;
                    }
                    List<Material> allowed = new ArrayList<>();
                    for (Material x : mc.getChoices()) {
                        if (x.getCraftingRemainingItem() != null || Items.isTool(x)) continue; // buckets, tools
                        allowed.add(x);
                    }
                    if (allowed.isEmpty()) {
                        ok = false;
                        break;
                    }
                    parsed.add(allowed);
                }
                if (ok) out.add(new Parsed(parsed, Math.max(1, r.getResult().getAmount())));
            }
            return out;
        });
    }

    public static boolean craftable(Material m) {
        return !craftingFor(m).isEmpty();
    }

    /**
     * What to craft next for a settlement's orders, given what is in storage.
     * Ordered items are reserved: the crafter never uses them up below their own order.
     */
    public static CraftPlan planCraft(Map<Material, Integer> orders, Map<Material, Integer> stock) {
        Map<Material, Integer> usable = new HashMap<>();
        stock.forEach((m, n) -> usable.put(m, Math.max(0, n - orders.getOrDefault(m, 0))));
        for (Map.Entry<Material, Integer> o : orders.entrySet()) {
            int have = stock.getOrDefault(o.getKey(), 0);
            int short_ = o.getValue() - have;
            if (short_ <= 0 || !craftable(o.getKey())) continue;
            Set<Material> visited = new HashSet<>();
            CraftPlan p = planFor(o.getKey(), short_, usable, 0, visited, o.getKey());
            if (p != null) return p;
        }
        return null;
    }

    private static CraftPlan planFor(Material item, int needed, Map<Material, Integer> usable, int depth,
                                     Set<Material> visited, Material order) {
        if (!visited.add(item)) return null;
        List<Parsed> recipes = craftingFor(item);
        // 1. A recipe we can make right now.
        for (Parsed recipe : recipes) {
            List<List<Material>> slots = recipe.slots();
            int perCraft = recipe.amount();
            Map<Material, Integer> left = new HashMap<>(usable);
            Map<Material, Integer> perBatch = new LinkedHashMap<>();
            boolean ok = true;
            for (List<Material> allowed : slots) {
                Material best = null;
                int bestN = 0;
                for (Material x : allowed) {
                    int n = left.getOrDefault(x, 0);
                    if (n > bestN) {
                        bestN = n;
                        best = x;
                    }
                }
                if (best == null) {
                    ok = false;
                    break;
                }
                left.merge(best, -1, Integer::sum);
                perBatch.merge(best, 1, Integer::sum);
            }
            if (!ok) continue;
            int batches = (needed + perCraft - 1) / perCraft;
            batches = Math.min(batches, 64 / perCraft);
            for (Map.Entry<Material, Integer> e : perBatch.entrySet()) {
                batches = Math.min(batches, usable.getOrDefault(e.getKey(), 0) / e.getValue());
                batches = Math.min(batches, 64 / e.getValue());
            }
            if (batches >= 1) return new CraftPlan(item, perCraft, perBatch, batches, order);
        }
        // 2. Otherwise make a missing ingredient first (logs -> planks -> sticks -> tools).
        if (depth >= MAX_DEPTH) return null;
        for (Parsed recipe : recipes) {
            int crafts = (needed + recipe.amount() - 1) / recipe.amount();
            // Hand out what storage has slot by slot; whatever slots stay empty are the missing ingredients.
            Map<Material, Integer> left = new HashMap<>(usable);
            Map<List<Material>, Integer> missing = new LinkedHashMap<>();
            for (List<Material> allowed : recipe.slots()) {
                Material got = null;
                for (Material x : allowed) {
                    if (left.getOrDefault(x, 0) > 0) {
                        got = x;
                        break;
                    }
                }
                if (got == null) missing.merge(allowed, 1, Integer::sum);
                else left.merge(got, -1, Integer::sum);
            }
            for (Map.Entry<List<Material>, Integer> e : missing.entrySet()) {
                for (Material x : e.getKey()) {
                    // Make a useful batch of the in-between item (e.g. 16 sticks), not just enough for one craft.
                    CraftPlan sub = planFor(x, Math.max(e.getValue() * crafts, 16), usable, depth + 1, visited, order);
                    if (sub != null) return sub;
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ smelting

    private static void loadSmelting() {
        if (smeltResult != null) return;
        smeltResult = new HashMap<>();
        smeltInputs = new HashMap<>();
        Iterator<Recipe> it = Bukkit.recipeIterator();
        while (it.hasNext()) {
            Recipe r = it.next();
            if (!(r instanceof FurnaceRecipe fr)) continue;
            if (!(fr.getInputChoice() instanceof RecipeChoice.MaterialChoice mc)) continue;
            Material out = fr.getResult().getType();
            for (Material in : mc.getChoices()) {
                smeltResult.putIfAbsent(in, out);
                smeltInputs.computeIfAbsent(out, k -> new ArrayList<>()).add(in);
            }
        }
    }

    public static boolean smeltable(Material m) {
        loadSmelting();
        return smeltResult.containsKey(m);
    }

    public static List<Material> smeltInputsFor(Material out) {
        loadSmelting();
        return smeltInputs.getOrDefault(out, List.of());
    }

    /** Fuels a smelter will use, best first. Logs and planks only when nothing better is there. */
    public static int fuelRank(Material m) {
        if (m == Material.COAL || m == Material.CHARCOAL) return 0;
        if (m == Material.COAL_BLOCK || m == Material.BLAZE_ROD || m == Material.DRIED_KELP_BLOCK) return 1;
        if (Tag.ITEMS_PLANKS.isTagged(m)) return 2;
        if (Tag.ITEMS_LOGS_THAT_BURN.isTagged(m)) return 3;
        return -1;
    }

    /** Clear cached recipes (after /worker reload). */
    public static void clear() {
        CRAFT_CACHE.clear();
        smeltResult = null;
        smeltInputs = null;
    }
}
