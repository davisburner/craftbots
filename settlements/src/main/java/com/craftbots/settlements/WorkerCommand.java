package com.craftbots.settlements;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** /worker commands. Most of them act on the worker you selected (or just created). */
public final class WorkerCommand implements TabExecutor {

    private static final List<String> SUBS = List.of(
            "create", "select", "pos1", "pos2", "chest", "pickup", "join", "assign", "unassign", "area", "home", "workstation", "equip", "unequip", "start", "stop", "status", "list", "remove", "reload");

    private final SettlementsPlugin plugin;

    public WorkerCommand(SettlementsPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            help(sender);
            return true;
        }
        String sub = args[0].toLowerCase();
        if (sub.equals("list")) {
            list(sender);
            return true;
        }
        if (sub.equals("reload")) {
            if (!sender.isOp()) {
                err(sender, "Only operators can reload.");
                return true;
            }
            plugin.reloadConfig();
            Recipes.clear();
            ok(sender, "Settlements config reloaded.");
            return true;
        }
        if (!(sender instanceof Player p)) {
            err(sender, "Run this in game.");
            return true;
        }
        switch (sub) {
            case "create" -> create(p, args);
            case "select" -> select(p, args);
            case "pos1", "pos2" -> pos(p, sub.equals("pos1"));
            case "chest" -> chest(p, false, args);
            case "pickup" -> chest(p, true, args);
            case "join" -> join(p, args);
            case "area" -> areaFromSelection(p);
            case "assign" -> assign(p, args, true);
            case "unassign" -> assign(p, args, false);
            case "home" -> place(p, true);
            case "workstation" -> place(p, false);
            case "equip" -> equip(p, args);
            case "unequip" -> unequip(p);
            case "start" -> startStop(p, true);
            case "stop" -> startStop(p, false);
            case "status" -> status(p, args);
            case "remove" -> remove(p);
            default -> help(p);
        }
        return true;
    }

    private void create(Player p, String[] args) {
        Villager v = lookedAtVillager(p);
        if (v == null) {
            err(p, "Look at a villager (within 6 blocks) first.");
            return;
        }
        Worker w = plugin.registry().get(v.getUniqueId());
        if (w != null) {
            plugin.select(p, w);
            ok(p, "That villager is already " + w.name + ". Selected it.");
            return;
        }
        String name = args.length > 1 ? args[1] : plugin.registry().nextName();
        if (plugin.registry().byName(name) != null) {
            err(p, "A worker called " + name + " already exists.");
            return;
        }
        w = plugin.registry().add(v.getUniqueId(), name, p.getUniqueId());
        Settlement home = plugin.settlements().at(v.getLocation());
        if (home != null) w.settlement = home.name;
        plugin.select(p, w);
        plugin.brain().setState(v, w, w.state);
        ok(p, "Created " + name + ". Give it a tool or chest: sneak + right-click it while holding one.");
    }

    private void select(Player p, String[] args) {
        Worker w;
        if (args.length > 1) {
            w = plugin.registry().byName(args[1]);
        } else {
            Villager v = lookedAtVillager(p);
            w = v == null ? null : plugin.registry().get(v.getUniqueId());
        }
        if (w == null) {
            err(p, "No worker found. Look at one, or use /worker select <name>.");
            return;
        }
        plugin.select(p, w);
        ok(p, "Selected " + w.name + ".");
    }

    private void pos(Player p, boolean first) {
        Worker w = selected(p);
        if (w == null) return;
        Block b = p.getTargetBlockExact(8);
        Location loc = b != null ? b.getLocation() : p.getLocation().getBlock().getLocation();
        if (first) w.pos1 = loc; else w.pos2 = loc;
        ok(p, (first ? "Corner 1" : "Corner 2") + " set at " + loc.getBlockX() + " " + loc.getBlockY() + " " + loc.getBlockZ() + ".");
        if (w.pos1 != null && w.pos2 != null) {
            if (!w.pos1.getWorld().equals(w.pos2.getWorld())) {
                err(p, "Both corners must be in the same world.");
                return;
            }
            WorkArea area = WorkArea.of(w.pos1, w.pos2);
            long max = plugin.getConfig().getLong("max-area-columns", 4096);
            if (area.columns() > max) {
                err(p, "That area is " + area.columns() + " columns; the limit is " + max + " (see config.yml).");
                return;
            }
            w.area = area;
            w.rescan();
            plugin.registry().markDirty();
            ok(p, w.name + "'s work area: " + area.describe() + ".");
        }
    }

    private void chest(Player p, boolean pickup, String[] args) {
        Worker w = selected(p);
        if (w == null) return;
        Block b;
        if (args.length > 1) {
            Settlement s = plugin.settlements().get(w.settlement);
            Location l = s == null ? null : s.storage(args[1]);
            if (l == null) {
                err(p, w.settlement == null ? w.name + " isn't in a settlement. Use /worker join first, or look at a chest."
                        : "No storage called " + args[1] + " in " + w.settlement + ".");
                return;
            }
            b = l.getBlock();
        } else {
            b = p.getTargetBlockExact(6);
        }
        if (b == null || !(b.getState() instanceof Container)) {
            err(p, "Look at a chest or barrel (within 6 blocks), or name a settlement storage.");
            return;
        }
        if (pickup) {
            w.pickup = b.getLocation();
            ok(p, w.name + " will collect from the " + Items.pretty(b.getType()) + " at " + Items.xyz(b)
                    + " (only matters if it has a chest item: courier job).");
        } else {
            w.chest = b.getLocation();
            ok(p, w.name + " will deliver to the " + Items.pretty(b.getType()) + " at " + Items.xyz(b) + ".");
        }
        w.rescan();
        plugin.registry().markDirty();
    }

    private void areaFromSelection(Player p) {
        Worker w = selected(p);
        if (w == null) return;
        Location[] sel = plugin.selection(p);
        if (sel[0] == null || sel[1] == null || !sel[0].getWorld().equals(sel[1].getWorld())) {
            err(p, "Mark two corners first (wand clicks, or /settle pos1 and /settle pos2).");
            return;
        }
        WorkArea area = WorkArea.of(sel[0], sel[1]);
        long max = plugin.getConfig().getLong("max-area-columns", 4096);
        if (area.columns() > max) {
            err(p, "That area is " + area.columns() + " columns; the limit is " + max + ".");
            return;
        }
        w.area = area;
        w.rescan();
        plugin.registry().markDirty();
        ok(p, w.name + "'s own work area: " + area.describe() + ". (A zone of the right type still takes priority.)");
    }

    private void join(Player p, String[] args) {
        Worker w = selected(p);
        if (w == null) return;
        Settlement s;
        if (args.length > 1) {
            s = plugin.settlements().get(args[1]);
        } else {
            s = Bukkit.getEntity(w.id) instanceof Villager v ? plugin.settlements().at(v.getLocation()) : null;
        }
        if (s == null) {
            err(p, args.length > 1 ? "No settlement called " + args[1] + "." : w.name + " isn't standing in a settlement. Name one: /worker join <settlement>");
            return;
        }
        if (!s.name.equalsIgnoreCase(w.settlement)) w.zones.clear();
        w.settlement = s.name;
        w.rescan();
        plugin.registry().markDirty();
        ok(p, w.name + " now belongs to " + s.name + ".");
    }

    private void assign(Player p, String[] args, boolean add) {
        Worker w = selected(p);
        if (w == null) return;
        if (args.length < 2) {
            err(p, "Usage: /worker " + (add ? "assign" : "unassign") + " <zone name>");
            return;
        }
        Settlement s = plugin.settlements().get(w.settlement);
        if (s == null) {
            err(p, w.name + " isn't in a settlement. Use /worker join first.");
            return;
        }
        Settlement.Zone z = s.zone(args[1]);
        if (z == null) {
            err(p, "No zone called " + args[1] + " in " + s.name + ". See /settle info.");
            return;
        }
        if (add) {
            // One zone per type: a new forest replaces the old forest.
            w.zones.removeIf(n -> {
                Settlement.Zone old = s.zone(n);
                return old == null || old.type() == z.type();
            });
            w.zones.add(z.name());
            ok(p, w.name + " will use " + z.type().name().toLowerCase() + " zone " + z.name() + ".");
        } else {
            w.zones.removeIf(n -> n.equalsIgnoreCase(z.name()));
            ok(p, w.name + " no longer works in " + z.name() + ".");
        }
        w.rescan();
        w.clearTarget();
        plugin.registry().markDirty();
    }

    private void place(Player p, boolean home) {
        Worker w = selected(p);
        if (w == null) return;
        Block b = p.getTargetBlockExact(6);
        if (b == null) {
            err(p, "Look at a block within 6 blocks.");
            return;
        }
        if (home) {
            if (!(b.getBlockData() instanceof org.bukkit.block.data.type.Bed bed)) {
                err(p, "Look at a bed.");
                return;
            }
            if (bed.getPart() == org.bukkit.block.data.type.Bed.Part.FOOT) b = b.getRelative(bed.getFacing());
            w.home = b.getLocation();
            ok(p, w.name + "'s home is the bed at " + Items.xyz(b) + ". It will sleep there at night.");
        } else {
            w.workstation = b.getLocation();
            ok(p, w.name + " will wait at " + Items.xyz(b) + " (" + Items.pretty(b.getType()) + ") when it has nothing to do.");
        }
        plugin.registry().markDirty();
    }

    /** Same as sneak + right-clicking a worker with the held item (bots can't sneak). */
    private void equip(Player p, String[] args) {
        Villager v = null;
        if (args.length > 1) {
            Worker w = plugin.registry().byName(args[1]);
            if (w == null) {
                err(p, "No worker called " + args[1] + ".");
                return;
            }
            if (!(Bukkit.getEntity(w.id) instanceof Villager vv) || vv.getWorld() != p.getWorld()
                    || vv.getLocation().distanceSquared(p.getLocation()) > 6 * 6) {
                err(p, w.name + " must be within 6 blocks of you.");
                return;
            }
            v = vv;
        } else {
            v = lookedAtVillager(p);
            if (v == null) {
                err(p, "Usage: /worker equip <worker>  (or look at a villager). Gives it the item in your hand.");
                return;
            }
        }
        plugin.equipListener().give(p, v);
    }

    private void unequip(Player p) {
        Worker w = selected(p);
        if (w == null) return;
        if (!(Bukkit.getEntity(w.id) instanceof Villager v)) {
            err(p, w.name + " isn't loaded. Go near it first.");
            return;
        }
        List<ItemStack> items = new ArrayList<>();
        ItemStack hand = v.getEquipment().getItemInMainHand();
        if (!hand.isEmpty()) items.add(hand);
        for (ItemStack it : v.getInventory().getContents()) if (it != null && !it.isEmpty()) items.add(it);
        v.getEquipment().setItemInMainHand(null);
        v.getInventory().clear();
        w.handBackup = null;
        w.skills.clear();
        w.craft = null;
        w.keepTypes.clear();
        w.clearTarget();
        w.job = null;
        plugin.registry().markDirty();
        EquipListener.giveOrDrop(p, items);
        ok(p, "Took " + items.size() + " stack(s) from " + w.name + ".");
    }

    private void startStop(Player p, boolean start) {
        Worker w = selected(p);
        if (w == null) return;
        w.enabled = start;
        w.lastReport = "";
        w.clearTarget();
        w.cooldown = 0;
        w.job = null;
        w.rescan();
        plugin.registry().markDirty();
        Entity e = Bukkit.getEntity(w.id);
        if (e instanceof Villager v) {
            v.getPathfinder().stopPathfinding();
            plugin.brain().setState(v, w, WorkerState.IDLE);
        }
        if (!start) {
            ok(p, w.name + " stopped.");
            return;
        }
        List<String> missing = new ArrayList<>();
        if (!(e instanceof Villager v) || plugin.brain().equippedJobs(v).isEmpty()) missing.add("a tool or chest item");
        if (w.chest == null) missing.add("a delivery chest (/worker chest)");
        if (missing.isEmpty()) ok(p, w.name + " is going to work.");
        else ok(p, w.name + " is on duty but still needs " + String.join(", ", missing) + ".");
    }

    private void status(Player p, String[] args) {
        Worker w = args.length > 1 ? plugin.registry().byName(args[1]) : selected(p);
        if (w == null) {
            if (args.length > 1) err(p, "No worker called " + args[1] + ".");
            return;
        }
        Entity e = Bukkit.getEntity(w.id);
        line(p, w.name + " - " + w.state.label + (w.enabled ? "" : " (stopped)"));
        if (e instanceof Villager v) {
            line(p, "Can: " + plugin.describeJobs(v));
            ItemStack tool = v.getEquipment().getItemInMainHand();
            if (!tool.isEmpty() && tool.getType().getMaxDurability() > 0) {
                int max = tool.getType().getMaxDurability();
                int used = tool.getItemMeta() instanceof Damageable d ? d.getDamage() : 0;
                line(p, "Holding: " + Items.pretty(tool.getType()) + " (" + (max - used) + "/" + max + " uses left)");
            } else {
                line(p, "Holding: " + (tool.isEmpty() ? "nothing" : Items.pretty(tool.getType())));
            }
            Map<String, Integer> inv = new TreeMap<>();
            for (ItemStack it : v.getInventory().getContents()) {
                if (it != null && !it.isEmpty()) inv.merge(Items.pretty(it.getType()), it.getAmount(), Integer::sum);
            }
            line(p, "Carrying: " + (inv.isEmpty() ? "nothing" : inv.toString().replace("{", "").replace("}", "").replace("=", " x")));
            line(p, "At: " + v.getLocation().getBlockX() + " " + v.getLocation().getBlockY() + " " + v.getLocation().getBlockZ());
        } else {
            line(p, "Not loaded right now (no player nearby).");
        }
        line(p, "Area: " + (w.area == null ? "not set" : w.area.describe()));
        line(p, "Delivers to: " + (w.chest == null ? "not set" : Items.xyz(w.chest.getBlock())));
        if (w.pickup != null) line(p, "Collects from: " + Items.xyz(w.pickup.getBlock()));
        if (w.settlement != null) line(p, "Settlement: " + w.settlement + (w.zones.isEmpty() ? "" : ", zones: " + String.join(", ", w.zones)));
        if (w.home != null) line(p, "Home: bed at " + Items.xyz(w.home.getBlock()));
        if (w.workstation != null) line(p, "Workstation: " + Items.xyz(w.workstation.getBlock()));
        if (!w.lastReport.isEmpty()) line(p, "Last report: " + w.lastReport);
    }

    private void list(CommandSender s) {
        if (plugin.registry().all().isEmpty()) {
            line(s, "No workers yet. Sneak + right-click a villager with an axe.");
            return;
        }
        for (Worker w : plugin.registry().all()) {
            line(s, w.name + " - " + w.state.label + (w.enabled ? "" : " (stopped)"));
        }
    }

    private void remove(Player p) {
        Worker w = selected(p);
        if (w == null) return;
        Entity e = Bukkit.getEntity(w.id);
        if (e instanceof Villager v) {
            v.getPathfinder().stopPathfinding();
            v.customName(null);
            v.setCustomNameVisible(false);
            List<ItemStack> items = new ArrayList<>();
            ItemStack hand = v.getEquipment().getItemInMainHand();
            if (!hand.isEmpty()) items.add(hand);
            for (ItemStack it : v.getInventory().getContents()) if (it != null && !it.isEmpty()) items.add(it);
            v.getEquipment().setItemInMainHand(null);
            v.getInventory().clear();
            EquipListener.giveOrDrop(p, items);
        }
        plugin.registry().remove(w.id);
        plugin.select(p, null);
        ok(p, w.name + " is a normal villager again. You got its items back.");
    }

    // ------------------------------------------------------------------ helpers

    private Worker selected(Player p) {
        Worker w = plugin.selected(p);
        if (w == null) err(p, "Select a worker first: look at it and type /worker select (or sneak + right-click it with an empty hand).");
        return w;
    }

    private static Villager lookedAtVillager(Player p) {
        Entity e = p.getTargetEntity(6);
        return e instanceof Villager v ? v : null;
    }

    private static void help(CommandSender s) {
        line(s, "Settlements - villager workers. Sneak + right-click a villager to give it items:");
        line(s, " axe = cut trees, saplings = replant, hoe = harvest crops, seeds = plant/till,");
        line(s, " pickaxe = mine, shovel = dig, chest = carry items from /worker pickup to /worker chest");
        line(s, "/worker join [settlement], assign <zone>, chest [storage], pickup [storage], home (bed), workstation");
        line(s, "/worker pos1, pos2 (an area of its own, if it has no zone)");
        line(s, "/worker equip <worker>  - give it the item in your hand (same as sneak + right-click)");
        line(s, "/worker start | stop | status | list | select | unequip | remove");
        line(s, "Sneak + right-click with an empty hand takes a tool back.");
    }

    private static void ok(CommandSender s, String m) {
        s.sendMessage(Component.text(m, NamedTextColor.GREEN));
    }

    private static void err(CommandSender s, String m) {
        s.sendMessage(Component.text(m, NamedTextColor.RED));
    }

    private static void line(CommandSender s, String m) {
        s.sendMessage(Component.text(m, NamedTextColor.YELLOW));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (String s : SUBS) if (s.startsWith(args[0].toLowerCase())) out.add(s);
        } else if (args.length == 2 && sender instanceof Player p && plugin.selected(p) != null
                && plugin.settlements().get(plugin.selected(p).settlement) != null
                && List.of("assign", "unassign", "chest", "pickup").contains(args[0].toLowerCase())) {
            Settlement s = plugin.settlements().get(plugin.selected(p).settlement);
            List<String> names = args[0].toLowerCase().endsWith("assign")
                    ? s.zones.values().stream().map(Settlement.Zone::name).toList() : new ArrayList<>(s.storages.keySet());
            for (String n : names) if (n.toLowerCase().startsWith(args[1].toLowerCase())) out.add(n);
        } else if (args.length == 2 && args[0].equalsIgnoreCase("join")) {
            for (Settlement s : plugin.settlements().all()) if (s.name.toLowerCase().startsWith(args[1].toLowerCase())) out.add(s.name);
        } else if (args.length == 2 && (args[0].equalsIgnoreCase("select") || args[0].equalsIgnoreCase("status"))) {
            for (Worker w : plugin.registry().all()) if (w.name.toLowerCase().startsWith(args[1].toLowerCase())) out.add(w.name);
        }
        return out;
    }
}
