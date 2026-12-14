package com.craftbots.settlements;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** /settle commands: settlements, their zones and their storage. */
public final class SettleCommand implements TabExecutor {

    private static final List<String> SUBS = List.of(
            "wand", "create", "pos1", "pos2", "zone", "unzone", "storage", "unstorage", "info", "stock", "order", "orders", "list", "remove");

    private final SettlementsPlugin plugin;

    public SettleCommand(SettlementsPlugin plugin) {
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
        if (!(sender instanceof Player p)) {
            if (sub.equals("info") || sub.equals("stock") || sub.equals("orders")) {
                Settlement s = args.length > 1 ? plugin.settlements().get(args[1]) : null;
                if (s == null) err(sender, "Name a settlement: /settle " + sub + " <name>");
                else if (sub.equals("info")) info(sender, s);
                else if (sub.equals("orders")) orders(sender, s);
                else stock(sender, s);
                return true;
            }
            err(sender, "Run this in game.");
            return true;
        }
        switch (sub) {
            case "wand" -> {
                for (org.bukkit.inventory.ItemStack rest : p.getInventory().addItem(Wand.create()).values()) {
                    p.getWorld().dropItemNaturally(p.getLocation(), rest);
                }
                ok(p, "Here's your Settlement Wand. Sneak + right-click with it to open the menu.");
            }
            case "create" -> create(p, args);
            case "pos1", "pos2" -> pos(p, sub.equals("pos1"));
            case "zone" -> zone(p, args);
            case "unzone" -> unzone(p, args);
            case "storage" -> storage(p, args);
            case "unstorage" -> unstorage(p, args);
            case "info" -> {
                Settlement s = pick(p, args, 1);
                if (s != null) info(p, s);
            }
            case "stock" -> {
                Settlement s = pick(p, args, 1);
                if (s != null) stock(p, s);
            }
            case "order" -> order(p, args);
            case "orders" -> {
                Settlement s = pick(p, args, 1);
                if (s != null) orders(p, s);
            }
            case "remove" -> remove(p, args);
            default -> help(p);
        }
        return true;
    }

    // ------------------------------------------------------------------ settlements

    private void create(Player p, String[] args) {
        if (args.length < 2) {
            err(p, "Usage: /settle create <name> [radius]");
            return;
        }
        String name = args[1];
        if (!name.matches("[A-Za-z0-9_-]{1,24}")) {
            err(p, "Use letters, numbers, - or _ (up to 24) for the name.");
            return;
        }
        if (plugin.settlements().get(name) != null) {
            err(p, "A settlement called " + name + " already exists.");
            return;
        }
        int max = plugin.getConfig().getInt("max-settlement-radius", 128);
        int radius = plugin.getConfig().getInt("default-settlement-radius", 48);
        if (args.length > 2) {
            try {
                radius = Integer.parseInt(args[2]);
            } catch (NumberFormatException e) {
                err(p, "Radius must be a number.");
                return;
            }
        }
        if (radius < 8 || radius > max) {
            err(p, "Radius must be between 8 and " + max + ".");
            return;
        }
        // Centered on the bell you're looking at, or where you stand.
        Block look = p.getTargetBlockExact(6);
        Location center = look != null && look.getType() == Material.BELL ? look.getLocation() : p.getLocation();
        Settlement s = new Settlement(name, center.getWorld().getName(), center.getBlockX(), center.getBlockZ(), radius);
        for (Settlement other : plugin.settlements().all()) {
            if (other.world.equals(s.world)
                    && Math.abs(other.centerX - s.centerX) <= other.radius + s.radius
                    && Math.abs(other.centerZ - s.centerZ) <= other.radius + s.radius) {
                err(p, "That would overlap " + other.name + ". Move away or use a smaller radius.");
                return;
            }
        }
        s.owner = p.getUniqueId();
        if (look != null && look.getType() == Material.BELL) s.meetingPoint = look.getLocation();
        plugin.settlements().add(s);
        ok(p, "Founded " + s.describe() + ".");
        line(p, "Next: mark zones with /settle pos1, /settle pos2 and /settle zone <name> <forest|farm|mine|dig>, "
                + "and storage with /settle storage <name>.");
    }

    private void remove(Player p, String[] args) {
        Settlement s = pick(p, args, 1);
        if (s == null) return;
        if (!p.isOp() && !p.getUniqueId().equals(s.owner)) {
            err(p, "Only the founder or an operator can remove " + s.name + ".");
            return;
        }
        for (Worker w : plugin.registry().all()) {
            if (s.name.equalsIgnoreCase(w.settlement)) {
                w.settlement = null;
                w.zones.clear();
                w.rescan();
            }
        }
        plugin.registry().markDirty();
        plugin.settlements().remove(s);
        ok(p, "Removed " + s.name + ". Its workers keep their items and their own pos1/pos2 areas.");
    }

    private void list(CommandSender sender) {
        if (plugin.settlements().all().isEmpty()) {
            line(sender, "No settlements yet. Stand in your village (or look at its bell) and type /settle create <name>.");
            return;
        }
        for (Settlement s : plugin.settlements().all()) {
            line(sender, s.describe() + " - " + workersOf(s).size() + " worker(s), " + s.zones.size() + " zone(s), "
                    + s.storages.size() + " storage");
        }
    }

    private void info(CommandSender sender, Settlement s) {
        line(sender, "=== " + s.describe() + " ===");
        if (s.meetingPoint != null) line(sender, "Bell: " + Items.xyz(s.meetingPoint.getBlock()));
        if (s.zones.isEmpty()) line(sender, "Zones: none");
        for (Settlement.Zone z : s.zones.values()) {
            line(sender, "Zone " + z.name() + " (" + z.type().name().toLowerCase() + "): " + z.area().describe());
        }
        if (s.storages.isEmpty()) line(sender, "Storage: none");
        for (Map.Entry<String, Location> e : s.storages.entrySet()) {
            line(sender, "Storage " + e.getKey() + ": " + Items.xyz(e.getValue().getBlock()));
        }
        if (!s.orders.isEmpty()) {
            List<String> os = new ArrayList<>();
            s.orders.forEach((m, n) -> os.add(n + " " + Items.pretty(m)));
            line(sender, "Orders: " + String.join(", ", os));
        }
        List<Worker> workers = workersOf(s);
        if (workers.isEmpty()) line(sender, "Workers: none");
        for (Worker w : workers) {
            line(sender, "Worker " + w.name + " - " + w.state.label + (w.enabled ? "" : " (stopped)")
                    + (w.zones.isEmpty() ? "" : ", zones: " + String.join(", ", w.zones)));
        }
    }

    // ------------------------------------------------------------------ orders (Phase 5)

    private void order(Player p, String[] args) {
        if (args.length < 3) {
            err(p, "Usage: /settle order <item> <amount>  (0 cancels; e.g. /settle order stick 32)");
            return;
        }
        Material m = Material.matchMaterial(args[1]);
        if (m == null || !m.isItem() || m.isAir()) {
            err(p, "Unknown item: " + args[1] + ". Use the Minecraft name, like oak_planks or iron_ingot.");
            return;
        }
        int n;
        try {
            n = Integer.parseInt(args[2]);
        } catch (NumberFormatException e) {
            err(p, "Amount must be a number.");
            return;
        }
        Settlement s = pick(p, args, 3);
        if (s == null) return;
        if (n <= 0) {
            s.orders.remove(m);
            ok(p, "Cancelled the order for " + Items.pretty(m) + " in " + s.name + ".");
        } else {
            s.orders.put(m, Math.min(n, 100000));
            boolean craft = Recipes.craftable(m), smelt = !Recipes.smeltInputsFor(m).isEmpty();
            String how = craft && smelt ? "a crafter or a smelter" : craft ? "a crafter (give a worker a crafting table)"
                    : smelt ? "a smelter (give a worker a furnace)" : "nobody yet: it can't be crafted or smelted, so gather it";
            ok(p, s.name + " will keep " + n + " " + Items.pretty(m) + " in storage. Made by " + how + ".");
        }
        plugin.settlements().markDirty();
        for (Worker w : workersOf(s)) w.nextScan.clear();
    }

    private void orders(CommandSender sender, Settlement s) {
        line(sender, "=== " + s.name + " orders ===");
        if (s.orders.isEmpty()) {
            line(sender, "None. Add one with /settle order <item> <amount>.");
            return;
        }
        Map<Material, Integer> stock = Storage.count(Storage.settlementSources(s));
        for (Map.Entry<Material, Integer> e : s.orders.entrySet()) {
            int have = stock.getOrDefault(e.getKey(), 0);
            line(sender, Items.pretty(e.getKey()) + ": " + have + " / " + e.getValue() + (have >= e.getValue() ? "  (done)" : ""));
        }
    }

    private void stock(CommandSender sender, Settlement s) {
        Map<String, Integer> totals = new TreeMap<>();
        int missing = 0;
        for (Location l : s.storages.values()) {
            if (l.getWorld() == null || !l.getWorld().isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4)) {
                missing++;
                continue;
            }
            if (!(l.getBlock().getState() instanceof Container c)) {
                missing++;
                continue;
            }
            for (ItemStack it : c.getInventory().getContents()) {
                if (it != null && !it.isEmpty()) totals.merge(Items.pretty(it.getType()), it.getAmount(), Integer::sum);
            }
        }
        line(sender, "=== " + s.name + " stock (" + s.storages.size() + " storage) ===");
        if (totals.isEmpty()) line(sender, "Empty.");
        totals.forEach((k, n) -> line(sender, n + " x " + k));
        if (missing > 0) line(sender, missing + " storage container(s) not loaded or missing, not counted.");
    }

    // ------------------------------------------------------------------ zones and storage

    private void pos(Player p, boolean first) {
        Block b = p.getTargetBlockExact(8);
        Location loc = b != null ? b.getLocation() : p.getLocation().getBlock().getLocation();
        plugin.setSelection(p, first, loc);
        ok(p, (first ? "Corner 1" : "Corner 2") + " set at " + loc.getBlockX() + " " + loc.getBlockY() + " " + loc.getBlockZ() + ".");
    }

    private void zone(Player p, String[] args) {
        if (args.length < 3) {
            err(p, "Usage: /settle zone <name> <forest|farm|mine|dig>  (after /settle pos1 and pos2)");
            return;
        }
        ZoneType type = ZoneType.parse(args[2]);
        if (type == null) {
            err(p, "Zone type must be forest, farm, mine or dig.");
            return;
        }
        Location[] sel = plugin.selection(p);
        if (sel[0] == null || sel[1] == null) {
            err(p, "Mark two corners first with /settle pos1 and /settle pos2.");
            return;
        }
        if (!sel[0].getWorld().equals(sel[1].getWorld())) {
            err(p, "Both corners must be in the same world.");
            return;
        }
        Settlement s = plugin.settlements().at(sel[0]);
        WorkArea area = WorkArea.of(sel[0], sel[1]);
        if (s == null || !s.contains(area)) {
            err(p, "The whole zone must be inside one settlement's boundary.");
            return;
        }
        long max = plugin.getConfig().getLong("max-area-columns", 4096);
        if (area.columns() > max) {
            err(p, "That zone is " + area.columns() + " columns; the limit is " + max + ".");
            return;
        }
        String name = args[1];
        if (!name.matches("[A-Za-z0-9_-]{1,24}")) {
            err(p, "Use letters, numbers, - or _ (up to 24) for the name.");
            return;
        }
        boolean replaced = s.zone(name) != null;
        if (replaced) s.zones.remove(s.zone(name).name().toLowerCase());
        s.zones.put(name.toLowerCase(), new Settlement.Zone(name, type, area));
        plugin.settlements().markDirty();
        for (Worker w : workersOf(s)) w.rescan();
        ok(p, (replaced ? "Updated " : "Added ") + type.name().toLowerCase() + " zone " + name + " to " + s.name + ": " + area.describe() + ".");
        line(p, "Give a worker this zone with /worker assign " + name + ".");
    }

    private void unzone(Player p, String[] args) {
        Settlement s = pick(p, args, 2);
        if (s == null) return;
        if (args.length < 2 || s.zone(args[1]) == null) {
            err(p, "Usage: /settle unzone <zone name>");
            return;
        }
        String zname = s.zone(args[1]).name();
        s.zones.remove(zname.toLowerCase());
        for (Worker w : workersOf(s)) {
            w.zones.removeIf(z -> z.equalsIgnoreCase(zname));
            w.rescan();
        }
        plugin.settlements().markDirty();
        plugin.registry().markDirty();
        ok(p, "Removed zone " + zname + ".");
    }

    private void storage(Player p, String[] args) {
        if (args.length < 2) {
            err(p, "Usage: /settle storage <name>  (while looking at a chest or barrel)");
            return;
        }
        registerStorage(p, p.getTargetBlockExact(6), args[1]);
    }

    /** Register a container as named settlement storage. Used by the command and the wand. */
    public void registerStorage(Player p, Block b, String name) {
        if (b == null || !(b.getState() instanceof Container)) {
            err(p, "Look at a chest or barrel (within 6 blocks).");
            return;
        }
        if (!name.matches("[A-Za-z0-9_-]{1,24}")) {
            err(p, "Use letters, numbers, - or _ (up to 24) for the name.");
            return;
        }
        String[] args = {"storage", name};
        Settlement s = plugin.settlements().at(b.getLocation());
        if (s == null) {
            err(p, "That chest isn't inside a settlement.");
            return;
        }
        Location same = s.storage(args[1]);
        if (same != null && !same.getBlock().equals(b)) {
            err(p, "Storage " + args[1] + " already exists in " + s.name + ".");
            return;
        }
        String existing = s.storageName(b.getLocation());
        if (existing != null) s.storages.remove(existing);
        s.storages.put(args[1], b.getLocation());
        plugin.settlements().markDirty();
        ok(p, "Registered " + Items.pretty(b.getType()) + " at " + Items.xyz(b) + " as storage " + args[1] + " of " + s.name + ".");
        line(p, "Workers can deliver there with /worker chest " + args[1] + " (or /worker pickup " + args[1] + ").");
    }

    private void unstorage(Player p, String[] args) {
        Settlement s = pick(p, args, 2);
        if (s == null) return;
        if (args.length < 2 || s.storage(args[1]) == null) {
            err(p, "Usage: /settle unstorage <storage name>");
            return;
        }
        for (String k : new ArrayList<>(s.storages.keySet())) {
            if (k.equalsIgnoreCase(args[1])) s.storages.remove(k);
        }
        plugin.settlements().markDirty();
        ok(p, "Storage " + args[1] + " is no longer registered (the chest itself is untouched).");
    }

    // ------------------------------------------------------------------ helpers

    /** The settlement named in args[index], or else the one the player stands in. */
    private Settlement pick(Player p, String[] args, int index) {
        Settlement s = args.length > index ? plugin.settlements().get(args[index]) : plugin.settlements().at(p.getLocation());
        if (s == null) err(p, args.length > index ? "No settlement called " + args[index] + "." : "You're not inside a settlement.");
        return s;
    }

    private List<Worker> workersOf(Settlement s) {
        List<Worker> out = new ArrayList<>();
        for (Worker w : plugin.registry().all()) if (s.name.equalsIgnoreCase(w.settlement)) out.add(w);
        return out;
    }

    private static void help(CommandSender s) {
        line(s, "Settlements:  (/settle wand gives you a wand that does all of this by clicking)");
        line(s, "/settle create <name> [radius]  - found one around you (or the bell you look at)");
        line(s, "/settle pos1, /settle pos2, /settle zone <name> <forest|farm|mine|dig>  - mark a work zone");
        line(s, "/settle storage <name>  - register the chest you look at as storage");
        line(s, "/settle order <item> <amount>  - keep that much in storage (crafters and smelters make it)");
        line(s, "/settle info | stock | orders | list | unzone <name> | unstorage <name> | remove");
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
        } else if (args.length == 3 && args[0].equalsIgnoreCase("zone")) {
            for (ZoneType t : ZoneType.values()) {
                String n = t.name().toLowerCase();
                if (n.startsWith(args[2].toLowerCase())) out.add(n);
            }
        } else if (args.length == 2 && args[0].equalsIgnoreCase("order")) {
            String pre = args[1].toLowerCase();
            for (Material m : Material.values()) {
                if (out.size() >= 40) break;
                if (m.isItem() && !m.isLegacy() && m.name().toLowerCase().startsWith(pre)) out.add(m.name().toLowerCase());
            }
        } else if (args.length == 2 && (args[0].equalsIgnoreCase("info") || args[0].equalsIgnoreCase("stock") || args[0].equalsIgnoreCase("orders")
                || args[0].equalsIgnoreCase("remove"))) {
            for (Settlement s : plugin.settlements().all()) if (s.name.toLowerCase().startsWith(args[1].toLowerCase())) out.add(s.name);
        } else if (args.length == 2 && sender instanceof Player p && (args[0].equalsIgnoreCase("unzone") || args[0].equalsIgnoreCase("unstorage"))) {
            Settlement s = plugin.settlements().at(p.getLocation());
            if (s != null) {
                for (String n : args[0].equalsIgnoreCase("unzone")
                        ? s.zones.values().stream().map(Settlement.Zone::name).toList() : new ArrayList<>(s.storages.keySet())) {
                    if (n.toLowerCase().startsWith(args[1].toLowerCase())) out.add(n);
                }
            }
        }
        return out;
    }
}
