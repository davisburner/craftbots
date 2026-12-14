package com.craftbots.settlements;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.List;

/** The Settlement Wand item: a named blaze rod with a hidden tag. */
public final class Wand {

    private Wand() {}

    private static NamespacedKey key() {
        return new NamespacedKey(SettlementsPlugin.instance(), "wand");
    }

    public static ItemStack create() {
        ItemStack it = new ItemStack(Material.BLAZE_ROD);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(Component.text("Settlement Wand", NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(
                line("Right-click a villager: select / hire it"),
                line("Left-click a block: corner 1"),
                line("Right-click a block: corner 2"),
                line("Right-click a chest: chest options"),
                line("Right-click a bed: worker's home"),
                line("Sneak + right-click: menu")));
        meta.setEnchantmentGlintOverride(true);
        meta.getPersistentDataContainer().set(key(), PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(meta);
        return it;
    }

    public static boolean is(ItemStack it) {
        return it != null && it.getType() == Material.BLAZE_ROD && it.hasItemMeta()
                && it.getItemMeta().getPersistentDataContainer().has(key(), PersistentDataType.BYTE);
    }

    private static Component line(String s) {
        return Component.text(s, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false);
    }
}
