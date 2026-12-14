package com.craftbots.settlements;

import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;

import java.util.Map;

/** Item helpers shared by all jobs. */
public final class Items {

    private Items() {}

    /** Seed item -> crop block it plants. */
    public static final Map<Material, Material> SEED_TO_CROP = Map.of(
            Material.WHEAT_SEEDS, Material.WHEAT,
            Material.CARROT, Material.CARROTS,
            Material.POTATO, Material.POTATOES,
            Material.BEETROOT_SEEDS, Material.BEETROOTS);

    /** Crop block -> seed item that replants it. */
    public static final Map<Material, Material> CROP_TO_SEED = Map.of(
            Material.WHEAT, Material.WHEAT_SEEDS,
            Material.CARROTS, Material.CARROT,
            Material.POTATOES, Material.POTATO,
            Material.BEETROOTS, Material.BEETROOT_SEEDS);

    public static boolean isEmpty(ItemStack it) {
        return it == null || it.isEmpty();
    }

    /** True for a usable tool of this kind. Items a crafter made for storage don't count. */
    public static boolean is(ItemStack it, Tag<Material> tag) {
        return !isEmpty(it) && tag.isTagged(it.getType()) && !isProduct(it);
    }

    // ---- products: things a crafter or smelter made, on their way to storage ----

    private static final org.bukkit.NamespacedKey PRODUCT = new org.bukkit.NamespacedKey("settlements", "product");

    public static ItemStack markProduct(ItemStack it) {
        it.editMeta(m -> m.getPersistentDataContainer().set(PRODUCT, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1));
        return it;
    }

    public static boolean isProduct(ItemStack it) {
        return !isEmpty(it) && it.hasItemMeta()
                && it.getItemMeta().getPersistentDataContainer().has(PRODUCT, org.bukkit.persistence.PersistentDataType.BYTE);
    }

    /** The same item without the product mark, so it stacks with normal ones in a chest. */
    public static ItemStack unmark(ItemStack it) {
        ItemStack c = it.clone();
        if (isProduct(c)) c.editMeta(m -> m.getPersistentDataContainer().remove(PRODUCT));
        return c;
    }

    public static boolean isTool(Material m) {
        return Tag.ITEMS_AXES.isTagged(m) || Tag.ITEMS_HOES.isTagged(m) || Tag.ITEMS_PICKAXES.isTagged(m)
                || Tag.ITEMS_SHOVELS.isTagged(m) || Tag.ITEMS_SWORDS.isTagged(m);
    }

    public static boolean isSeed(Material m) {
        return SEED_TO_CROP.containsKey(m);
    }

    /** Items a player may hand to a worker. Anything else is refused. */
    public static boolean isWorkerItem(Material m) {
        return isJobItem(m) || Tag.ITEMS_SAPLINGS.isTagged(m) || isSeed(m);
    }

    /** Items that unlock a job: tools, a chest or barrel (courier), a crafting table, a furnace. */
    public static boolean isJobItem(Material m) {
        return isTool(m) || m == Material.CHEST || m == Material.BARREL || m == Material.CRAFTING_TABLE || m == Material.FURNACE
                || m == Material.BRICK;
    }

    /** Tool tier speed, used for how long an action takes. Tuning numbers. */
    public static int tierSpeed(Material tool) {
        String n = tool.name();
        if (n.startsWith("WOODEN_")) return 2;
        if (n.startsWith("STONE_")) return 4;
        if (n.startsWith("IRON_")) return 6;
        if (n.startsWith("DIAMOND_")) return 8;
        if (n.startsWith("NETHERITE_")) return 9;
        if (n.startsWith("GOLDEN_")) return 12;
        return 4;
    }

    public static String pretty(Material m) {
        return m.name().toLowerCase().replace('_', ' ');
    }

    public static String xyz(Block b) {
        return b.getX() + " " + b.getY() + " " + b.getZ();
    }
}
