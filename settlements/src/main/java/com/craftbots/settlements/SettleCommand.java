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
            "wand", "create", "pos1", "pos2", "zone", "unzone", "storage", "unstorage", "info", "stock", "order", "orders", "blueprint", "build", "sites", "site", "building", "buildings", "list", "remove", "api", "manager");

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
        if (sub.equals("api")) {
            plugin.api().handle(sender, args);
            return true;
        }
        if (sub.equals("manager")) {
            if (!sender.hasPermission("settlements.admin")) {
                err(sender, "Only operators can set a manager.");
                return true;
            }
            Settlement s = args.length > 2 ? plugin.settlements().get(args[1]) : null;
            if (s == null) {
                err(sender, "Usage: /settle manager <settlement> <player|none>");
                return true;
            }
            s.manager = args[2].equalsIgnoreCase("none") ? null : args[2];
            plugin.settlements().markDirty();
            ok(sender, s.manager == null ? s.name + " has no manager now."
                    : s.manager + " now manages " + s.name + " and gets its workers' reports.");
            return true;
        }
        if (!(sender instanceof Player p)) {
            if (sub.equals("info") || sub.equals("stock") || sub.equals("orders") || sub.equals("sites") || sub.equals("buildings")) {
                Settlement s = args.length > 1 ? plugin.settlements().get(args[1]) : null;
                if (s == null) err(sender, "Name a settlement: /settle " + sub + " <name>");
                else if (sub.equals("info")) info(sender, s);
                else if (sub.equals("orders")) orders(sender, s);
                else if (sub.equals("sites")) sites(sender, s);
                else if (sub.equals("buildings")) buildings(sender, s);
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
            case "blueprint" -> blueprint(p, args);
            case "build" -> build(p, args);
            case "sites" -> {
                Settlement s = pick(p, args, 1);
                if (s != null) sites(p, s);
            }
            case "site" -> site(p, args);
            case "building" -> building(p, args);
            case "buildings" -> {
                Settlement s = pick(p, args, 1);
                if (s != null) buildings(p, s);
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
        for (Building b : s.buildings.values()) {
            line(sender, "Building " + b.describe() + " - " + b.contents() + (b.zone == null ? "" : ", zone: " + b.zone));
        }
        housing(sender, s);
        if (!s.orders.isEmpty()) {
            List<String> os = new ArrayList<>();
            s.orders.forEach((m, n) -> os.add(n + " " + Items.pretty(m)));
            line(sender, "Orders: " + String.join(", ", os));
        }
        List<Worker> workers = workersOf(s);
        if (workers.isEmpty()) line(sender, "Workers: none");
        for (Worker w : workers) {
            String wants = plugin.brain().wants(w);
            line(sender, "Worker " + w.name + " - " + w.state.label + (w.enabled ? "" : " (stopped)")
                    + (w.zones.isEmpty() ? "" : ", zones: " + String.join(", ", w.zones))
                    + (wants == null ? "" : ", wants: " + wants));
        }
    }

    // ------------------------------------------------------------------ blueprints and sites (Phase 6)

    private void blueprint(Player p, String[] args) {
        String op = args.length > 1 ? args[1].toLowerCase() : "list";
        switch (op) {
            case "save" -> {
                if (args.length < 3 || !Blueprints.validName(args[2])) {
                    err(p, "Usage: /settle blueprint save <name>  (letters, numbers, - or _; after /settle pos1 and pos2)");
                    return;
                }
                Location[] sel = plugin.selection(p);
                if (sel[0] == null || sel[1] == null || sel[0].getWorld() != sel[1].getWorld()) {
                    err(p, "Mark the building's corners first: /settle pos1 and /settle pos2 (or the wand), from the floor up.");
                    return;
                }
                long vol = (long) (Math.abs(sel[0].getBlockX() - sel[1].getBlockX()) + 1)
                        * (Math.abs(sel[0].getBlockY() - sel[1].getBlockY()) + 1)
                        * (Math.abs(sel[0].getBlockZ() - sel[1].getBlockZ()) + 1);
                int max = plugin.getConfig().getInt("max-blueprint-blocks", 32768);
                if (vol > max) {
                    err(p, "That box is " + vol + " blocks; the limit is " + max + " (max-blueprint-blocks in config.yml).");
                    return;
                }
                Blueprint bp = Blueprint.capture(args[2], sel[0].getWorld(), sel[0].getBlockX(), sel[0].getBlockY(), sel[0].getBlockZ(),
                        sel[1].getBlockX(), sel[1].getBlockY(), sel[1].getBlockZ(), Blueprint.facingOf(p.getLocation().getYaw()));
                try {
                    plugin.blueprints().save(bp);
                } catch (java.io.IOException e) {
                    err(p, "Couldn't save the blueprint: " + e.getMessage());
                    return;
                }
                ok(p, "Saved blueprint " + bp.name + ": " + bp.sizeX + " x " + bp.sizeY + " x " + bp.sizeZ + ", "
                        + bp.blocks.size() + " blocks. Build it with /settle build " + bp.name + ".");
            }
            case "list" -> {
                List<String> names = plugin.blueprints().names();
                line(p, names.isEmpty() ? "No blueprints yet. Mark a building with pos1/pos2, then /settle blueprint save <name>."
                        : "Blueprints: " + String.join(", ", names));
            }
            case "info" -> {
                Blueprint bp = args.length > 2 ? plugin.blueprints().get(args[2]) : null;
                if (bp == null) {
                    err(p, "Usage: /settle blueprint info <name>");
                    return;
                }
                line(p, "=== " + bp.name + ": " + bp.sizeX + " x " + bp.sizeY + " x " + bp.sizeZ + " ===");
                new TreeMap<>(bp.materials()).forEach((m, n) -> line(p, n + " x " + Items.pretty(m)));
            }
            case "delete" -> {
                if (args.length < 3 || !Blueprints.validName(args[2]) || !plugin.blueprints().delete(args[2])) {
                    err(p, "No blueprint called " + (args.length > 2 ? args[2] : "?") + ".");
                    return;
                }
                ok(p, "Deleted blueprint " + args[2] + ".");
            }
            default -> err(p, "Usage: /settle blueprint <save|list|info|delete> [name]");
        }
    }

    private void build(Player p, String[] args) {
        if (args.length < 2) {
            err(p, "Usage: /settle build <blueprint> [house|warehouse|workshop|lumberyard|farm|townhall]  (look at the ground where it should go)");
            return;
        }
        BuildingType makeType = null;
        if (args.length > 2) {
            makeType = BuildingType.parse(args[2]);
            if (makeType == null) {
                err(p, "Building type must be house, warehouse, workshop, lumberyard, farm or townhall.");
                return;
            }
        }
        Blueprint bp = plugin.blueprints().get(args[1]);
        if (bp == null) {
            err(p, "No blueprint called " + args[1] + ". See /settle blueprint list.");
            return;
        }
        Block target = p.getTargetBlockExact(48);
        if (target == null) {
            err(p, "Look at the ground where the building should go.");
            return;
        }
        int rot = Math.floorMod(Blueprint.facingOf(p.getLocation().getYaw()) - bp.facing, 4);
        int[] rs = bp.rotatedSize(rot);
        int minX = target.getX() - rs[0] / 2, minZ = target.getZ() - rs[1] / 2, minY = target.getY() + 1;
        Location c1 = new Location(target.getWorld(), minX, minY, minZ);
        Location c2 = new Location(target.getWorld(), minX + rs[0] - 1, minY, minZ + rs[1] - 1);
        Settlement s = plugin.settlements().at(c1);
        if (s == null || !s.contains(c2)) {
            err(p, "The whole building has to fit inside a settlement.");
            return;
        }
        for (Site o : s.sites) {
            if (o.done) continue;
            Blueprint ob = plugin.blueprints().get(o.blueprint);
            if (ob == null) continue;
            int[] os = ob.rotatedSize(o.rotation);
            boolean overlap = minX <= o.minX + os[0] - 1 && o.minX <= minX + rs[0] - 1
                    && minZ <= o.minZ + os[1] - 1 && o.minZ <= minZ + rs[1] - 1
                    && minY <= o.minY + ob.sizeY - 1 && o.minY <= minY + bp.sizeY - 1;
            if (overlap) {
                err(p, "That overlaps site #" + o.id + " (" + o.blueprint + "). Cancel it first or pick another spot.");
                return;
            }
        }
        Site site = new Site(s.nextSiteId++, bp.name, s.world, minX, minY, minZ, rot);
        site.buildingType = makeType;
        s.sites.add(site);
        plugin.settlements().markDirty();
        for (Worker w : workersOf(s)) w.nextScan.remove("build");
        ok(p, "Construction site #" + site.id + " for " + bp.name + " placed (" + rs[0] + " x " + bp.sizeY + " x " + rs[1]
                + "). A builder (a worker given a brick) will fetch materials from storage and build it. Progress: /settle sites");
        showOutline(p, target.getWorld(), minX, minY, minZ, rs[0], bp.sizeY, rs[1]);
    }

    /** Outline of a site for 10 seconds, seen only by this player. */
    private void showOutline(Player p, org.bukkit.World world, int x0, int y0, int z0, int sx, int sy, int sz) {
        final int[] runs = {0};
        Bukkit.getScheduler().runTaskTimer(plugin, task -> {
            if (!p.isOnline() || runs[0]++ >= 20) {
                task.cancel();
                return;
            }
            double[] ys = {y0 + 0.05, y0 + sy};
            for (double y : ys) {
                for (int x = x0; x <= x0 + sx; x++) {
                    p.spawnParticle(org.bukkit.Particle.HAPPY_VILLAGER, new Location(world, x, y, z0), 1, 0, 0, 0, 0);
                    p.spawnParticle(org.bukkit.Particle.HAPPY_VILLAGER, new Location(world, x, y, z0 + sz), 1, 0, 0, 0, 0);
                }
                for (int z = z0; z <= z0 + sz; z++) {
                    p.spawnParticle(org.bukkit.Particle.HAPPY_VILLAGER, new Location(world, x0, y, z), 1, 0, 0, 0, 0);
                    p.spawnParticle(org.bukkit.Particle.HAPPY_VILLAGER, new Location(world, x0 + sx, y, z), 1, 0, 0, 0, 0);
                }
            }
        }, 0L, 10L);
    }

    private Map<Material, Integer> remainingNeeds(Site site, Blueprint bp) {
        Map<Material, Integer> need = new TreeMap<>();
        for (Site.Task t : site.pending(bp)) if (t.cost() != null) need.merge(t.cost(), 1, Integer::sum);
        return need;
    }

    private void sites(CommandSender sender, Settlement s) {
        line(sender, "=== " + s.name + " construction sites ===");
        boolean any = false;
        Map<Material, Integer> stock = Storage.count(Storage.settlementSources(s));
        for (Site site : s.sites) {
            if (site.done) continue;
            any = true;
            Blueprint bp = plugin.blueprints().get(site.blueprint);
            if (bp == null) {
                line(sender, site.describe(null) + ": blueprint missing");
                continue;
            }
            List<Site.Task> pending = site.pending(bp);
            int total = Math.max(1, bp.blocks.size());
            long placeLeft = pending.stream().filter(t -> !t.isClear()).count();
            int pct = (int) Math.max(0, Math.min(100, 100 - placeLeft * 100 / total));
            line(sender, site.describe(bp) + ": " + pct + "% built, " + placeLeft + " blocks to place");
            List<String> missing = new ArrayList<>();
            remainingNeeds(site, bp).forEach((m, n) -> {
                int short_ = n - stock.getOrDefault(m, 0);
                if (short_ > 0) missing.add(short_ + " " + Items.pretty(m));
            });
            if (!missing.isEmpty()) line(sender, "  Missing from storage: " + String.join(", ", missing));
        }
        if (!any) line(sender, "None. Place one with /settle build <blueprint>.");
    }

    private void site(Player p, String[] args) {
        if (args.length < 3) {
            err(p, "Usage: /settle site <cancel|order> <id>");
            return;
        }
        Settlement s = plugin.settlements().at(p.getLocation());
        if (s == null) {
            err(p, "Stand inside the settlement.");
            return;
        }
        Site site;
        try {
            site = s.site(Integer.parseInt(args[2].replace("#", "")));
        } catch (NumberFormatException e) {
            site = null;
        }
        if (site == null) {
            err(p, "No site #" + args[2] + " in " + s.name + ". See /settle sites.");
            return;
        }
        switch (args[1].toLowerCase()) {
            case "cancel" -> {
                for (Material m : site.ordered) s.orders.remove(m);
                s.sites.remove(site);
                plugin.settlements().markDirty();
                ok(p, "Cancelled site #" + site.id + ". Anything already built stays.");
            }
            case "order" -> {
                Blueprint bp = plugin.blueprints().get(site.blueprint);
                if (bp == null) {
                    err(p, "That site's blueprint is missing.");
                    return;
                }
                List<String> added = new ArrayList<>();
                for (Map.Entry<Material, Integer> e : remainingNeeds(site, bp).entrySet()) {
                    Material m = e.getKey();
                    if (!Recipes.craftable(m) && Recipes.smeltInputsFor(m).isEmpty()) continue; // gather it yourself
                    int n = Math.max(s.orders.getOrDefault(m, 0), e.getValue());
                    s.orders.put(m, n);
                    site.ordered.add(m);
                    added.add(n + " " + Items.pretty(m));
                }
                plugin.settlements().markDirty();
                for (Worker w : workersOf(s)) w.nextScan.clear();
                ok(p, added.isEmpty() ? "Nothing on that list can be crafted or smelted; gather it into storage."
                        : "Ordered " + String.join(", ", added) + ". They're removed again when the site is finished.");
            }
            default -> err(p, "Usage: /settle site <cancel|order> <id>");
        }
    }

    // ------------------------------------------------------------------ buildings (Phase 7)

    private void building(Player p, String[] args) {
        String op = args.length > 1 ? args[1].toLowerCase() : "";
        Settlement s = plugin.settlements().at(p.getLocation());
        if (s == null) {
            err(p, "Stand inside the settlement.");
            return;
        }
        switch (op) {
            case "add" -> {
                BuildingType type = args.length > 3 ? BuildingType.parse(args[3]) : null;
                if (args.length < 4 || !args[2].matches("[A-Za-z0-9_-]{1,32}") || type == null) {
                    err(p, "Usage: /settle building add <name> <house|warehouse|workshop|lumberyard|farm|townhall>  (after pos1 and pos2)");
                    return;
                }
                if (s.building(args[2]) != null) {
                    err(p, s.name + " already has a building called " + args[2] + ".");
                    return;
                }
                Location[] sel = plugin.selection(p);
                if (sel[0] == null || sel[1] == null || sel[0].getWorld() != sel[1].getWorld()) {
                    err(p, "Mark two opposite corners of the building first (/settle pos1, /settle pos2, or the wand), floor to roof.");
                    return;
                }
                WorkArea box = new WorkArea(sel[0].getWorld().getName(),
                        Math.min(sel[0].getBlockX(), sel[1].getBlockX()), Math.min(sel[0].getBlockY(), sel[1].getBlockY()),
                        Math.min(sel[0].getBlockZ(), sel[1].getBlockZ()), Math.max(sel[0].getBlockX(), sel[1].getBlockX()),
                        Math.max(sel[0].getBlockY(), sel[1].getBlockY()), Math.max(sel[0].getBlockZ(), sel[1].getBlockZ()));
                long vol = (long) (box.maxX() - box.minX() + 1) * (box.maxY() - box.minY() + 1) * (box.maxZ() - box.minZ() + 1);
                if (vol > plugin.getConfig().getInt("max-blueprint-blocks", 32768)) {
                    err(p, "That box is too big (" + vol + " blocks).");
                    return;
                }
                if (!s.contains(sel[0]) || !s.contains(sel[1])) {
                    err(p, "The whole building has to be inside " + s.name + ".");
                    return;
                }
                Building b = new Building(args[2], type, box);
                s.buildings.put(b.name.toLowerCase(), b);
                plugin.settlements().markDirty();
                for (Worker w : workersOf(s)) w.nextScan.clear();
                ok(p, "Registered " + b.name + " as a " + type.id() + " (" + b.contents() + "): " + type.what + "."
                        + (type.zoneType() != null ? " Link it to a " + type.zoneType().name().toLowerCase()
                        + " zone with /settle building link " + b.name + " <zone>." : ""));
            }
            case "remove" -> {
                Building b = args.length > 2 ? s.building(args[2]) : null;
                if (b == null) {
                    err(p, "Usage: /settle building remove <name>");
                    return;
                }
                s.buildings.remove(b.name.toLowerCase());
                plugin.settlements().markDirty();
                ok(p, "Unregistered " + b.name + ". The blocks stay.");
            }
            case "type" -> {
                Building b = args.length > 2 ? s.building(args[2]) : null;
                BuildingType type = args.length > 3 ? BuildingType.parse(args[3]) : null;
                if (b == null || type == null) {
                    err(p, "Usage: /settle building type <name> <house|warehouse|workshop|lumberyard|farm|townhall>");
                    return;
                }
                b.type = type;
                if (type.zoneType() == null) b.zone = null;
                plugin.settlements().markDirty();
                for (Worker w : workersOf(s)) w.nextScan.clear();
                ok(p, b.name + " is now a " + type.id() + ": " + type.what + ".");
            }
            case "link" -> {
                Building b = args.length > 2 ? s.building(args[2]) : null;
                if (b == null || args.length < 4) {
                    err(p, "Usage: /settle building link <building> <zone>");
                    return;
                }
                if (b.type.zoneType() == null) {
                    err(p, "Only lumberyards and farms link to zones.");
                    return;
                }
                Settlement.Zone z = s.zone(args[3]);
                if (z == null || z.type() != b.type.zoneType()) {
                    err(p, "No " + b.type.zoneType().name().toLowerCase() + " zone called " + args[3] + " in " + s.name + ".");
                    return;
                }
                b.zone = z.name();
                plugin.settlements().markDirty();
                ok(p, b.name + " now serves zone " + z.name() + ": workers there drop off in its chests and wait there.");
            }
            default -> err(p, "Usage: /settle building <add|remove|type|link> ...");
        }
    }

    private void buildings(CommandSender sender, Settlement s) {
        line(sender, "=== " + s.name + " buildings ===");
        if (s.buildings.isEmpty()) {
            line(sender, "None. Mark one with pos1/pos2, then /settle building add <name> <type>.");
            return;
        }
        for (Building b : s.buildings.values()) {
            line(sender, "Building " + b.describe() + " - " + b.contents() + (b.zone == null ? "" : ", zone: " + b.zone));
        }
        housing(sender, s);
    }

    /** "Housing: 3 beds, 4 workers, 1 without a bed" */
    private void housing(CommandSender sender, Settlement s) {
        if (s.buildings(BuildingType.HOUSE).isEmpty()) return;
        int beds = 0;
        for (Building b : s.buildings(BuildingType.HOUSE)) beds += b.beds().size();
        List<Worker> ws = workersOf(s);
        long homeless = ws.stream().filter(w -> w.home == null || !org.bukkit.Tag.BEDS.isTagged(w.home.getBlock().getType())).count();
        line(sender, "Housing: " + beds + " beds, " + ws.size() + " workers, " + homeless + " without a bed");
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
        line(s, "/settle blueprint save <name>  - save the building between pos1 and pos2");
        line(s, "/settle build <blueprint>  - place a construction site where you look; builders (brick) build it");
        line(s, "/settle sites | site order <id> | site cancel <id>");
        line(s, "/settle building add <name> <house|warehouse|workshop|lumberyard|farm|townhall>  - after pos1/pos2");
        line(s, "/settle building link <name> <zone> | type <name> <type> | remove <name>;  /settle buildings");
        line(s, "/settle manager <settlement> <player|none>;  /settle api ... (for a manager bot, see the README)");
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
        } else if (args.length == 2 && args[0].equalsIgnoreCase("build")) {
            for (String n : plugin.blueprints().names()) if (n.startsWith(args[1].toLowerCase())) out.add(n);
        } else if (args.length == 2 && args[0].equalsIgnoreCase("blueprint")) {
            for (String n : List.of("save", "list", "info", "delete")) if (n.startsWith(args[1].toLowerCase())) out.add(n);
        } else if (args.length == 3 && args[0].equalsIgnoreCase("blueprint") && !args[1].equalsIgnoreCase("save")) {
            for (String n : plugin.blueprints().names()) if (n.startsWith(args[2].toLowerCase())) out.add(n);
        } else if (args.length == 2 && args[0].equalsIgnoreCase("building")) {
            for (String n : List.of("add", "remove", "type", "link")) if (n.startsWith(args[1].toLowerCase())) out.add(n);
        } else if ((args.length == 4 && args[0].equalsIgnoreCase("building") && (args[1].equalsIgnoreCase("add") || args[1].equalsIgnoreCase("type")))
                || (args.length == 3 && args[0].equalsIgnoreCase("build"))) {
            for (BuildingType t : BuildingType.values()) if (t.id().startsWith(args[args.length - 1].toLowerCase())) out.add(t.id());
        } else if (args.length == 3 && args[0].equalsIgnoreCase("building") && sender instanceof Player pl) {
            Settlement s = plugin.settlements().at(pl.getLocation());
            if (s != null) for (Building b : s.buildings.values()) if (b.name.toLowerCase().startsWith(args[2].toLowerCase())) out.add(b.name);
        } else if (args.length == 2 && args[0].equalsIgnoreCase("site")) {
            for (String n : List.of("order", "cancel")) if (n.startsWith(args[1].toLowerCase())) out.add(n);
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
