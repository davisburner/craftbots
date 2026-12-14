package com.craftbots.settlements;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * The Settlement Wand. Clicks in the world do the common things directly; sneak +
 * right-click opens menus for the rest. Menu buttons run the same /worker and /settle
 * commands you could type, so behaviour and messages are identical.
 */
public final class WandListener implements Listener {

    private final SettlementsPlugin plugin;
    /** Players who are about to type a name in chat. */
    private final Map<UUID, Consumer<String>> prompts = new HashMap<>();
    /** Players whose next right-click on a block sets the selected worker's workstation. */
    private final Map<UUID, Boolean> pickingWorkstation = new HashMap<>();

    public WandListener(SettlementsPlugin plugin) {
        this.plugin = plugin;
        // Show the corner selection and the selected worker to players holding the wand.
        Bukkit.getScheduler().runTaskTimer(plugin, this::drawSelections, 20L, 10L);
    }

    private static boolean holdingWand(Player p) {
        return Wand.is(p.getInventory().getItemInMainHand());
    }

    // ------------------------------------------------------------------ world clicks

    @EventHandler(priority = EventPriority.LOWEST)
    public void onEntity(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || !holdingWand(event.getPlayer())) return;
        if (!(event.getRightClicked() instanceof Villager v)) return;
        event.setCancelled(true);
        Player p = event.getPlayer();
        Worker w = plugin.registry().get(v.getUniqueId());
        if (w == null) {
            if (!v.isAdult()) {
                p.sendMessage(Component.text("Baby villagers can't work.", NamedTextColor.RED));
                return;
            }
            p.performCommand("worker create"); // looks at this villager, joins the settlement it's in
            w = plugin.registry().get(v.getUniqueId());
            if (w == null) return;
        }
        plugin.select(p, w);
        if (p.isSneaking()) workerMenu(p, w);
        else p.sendMessage(Component.text("Selected " + w.name + " (" + w.state.label + "). Sneak + right-click for its menu.", NamedTextColor.GREEN));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || !holdingWand(event.getPlayer())) return;
        Player p = event.getPlayer();
        Action a = event.getAction();
        Block b = event.getClickedBlock();
        event.setCancelled(true);

        if (a == Action.LEFT_CLICK_BLOCK && b != null) {
            corner(p, true, b);
            return;
        }
        if (a == Action.RIGHT_CLICK_AIR || a == Action.RIGHT_CLICK_BLOCK) {
            if (p.isSneaking()) {
                Worker w = plugin.selected(p);
                if (w != null) workerMenu(p, w);
                else mainMenu(p);
                return;
            }
            if (b == null) return;
            if (pickingWorkstation.remove(p.getUniqueId()) != null) {
                p.performCommand("worker workstation");
                return;
            }
            if (b.getState() instanceof Container) {
                chestMenu(p, b);
                return;
            }
            if (Tag.BEDS.isTagged(b.getType())) {
                if (plugin.selected(p) == null) {
                    p.sendMessage(Component.text("Select a worker first (right-click it with the wand).", NamedTextColor.RED));
                } else {
                    p.performCommand("worker home");
                }
                return;
            }
            corner(p, false, b);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (holdingWand(event.getPlayer())) event.setCancelled(true); // left-click marks a corner, never breaks
    }

    private void corner(Player p, boolean first, Block b) {
        plugin.setSelection(p, first, b.getLocation());
        Location[] sel = plugin.selection(p);
        String msg = (first ? "Corner 1" : "Corner 2") + " at " + Items.xyz(b) + ".";
        if (sel[0] != null && sel[1] != null && sel[0].getWorld().equals(sel[1].getWorld())) {
            int dx = Math.abs(sel[0].getBlockX() - sel[1].getBlockX()) + 1;
            int dz = Math.abs(sel[0].getBlockZ() - sel[1].getBlockZ()) + 1;
            msg += " Selection: " + dx + " x " + dz + ". Sneak + right-click to make it a zone.";
        }
        p.sendMessage(Component.text(msg, NamedTextColor.GREEN));
    }

    // ------------------------------------------------------------------ menus

    private void mainMenu(Player p) {
        Menu m = new Menu("Settlement Wand", 3);
        m.set(4, Menu.icon(Material.BOOK, "How to use the wand",
                "Right-click a villager: select or hire it",
                "Left / right-click blocks: corners 1 and 2",
                "Right-click a chest: chest options",
                "Right-click a bed: selected worker's home",
                "Sneak + right-click: this menu"), null);
        m.set(10, Menu.icon(Material.VILLAGER_SPAWN_EGG, "Workers", "Pick a worker to manage"), this::workerList);
        m.set(11, Menu.icon(Material.BELL, "Settlements", "Info about each settlement"), this::settlementInfoList);
        m.set(12, Menu.icon(Material.OAK_SIGN, "Found a settlement here", "Centered where you stand", "You'll type its name in chat"),
                pl -> prompt(pl, "the new settlement's name", name -> pl.performCommand("settle create " + name)));
        m.set(13, Menu.icon(Material.MAP, "Make a zone from my corners", "Pick the type, then type a name"), this::zoneTypeMenu);
        m.set(14, Menu.icon(Material.CHEST, "Settlement stock", "Everything in storage, added up"), pl -> {
            pl.closeInventory();
            pl.performCommand("settle stock");
        });
        m.set(16, Menu.icon(Material.STRUCTURE_VOID, "Clear my corners"), pl -> {
            plugin.setSelection(pl, true, null);
            plugin.setSelection(pl, false, null);
            pl.closeInventory();
            pl.sendMessage(Component.text("Corners cleared.", NamedTextColor.YELLOW));
        });
        Worker w = plugin.selected(p);
        if (w != null) m.set(22, Menu.icon(Material.EMERALD, "Back to " + w.name), pl -> workerMenu(pl, w));
        m.open(p);
    }

    private void workerMenu(Player p, Worker w) {
        Menu m = new Menu(w.name + " - " + w.state.label, 3);
        Entity e = Bukkit.getEntity(w.id);
        String can = e instanceof Villager v ? plugin.describeJobs(v) : "not loaded";
        m.set(4, Menu.icon(Material.NAME_TAG, w.name, "State: " + w.state.label + (w.enabled ? "" : " (stopped)"),
                "Can: " + can,
                "Settlement: " + (w.settlement == null ? "none" : w.settlement),
                "Zones: " + (w.zones.isEmpty() ? "none" : String.join(", ", w.zones)),
                "Delivers to: " + (w.chest == null ? "not set" : Items.xyz(w.chest.getBlock())),
                "Last report: " + (w.lastReport.isEmpty() ? "-" : w.lastReport)), null);
        if (w.enabled) {
            m.set(10, Menu.icon(Material.RED_DYE, "Stop work"), pl -> run(pl, "worker stop", () -> workerMenu(pl, w)));
        } else {
            m.set(10, Menu.icon(Material.LIME_DYE, "Start work"), pl -> run(pl, "worker start", () -> workerMenu(pl, w)));
        }
        m.set(11, Menu.icon(Material.FILLED_MAP, "Zones", "Pick which zones it works in"), pl -> zoneMenu(pl, w));
        m.set(12, Menu.icon(Material.BELL, "Settlement", "Join a settlement"), pl -> joinMenu(pl, w));
        m.set(13, Menu.icon(Material.CHEST, "Delivery chest", "Pick a storage chest, or", "right-click any chest with the wand"),
                pl -> storageMenu(pl, w, false));
        m.set(14, Menu.icon(Material.HOPPER, "Pickup chest (couriers)", "Pick a storage chest, or", "right-click any chest with the wand"),
                pl -> storageMenu(pl, w, true));
        m.set(15, Menu.icon(Material.CRAFTING_TABLE, "Workstation", "Then right-click the block", "it should wait at"), pl -> {
            pickingWorkstation.put(pl.getUniqueId(), true);
            pl.closeInventory();
            pl.sendMessage(Component.text("Right-click the block " + w.name + " should wait at.", NamedTextColor.YELLOW));
        });
        m.set(16, Menu.icon(Material.COMPASS, "Use my corners as its own area", "For jobs without a zone"),
                pl -> run(pl, "worker area", () -> workerMenu(pl, w)));
        m.set(19, Menu.icon(Material.WRITABLE_BOOK, "Full status in chat"), pl -> {
            pl.closeInventory();
            pl.performCommand("worker status");
        });
        m.set(21, Menu.icon(Material.SHEARS, "Take back all its items"), pl -> run(pl, "worker unequip", () -> workerMenu(pl, w)));
        m.set(23, Menu.icon(Material.BARRIER, "Fire this worker", "Makes it a normal villager", "and gives you its items"), pl -> confirm(pl,
                "Fire " + w.name + "?", () -> {
                    pl.closeInventory();
                    pl.performCommand("worker remove");
                }, () -> workerMenu(pl, w)));
        m.set(26, Menu.icon(Material.OAK_DOOR, "Main menu"), this::mainMenu);
        m.open(p);
    }

    private void workerList(Player p) {
        Menu m = new Menu("Workers", 6);
        int slot = 0;
        for (Worker w : plugin.registry().all()) {
            if (slot >= 53) break;
            m.set(slot++, Menu.icon(Material.VILLAGER_SPAWN_EGG, w.name, "State: " + w.state.label + (w.enabled ? "" : " (stopped)"),
                    "Settlement: " + (w.settlement == null ? "none" : w.settlement), "Click to select"), pl -> {
                plugin.select(pl, w);
                workerMenu(pl, w);
            });
        }
        m.set(53, Menu.icon(Material.OAK_DOOR, "Back"), this::mainMenu);
        m.open(p);
    }

    private void zoneMenu(Player p, Worker w) {
        Settlement s = plugin.settlements().get(w.settlement);
        if (s == null) {
            p.sendMessage(Component.text(w.name + " isn't in a settlement yet. Pick one under Settlement first.", NamedTextColor.RED));
            joinMenu(p, w);
            return;
        }
        Menu m = new Menu(w.name + " - zones in " + s.name, 6);
        int slot = 0;
        for (Settlement.Zone z : s.zones.values()) {
            if (slot >= 45) break;
            boolean has = w.zones.stream().anyMatch(n -> n.equalsIgnoreCase(z.name()));
            m.set(slot++, Menu.icon(zoneIcon(z.type()), z.name() + " (" + z.type().name().toLowerCase() + ")", has,
                    z.area().describe(), has ? "Assigned - click to remove" : "Click to assign"),
                    pl -> run(pl, "worker " + (has ? "unassign " : "assign ") + z.name(), () -> zoneMenu(pl, w)));
        }
        if (s.zones.isEmpty()) m.set(22, Menu.icon(Material.PAPER, "No zones yet", "Mark corners with the wand, then", "Main menu > Make a zone"), null);
        m.set(49, Menu.icon(Material.MAP, "New zone from my corners"), this::zoneTypeMenu);
        m.set(53, Menu.icon(Material.OAK_DOOR, "Back"), pl -> workerMenu(pl, w));
        m.open(p);
    }

    private void joinMenu(Player p, Worker w) {
        Menu m = new Menu(w.name + " - settlement", 3);
        int slot = 0;
        for (Settlement s : plugin.settlements().all()) {
            if (slot >= 18) break;
            boolean in = s.name.equalsIgnoreCase(w.settlement);
            m.set(slot++, Menu.icon(Material.BELL, s.name, in, s.describe(), in ? "Current settlement" : "Click to join"),
                    pl -> run(pl, "worker join " + s.name, () -> workerMenu(pl, w)));
        }
        if (plugin.settlements().all().isEmpty()) {
            m.set(13, Menu.icon(Material.OAK_SIGN, "No settlements yet", "Main menu > Found a settlement here"), null);
        }
        m.set(26, Menu.icon(Material.OAK_DOOR, "Back"), pl -> workerMenu(pl, w));
        m.open(p);
    }

    private void storageMenu(Player p, Worker w, boolean pickup) {
        Settlement s = plugin.settlements().get(w.settlement);
        Menu m = new Menu(w.name + " - " + (pickup ? "pickup" : "delivery") + " chest", 3);
        int slot = 0;
        if (s != null) {
            for (Map.Entry<String, Location> e : s.storages.entrySet()) {
                if (slot >= 18) break;
                Location cur = pickup ? w.pickup : w.chest;
                boolean is = cur != null && cur.getBlock().equals(e.getValue().getBlock());
                String name = e.getKey();
                m.set(slot++, Menu.icon(pickup ? Material.HOPPER : Material.CHEST, name, is, Items.xyz(e.getValue().getBlock()),
                        is ? "Current" : "Click to use"),
                        pl -> run(pl, "worker " + (pickup ? "pickup " : "chest ") + name, () -> workerMenu(pl, w)));
            }
        }
        if (slot == 0) m.set(13, Menu.icon(Material.PAPER, "No named storage", "Right-click any chest with the wand", "to set it or register it as storage"), null);
        m.set(26, Menu.icon(Material.OAK_DOOR, "Back"), pl -> workerMenu(pl, w));
        m.open(p);
    }

    private void chestMenu(Player p, Block b) {
        Worker w = plugin.selected(p);
        Settlement s = plugin.settlements().at(b.getLocation());
        String storageName = s == null ? null : s.storageName(b.getLocation());
        Menu m = new Menu(Items.pretty(b.getType()) + " at " + Items.xyz(b), 3);
        if (w != null) {
            m.set(11, Menu.icon(Material.CHEST, "Delivery chest for " + w.name), pl -> {
                setChest(pl, w, b, false);
                pl.closeInventory();
            });
            m.set(13, Menu.icon(Material.HOPPER, "Pickup chest for " + w.name, "Only used by couriers"), pl -> {
                setChest(pl, w, b, true);
                pl.closeInventory();
            });
        } else {
            m.set(12, Menu.icon(Material.PAPER, "No worker selected", "Right-click a worker with the wand first"), null);
        }
        if (s == null) {
            m.set(15, Menu.icon(Material.BARRIER, "Not inside a settlement", "Can't register it as storage"), null);
        } else if (storageName != null) {
            m.set(15, Menu.icon(Material.ENDER_CHEST, "Storage \"" + storageName + "\" of " + s.name, true, "Already registered"), null);
        } else {
            m.set(15, Menu.icon(Material.ENDER_CHEST, "Register as storage of " + s.name, "You'll type its name in chat"),
                    pl -> prompt(pl, "a name for this storage", name -> plugin.settleCommand().registerStorage(pl, b, name)));
        }
        m.open(p);
    }

    private void zoneTypeMenu(Player p) {
        Location[] sel = plugin.selection(p);
        if (sel[0] == null || sel[1] == null) {
            p.closeInventory();
            p.sendMessage(Component.text("Mark two corners first: left-click one corner block, right-click the opposite one.", NamedTextColor.RED));
            return;
        }
        Menu m = new Menu("What kind of zone?", 3);
        int slot = 10;
        for (ZoneType t : ZoneType.values()) {
            String n = t.name().toLowerCase();
            m.set(slot, Menu.icon(zoneIcon(t), n, zoneHelp(t)),
                    pl -> prompt(pl, "a name for the " + n + " zone", name -> pl.performCommand("settle zone " + name + " " + n)));
            slot += 2;
        }
        m.set(26, Menu.icon(Material.OAK_DOOR, "Back"), this::mainMenu);
        m.open(p);
    }

    private void settlementInfoList(Player p) {
        Menu m = new Menu("Settlements", 3);
        int slot = 0;
        for (Settlement s : plugin.settlements().all()) {
            if (slot >= 18) break;
            m.set(slot++, Menu.icon(Material.BELL, s.name, s.describe(), s.zones.size() + " zone(s), " + s.storages.size() + " storage",
                    "Click for details in chat"), pl -> {
                pl.closeInventory();
                pl.performCommand("settle info " + s.name);
            });
        }
        if (slot == 0) m.set(13, Menu.icon(Material.PAPER, "No settlements yet"), null);
        m.set(26, Menu.icon(Material.OAK_DOOR, "Back"), this::mainMenu);
        m.open(p);
    }

    private void confirm(Player p, String question, Runnable yes, Runnable no) {
        Menu m = new Menu(question, 3);
        m.set(11, Menu.icon(Material.LIME_CONCRETE, "Yes"), pl -> yes.run());
        m.set(15, Menu.icon(Material.RED_CONCRETE, "No"), pl -> no.run());
        m.open(p);
    }

    // ------------------------------------------------------------------ helpers

    private void setChest(Player p, Worker w, Block b, boolean pickup) {
        if (pickup) w.pickup = b.getLocation();
        else w.chest = b.getLocation();
        w.rescan();
        plugin.registry().markDirty();
        p.sendMessage(Component.text(w.name + (pickup ? " will collect from " : " will deliver to ") + "the "
                + Items.pretty(b.getType()) + " at " + Items.xyz(b) + ".", NamedTextColor.GREEN));
    }

    /** Run a command as the player, then reopen a menu one tick later (so it shows the new state). */
    private void run(Player p, String command, Runnable reopen) {
        p.performCommand(command);
        Bukkit.getScheduler().runTask(plugin, reopen);
    }

    private void prompt(Player p, String what, Consumer<String> then) {
        p.closeInventory();
        prompts.put(p.getUniqueId(), then);
        p.sendMessage(Component.text("Type " + what + " in chat (letters, numbers, - or _), or 'cancel'.", NamedTextColor.YELLOW));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent event) {
        Consumer<String> then = prompts.remove(event.getPlayer().getUniqueId());
        if (then == null) return;
        event.setCancelled(true);
        String text = PlainTextComponentSerializer.plainText().serialize(event.message()).trim();
        Player p = event.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (text.equalsIgnoreCase("cancel")) {
                p.sendMessage(Component.text("Cancelled.", NamedTextColor.YELLOW));
                return;
            }
            if (!text.matches("[A-Za-z0-9_-]{1,24}")) {
                p.sendMessage(Component.text("Names can only use letters, numbers, - or _ (up to 24). Try again from the menu.", NamedTextColor.RED));
                return;
            }
            then.accept(text);
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        prompts.remove(event.getPlayer().getUniqueId());
        pickingWorkstation.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onMenuClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof Menu menu)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player p)) return;
        if (event.getClickedInventory() != event.getInventory()) return; // clicks in their own inventory do nothing
        menu.click(p, event.getRawSlot());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onMenuDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof Menu) event.setCancelled(true);
    }

    private static Material zoneIcon(ZoneType t) {
        return switch (t) {
            case FOREST -> Material.OAK_SAPLING;
            case FARM -> Material.WHEAT;
            case MINE -> Material.IRON_PICKAXE;
            case DIG -> Material.IRON_SHOVEL;
        };
    }

    private static String zoneHelp(ZoneType t) {
        return switch (t) {
            case FOREST -> "Lumberjacks (axe) cut trees here";
            case FARM -> "Farmers (hoe) farm here";
            case MINE -> "Miners (pickaxe) clear this box";
            case DIG -> "Diggers (shovel) clear this box";
        };
    }

    // ------------------------------------------------------------------ particles

    private void drawSelections() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!holdingWand(p)) continue;
            Location[] sel = plugin.selection(p);
            if (sel[0] != null && sel[0].getWorld() == p.getWorld()) dot(p, sel[0].clone().add(0.5, 1.1, 0.5), Particle.END_ROD);
            if (sel[1] != null && sel[1].getWorld() == p.getWorld()) dot(p, sel[1].clone().add(0.5, 1.1, 0.5), Particle.END_ROD);
            if (sel[0] != null && sel[1] != null && sel[0].getWorld() == p.getWorld() && sel[1].getWorld() == p.getWorld()) {
                outline(p, sel[0], sel[1]);
            }
            Worker w = plugin.selected(p);
            if (w != null && Bukkit.getEntity(w.id) instanceof Villager v && v.getWorld() == p.getWorld()) {
                dot(p, v.getLocation().add(0, 2.4, 0), Particle.HAPPY_VILLAGER);
            }
        }
    }

    /** Rectangle around the selection at the height of the higher corner, seen only by this player. */
    private void outline(Player p, Location a, Location b) {
        int x0 = Math.min(a.getBlockX(), b.getBlockX()), x1 = Math.max(a.getBlockX(), b.getBlockX()) + 1;
        int z0 = Math.min(a.getBlockZ(), b.getBlockZ()), z1 = Math.max(a.getBlockZ(), b.getBlockZ()) + 1;
        double y = Math.max(a.getBlockY(), b.getBlockY()) + 1.1;
        List<Location> pts = new ArrayList<>();
        double stepX = Math.max(1, (x1 - x0) / 24.0), stepZ = Math.max(1, (z1 - z0) / 24.0);
        for (double x = x0; x <= x1; x += stepX) {
            pts.add(new Location(p.getWorld(), x, y, z0));
            pts.add(new Location(p.getWorld(), x, y, z1));
        }
        for (double z = z0; z <= z1; z += stepZ) {
            pts.add(new Location(p.getWorld(), x0, y, z));
            pts.add(new Location(p.getWorld(), x1, y, z));
        }
        for (Location l : pts) {
            if (l.distanceSquared(p.getLocation()) < 96 * 96) dot(p, l, Particle.HAPPY_VILLAGER);
        }
    }

    private static void dot(Player p, Location l, Particle particle) {
        p.spawnParticle(particle, l, 1, 0, 0, 0, 0);
    }
}
