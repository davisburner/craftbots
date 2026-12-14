package com.craftbots.settlements;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.Map;

/**
 * Clay Soldiers style equipping. Sneak + right-click a villager:
 *   - holding a tool, saplings, seeds or a chest: hand it over (a tool or chest
 *     also makes the villager a worker if it isn't one yet)
 *   - empty hand: take back the held tool (or, if its hand is empty, the next tool/chest)
 * Without sneaking, villagers trade as normal.
 */
public final class EquipListener implements Listener {

    private final SettlementsPlugin plugin;

    public EquipListener(SettlementsPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteract(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        if (!(event.getRightClicked() instanceof Villager v)) return;
        Player p = event.getPlayer();
        if (!p.isSneaking() || !p.hasPermission("settlements.use")) return;

        ItemStack held = p.getInventory().getItemInMainHand();
        if (Wand.is(held)) return; // the wand has its own handler
        Worker w = plugin.registry().get(v.getUniqueId());

        if (Items.isEmpty(held)) {
            if (w == null) return;
            event.setCancelled(true);
            takeBack(p, v, w);
            return;
        }

        if (!Items.isWorkerItem(held.getType())) {
            if (w != null) {
                event.setCancelled(true);
                p.sendMessage(Component.text("Workers only take tools, saplings, seeds, a chest, a crafting table, a furnace or a brick.", NamedTextColor.RED));
            }
            return;
        }

        event.setCancelled(true);
        give(p, v);
    }

    /**
     * Hand the item in the player's main hand to this villager (hiring it if the item unlocks
     * a job). Used by sneak + right-click and by /worker equip, so bots that can't sneak can do it too.
     */
    public String give(Player p, Villager v) {
        ItemStack held = p.getInventory().getItemInMainHand();
        Worker w = plugin.registry().get(v.getUniqueId());
        if (Items.isEmpty(held) || !Items.isWorkerItem(held.getType())) {
            p.sendMessage(Component.text("Hold a tool, saplings, seeds, a chest, a crafting table, a furnace or a brick.", NamedTextColor.RED));
            return "Hold a tool, saplings, seeds, a chest, a crafting table, a furnace or a brick.";
        }
        boolean unlocksJob = Items.isJobItem(held.getType());
        if (w == null) {
            if (!unlocksJob) {
                p.sendMessage(Component.text("Give it a tool, a chest, a crafting table, a furnace or a brick first to make it a worker.", NamedTextColor.YELLOW));
                return "Give it a tool, a chest, a crafting table, a furnace or a brick first to make it a worker.";
            }
            if (!v.isAdult()) {
                p.sendMessage(Component.text("Baby villagers can't work.", NamedTextColor.RED));
                return "Baby villagers can't work.";
            }
            w = plugin.registry().add(v.getUniqueId(), plugin.registry().nextName(), p.getUniqueId());
            Settlement home = plugin.settlements().at(v.getLocation());
            if (home != null) {
                w.settlement = home.name;
                p.sendMessage(Component.text(w.name + " joined " + home.name + ".", NamedTextColor.GREEN));
            }
            p.sendMessage(Component.text(w.name + " is now a worker. Set it up with /worker chest (and /worker pos1, "
                    + "/worker pos2 for jobs that need an area), then /worker start.", NamedTextColor.YELLOW));
        }

        // Tools go in its hand when that's free, everything else into its 8-slot inventory.
        int given;
        ItemStack hand = v.getEquipment().getItemInMainHand();
        if (Items.isTool(held.getType()) && Items.isEmpty(hand)) {
            ItemStack one = held.clone();
            one.setAmount(1);
            v.getEquipment().setItemInMainHand(one);
            v.getEquipment().setItemInMainHandDropChance(1.0f);
            w.handBackup = one.clone();
            given = 1;
        } else {
            ItemStack offer = held.clone();
            if (Items.isJobItem(held.getType())) offer.setAmount(1);
            int leftover = v.getInventory().addItem(offer).values().stream().mapToInt(ItemStack::getAmount).sum();
            given = offer.getAmount() - leftover;
            if (given == 0) {
                p.sendMessage(Component.text(w.name + "'s inventory is full.", NamedTextColor.RED));
                return w.name + "'s inventory is full.";
            }
        }
        held.setAmount(held.getAmount() - given);
        p.getInventory().setItemInMainHand(held.getAmount() <= 0 ? null : held);
        w.rescan();
        plugin.registry().markDirty();
        plugin.select(p, w);
        plugin.brain().setState(v, w, w.state);
        p.sendMessage(Component.text("Gave " + w.name + " " + given + " " + Items.pretty(held.getType()) + ". "
                + "It can now: " + plugin.describeJobs(v) + ".", NamedTextColor.GREEN));
        return null;
    }

    private void takeBack(Player p, Villager v, Worker w) {
        plugin.select(p, w);
        ItemStack hand = v.getEquipment().getItemInMainHand();
        ItemStack taken = null;
        if (!Items.isEmpty(hand)) {
            taken = hand;
            w.handBackup = null;
            v.getEquipment().setItemInMainHand(null);
        } else {
            Inventory inv = v.getInventory();
            for (int i = 0; i < inv.getSize(); i++) {
                ItemStack it = inv.getItem(i);
                if (!Items.isEmpty(it) && Items.isJobItem(it.getType())) {
                    taken = it;
                    inv.setItem(i, null);
                    break;
                }
            }
        }
        if (taken == null) {
            p.sendMessage(Component.text(w.name + " is selected. It has no tools left (use /worker unequip to take everything).", NamedTextColor.YELLOW));
            return;
        }
        plugin.brain().forgetSkillsFor(w, taken.getType());
        w.craft = null;
        w.keepTypes.clear();
        v.getPathfinder().stopPathfinding();
        w.clearTarget();
        w.job = null;
        w.state = WorkerState.IDLE;
        plugin.registry().markDirty();
        giveOrDrop(p, List.of(taken));
        p.sendMessage(Component.text("You took back the " + Items.pretty(taken.getType()) + ". "
                + w.name + " can now: " + plugin.describeJobs(v) + ".", NamedTextColor.YELLOW));
    }

    @EventHandler
    public void onDeath(EntityDeathEvent event) {
        if (!(event.getEntity() instanceof Villager v)) return;
        Worker w = plugin.registry().get(v.getUniqueId());
        if (w == null) return;
        for (ItemStack it : v.getInventory().getContents()) {
            if (!Items.isEmpty(it)) event.getDrops().add(it.clone());
        }
        v.getInventory().clear();
        plugin.reporter().report(w, EventReporter.Kind.PROBLEM, "DIED",
                w.name + " died. Its items dropped where it fell.", v.getLocation());
        plugin.registry().remove(w.id);
    }

    static void giveOrDrop(Player p, List<ItemStack> items) {
        for (ItemStack item : items) {
            Map<Integer, ItemStack> rest = p.getInventory().addItem(item);
            for (ItemStack r : rest.values()) p.getWorld().dropItemNaturally(p.getLocation(), r);
        }
    }
}
