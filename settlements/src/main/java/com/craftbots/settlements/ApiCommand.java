package com.craftbots.settlements;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * /settle api ...: a machine-readable interface for a manager bot (Phase 4).
 * Every reply is one chat line "SETTLE_API {json}", or for long replies several lines
 * "SETTLE_API_PART i/n {id} <chunk>" whose chunks join into the JSON. A trailing
 * "id=<n>" argument is echoed back as "id". Actions take explicit coordinates, so no
 * wand, selection or looking at blocks is needed.
 */
public final class ApiCommand {

    private static final int CHUNK = 4000;
    private static final List<String> FACINGS = List.of("s", "w", "n", "e"); // Blueprint facing order

    private final SettlementsPlugin plugin;

    public ApiCommand(SettlementsPlugin plugin) {
        this.plugin = plugin;
    }

    /** args[0] is "api". */
    public void handle(CommandSender sender, String[] all) {
        String id = null;
        List<String> a = new ArrayList<>(Arrays.asList(all).subList(1, all.length));
        if (!a.isEmpty() && a.get(a.size() - 1).startsWith("id=")) id = a.remove(a.size() - 1).substring(3);
        if (!sender.hasPermission("settlements.admin") && !sender.isOp()) {
            send(sender, id, error("The api is for operators."));
            return;
        }
        String op = a.isEmpty() ? "" : a.get(0).toLowerCase();
        JsonObject out;
        try {
            out = switch (op) {
                case "status" -> status(settlement(a, 1));
                case "events" -> events(a);
                case "blueprints" -> blueprints();
                case "zone" -> zone(a);
                case "unzone" -> unzone(a);
                case "building" -> building(a);
                case "build" -> build(a);
                case "site" -> site(a);
                case "order" -> order(a);
                case "storage" -> storage(a);
                case "worker" -> worker(sender, a);
                case "manager" -> manager(a);
                default -> error("Unknown api command. Use status, events, blueprints, zone, unzone, building, build, site, order, storage, worker or manager.");
            };
        } catch (ApiError e) {
            out = error(e.getMessage());
        }
        send(sender, id, out);
    }

    // ------------------------------------------------------------------ reading

    private JsonObject status(Settlement s) {
        JsonObject o = ok();
        o.addProperty("settlement", s.name);
        o.addProperty("world", s.world);
        o.add("center", xyz(s.centerX, null, s.centerZ));
        o.addProperty("radius", s.radius);
        if (s.meetingPoint != null) o.add("bell", pos(s.meetingPoint));
        o.addProperty("manager", s.manager);

        JsonArray zones = new JsonArray();
        for (Settlement.Zone z : s.zones.values()) {
            JsonObject zo = new JsonObject();
            zo.addProperty("name", z.name());
            zo.addProperty("type", z.type().name().toLowerCase());
            zo.add("from", xyz(z.area().minX(), z.area().minY(), z.area().minZ()));
            zo.add("to", xyz(z.area().maxX(), z.area().maxY(), z.area().maxZ()));
            zones.add(zo);
        }
        o.add("zones", zones);

        JsonArray storages = new JsonArray();
        for (Map.Entry<String, Location> e : s.storages.entrySet()) {
            JsonObject so = new JsonObject();
            so.addProperty("name", e.getKey());
            so.add("pos", pos(e.getValue()));
            storages.add(so);
        }
        o.add("storage", storages);

        JsonArray buildings = new JsonArray();
        for (Building b : s.buildings.values()) {
            JsonObject bo = new JsonObject();
            bo.addProperty("name", b.name);
            bo.addProperty("type", b.type.id());
            bo.add("from", xyz(b.box.minX(), b.box.minY(), b.box.minZ()));
            bo.add("to", xyz(b.box.maxX(), b.box.maxY(), b.box.maxZ()));
            if (b.zone != null) bo.addProperty("zone", b.zone);
            bo.add("beds", blocks(b.beds()));
            bo.add("containers", blocks(b.containers()));
            bo.add("tables", blocks(b.tables()));
            bo.add("furnaces", blocks(b.furnaces()));
            if (b.bell() != null) bo.add("bell", pos(b.bell().getLocation()));
            buildings.add(bo);
        }
        o.add("buildings", buildings);

        List<Worker> ws = workersOf(s);
        JsonArray workers = new JsonArray();
        for (Worker w : ws) workers.add(worker(w));
        o.add("workers", workers);

        int beds = 0;
        for (Building b : s.buildings(BuildingType.HOUSE)) beds += b.beds().size();
        JsonObject housing = new JsonObject();
        housing.addProperty("beds", beds);
        housing.addProperty("workers", ws.size());
        housing.addProperty("without_bed", ws.stream().filter(w -> w.home == null || !Tag.BEDS.isTagged(w.home.getBlock().getType())).count());
        o.add("housing", housing);

        Map<Material, Integer> stock = Storage.count(Storage.settlementSources(s));
        JsonArray orders = new JsonArray();
        for (Map.Entry<Material, Integer> e : s.orders.entrySet()) {
            JsonObject oo = new JsonObject();
            oo.addProperty("item", key(e.getKey()));
            oo.addProperty("have", stock.getOrDefault(e.getKey(), 0));
            oo.addProperty("want", e.getValue());
            orders.add(oo);
        }
        o.add("orders", orders);

        JsonArray sites = new JsonArray();
        for (Site site : s.sites) {
            if (site.done) continue;
            JsonObject so = new JsonObject();
            so.addProperty("id", site.id);
            so.addProperty("blueprint", site.blueprint);
            so.add("min", xyz(site.minX, site.minY, site.minZ));
            so.addProperty("rotation", site.rotation);
            if (site.buildingType != null) so.addProperty("building_type", site.buildingType.id());
            Blueprint bp = plugin.blueprints().get(site.blueprint);
            if (bp != null) {
                List<Site.Task> pending = site.pending(bp);
                long left = pending.stream().filter(t -> !t.isClear()).count();
                so.addProperty("blocks_left", left);
                so.addProperty("percent", (int) Math.max(0, Math.min(100, 100 - left * 100 / Math.max(1, bp.blocks.size()))));
                Map<Material, Integer> need = new TreeMap<>();
                for (Site.Task t : pending) if (t.cost() != null) need.merge(t.cost(), 1, Integer::sum);
                JsonObject missing = new JsonObject();
                need.forEach((m, n) -> {
                    int shortBy = n - stock.getOrDefault(m, 0);
                    if (shortBy > 0) missing.addProperty(key(m), shortBy);
                });
                so.add("missing", missing);
            } else {
                so.addProperty("error", "blueprint missing");
            }
            sites.add(so);
        }
        o.add("sites", sites);

        JsonObject total = new JsonObject();
        new TreeMap<>(stock).forEach((m, n) -> total.addProperty(key(m), n));
        o.add("stock", total);
        JsonArray containers = new JsonArray();
        for (Block b : Storage.settlementSources(s)) {
            if (!(b.getState() instanceof Container c)) continue;
            JsonObject co = new JsonObject();
            co.add("pos", pos(b.getLocation()));
            String sn = s.storageName(b.getLocation());
            if (sn != null) co.addProperty("storage", sn);
            for (Building bd : s.buildings.values()) if (bd.contains(b.getLocation())) co.addProperty("building", bd.name);
            Map<Material, Integer> items = new TreeMap<>();
            int free = 0;
            for (ItemStack it : c.getInventory().getContents()) {
                if (it == null || it.isEmpty()) free++;
                else items.merge(it.getType(), it.getAmount(), Integer::sum);
            }
            JsonObject io = new JsonObject();
            items.forEach((m, n) -> io.addProperty(key(m), n));
            co.add("items", io);
            co.addProperty("free_slots", free);
            containers.add(co);
        }
        o.add("containers", containers);
        o.addProperty("last_event", plugin.reporter().lastSeq());
        return o;
    }

    private JsonObject worker(Worker w) {
        JsonObject o = new JsonObject();
        o.addProperty("name", w.name);
        o.addProperty("uuid", w.id.toString());
        o.addProperty("state", w.state.name().toLowerCase());
        o.addProperty("label", w.state.label);
        o.addProperty("running", w.enabled);
        o.add("zones", strings(w.zones));
        o.add("skills", strings(w.skills));
        if (w.chest != null) o.add("chest", pos(w.chest));
        if (w.pickup != null) o.add("pickup", pos(w.pickup));
        if (w.home != null) o.add("home", pos(w.home));
        if (w.workstation != null) o.add("workstation", pos(w.workstation));
        if (!w.lastReport.isEmpty()) o.addProperty("last_report", w.lastReport);
        Entity e = Bukkit.getEntity(w.id);
        o.addProperty("loaded", e instanceof Villager);
        if (e instanceof Villager v) {
            o.add("pos", pos(v.getLocation()));
            JsonArray jobs = new JsonArray();
            for (Job j : plugin.brain().equippedJobs(v)) jobs.add(j.id());
            o.add("jobs", jobs);
            ItemStack hand = v.getEquipment().getItemInMainHand();
            if (!Items.isEmpty(hand)) o.addProperty("hand", key(hand.getType()));
            JsonObject inv = new JsonObject();
            Map<Material, Integer> items = new TreeMap<>();
            for (ItemStack it : v.getInventory().getContents()) if (!Items.isEmpty(it)) items.merge(it.getType(), it.getAmount(), Integer::sum);
            items.forEach((m, n) -> inv.addProperty(key(m), n));
            o.add("items", inv);
            String wants = plugin.brain().wants(w);
            if (wants != null) o.addProperty("wants", wants);
        }
        return o;
    }

    private JsonObject events(List<String> a) {
        Settlement s = settlement(a, 1);
        long after = 0;
        if (a.size() > 2) after = number(a.get(2), "afterSeq");
        JsonObject o = ok();
        JsonArray list = new JsonArray();
        for (EventReporter.Logged l : plugin.reporter().since(s.name, after)) list.add(l.json());
        o.add("events", list);
        o.addProperty("last_event", plugin.reporter().lastSeq());
        return o;
    }

    private JsonObject blueprints() {
        JsonObject o = ok();
        JsonArray list = new JsonArray();
        for (String n : plugin.blueprints().names()) {
            Blueprint bp = plugin.blueprints().get(n);
            if (bp == null) continue;
            JsonObject bo = new JsonObject();
            bo.addProperty("name", bp.name);
            bo.add("size", xyz(bp.sizeX, bp.sizeY, bp.sizeZ));
            bo.addProperty("saved_facing", FACINGS.get(bp.facing));
            JsonObject mats = new JsonObject();
            new TreeMap<>(bp.materials()).forEach((m, c) -> mats.addProperty(key(m), c));
            bo.add("materials", mats);
            list.add(bo);
        }
        o.add("blueprints", list);
        return o;
    }

    // ------------------------------------------------------------------ actions

    /** zone <s> <name> <type> x1 y1 z1 x2 y2 z2 */
    private JsonObject zone(List<String> a) {
        need(a, 10, "zone <settlement> <name> <forest|farm|mine|dig> x1 y1 z1 x2 y2 z2");
        Settlement s = settlement(a, 1);
        String name = name(a.get(2), 24);
        ZoneType type = ZoneType.parse(a.get(3));
        if (type == null) throw new ApiError("Zone type must be forest, farm, mine or dig.");
        World world = world(s);
        WorkArea area = WorkArea.of(loc(world, a, 4), loc(world, a, 7));
        if (!s.contains(area)) throw new ApiError("The whole zone must be inside " + s.name + ".");
        long max = plugin.getConfig().getLong("max-area-columns", 4096);
        if (area.columns() > max) throw new ApiError("That zone is " + area.columns() + " columns; the limit is " + max + ".");
        Settlement.Zone old = s.zone(name);
        if (old != null) s.zones.remove(old.name().toLowerCase());
        s.zones.put(name.toLowerCase(), new Settlement.Zone(name, type, area));
        plugin.settlements().markDirty();
        for (Worker w : workersOf(s)) w.rescan();
        JsonObject o = ok();
        o.addProperty("zone", name);
        o.addProperty("replaced", old != null);
        return o;
    }

    private JsonObject unzone(List<String> a) {
        need(a, 3, "unzone <settlement> <zone>");
        Settlement s = settlement(a, 1);
        Settlement.Zone z = s.zone(a.get(2));
        if (z == null) throw new ApiError("No zone called " + a.get(2) + ".");
        s.zones.remove(z.name().toLowerCase());
        for (Worker w : workersOf(s)) {
            w.zones.removeIf(n -> n.equalsIgnoreCase(z.name()));
            w.rescan();
        }
        plugin.settlements().markDirty();
        plugin.registry().markDirty();
        return ok();
    }

    /** building <s> add <name> <type> x1 y1 z1 x2 y2 z2 [zone] | remove <name> | type <name> <type> | link <name> <zone|none> */
    private JsonObject building(List<String> a) {
        need(a, 4, "building <settlement> add|remove|type|link <name> ...");
        Settlement s = settlement(a, 1);
        String op = a.get(2).toLowerCase();
        switch (op) {
            case "add" -> {
                need(a, 11, "building <settlement> add <name> <type> x1 y1 z1 x2 y2 z2 [zone]");
                String name = name(a.get(3), 32);
                if (s.building(name) != null) throw new ApiError(s.name + " already has a building called " + name + ".");
                BuildingType type = type(a.get(4));
                World world = world(s);
                Location c1 = loc(world, a, 5), c2 = loc(world, a, 8);
                WorkArea box = new WorkArea(world.getName(),
                        Math.min(c1.getBlockX(), c2.getBlockX()), Math.min(c1.getBlockY(), c2.getBlockY()), Math.min(c1.getBlockZ(), c2.getBlockZ()),
                        Math.max(c1.getBlockX(), c2.getBlockX()), Math.max(c1.getBlockY(), c2.getBlockY()), Math.max(c1.getBlockZ(), c2.getBlockZ()));
                long vol = (long) (box.maxX() - box.minX() + 1) * (box.maxY() - box.minY() + 1) * (box.maxZ() - box.minZ() + 1);
                if (vol > plugin.getConfig().getInt("max-blueprint-blocks", 32768)) throw new ApiError("That box is too big (" + vol + " blocks).");
                if (!s.contains(c1) || !s.contains(c2)) throw new ApiError("The whole building has to be inside " + s.name + ".");
                Building b = new Building(name, type, box);
                if (a.size() > 11) b.zone = zoneFor(s, b, a.get(11));
                s.buildings.put(name.toLowerCase(), b);
                JsonObject o = ok();
                o.addProperty("building", name);
                o.addProperty("contents", b.contents());
                done(s);
                return o;
            }
            case "remove" -> {
                Building b = building(s, a.get(3));
                s.buildings.remove(b.name.toLowerCase());
                done(s);
                return ok();
            }
            case "type" -> {
                need(a, 5, "building <settlement> type <name> <type>");
                Building b = building(s, a.get(3));
                b.type = type(a.get(4));
                if (b.type.zoneType() == null) b.zone = null;
                done(s);
                return ok();
            }
            case "link" -> {
                need(a, 5, "building <settlement> link <name> <zone|none>");
                Building b = building(s, a.get(3));
                b.zone = a.get(4).equalsIgnoreCase("none") ? null : zoneFor(s, b, a.get(4));
                done(s);
                return ok();
            }
            default -> throw new ApiError("building takes add, remove, type or link.");
        }
    }

    /** build <s> <blueprint> x y z <facing n|e|s|w> [type]: x y z is the ground block under the centre. */
    private JsonObject build(List<String> a) {
        need(a, 7, "build <settlement> <blueprint> x y z <n|e|s|w> [building type]");
        Settlement s = settlement(a, 1);
        Blueprint bp = plugin.blueprints().get(a.get(2));
        if (bp == null) throw new ApiError("No blueprint called " + a.get(2) + ". See /settle api blueprints.");
        Location ground = loc(world(s), a, 3);
        int face = FACINGS.indexOf(a.get(6).toLowerCase().substring(0, 1));
        if (face < 0) throw new ApiError("Facing must be n, e, s or w (the way a player placing it would look).");
        BuildingType makeType = a.size() > 7 ? type(a.get(7)) : null;
        int rot = Math.floorMod(face - bp.facing, 4);
        int[] rs = bp.rotatedSize(rot);
        int minX = ground.getBlockX() - rs[0] / 2, minZ = ground.getBlockZ() - rs[1] / 2, minY = ground.getBlockY() + 1;
        Location c1 = new Location(ground.getWorld(), minX, minY, minZ);
        Location c2 = new Location(ground.getWorld(), minX + rs[0] - 1, minY, minZ + rs[1] - 1);
        if (!s.contains(c1) || !s.contains(c2)) throw new ApiError("The whole building has to fit inside " + s.name + ".");
        for (Site o : s.sites) {
            if (o.done) continue;
            Blueprint ob = plugin.blueprints().get(o.blueprint);
            if (ob == null) continue;
            int[] os = ob.rotatedSize(o.rotation);
            boolean overlap = minX <= o.minX + os[0] - 1 && o.minX <= minX + rs[0] - 1
                    && minZ <= o.minZ + os[1] - 1 && o.minZ <= minZ + rs[1] - 1
                    && minY <= o.minY + ob.sizeY - 1 && o.minY <= minY + bp.sizeY - 1;
            if (overlap) throw new ApiError("That overlaps site #" + o.id + " (" + o.blueprint + ").");
        }
        Site site = new Site(s.nextSiteId++, bp.name, s.world, minX, minY, minZ, rot);
        site.buildingType = makeType;
        s.sites.add(site);
        plugin.settlements().markDirty();
        for (Worker w : workersOf(s)) w.nextScan.remove("build");
        JsonObject o = ok();
        o.addProperty("site", site.id);
        o.add("min", xyz(minX, minY, minZ));
        o.add("size", xyz(rs[0], bp.sizeY, rs[1]));
        return o;
    }

    /** site <s> cancel <id> */
    private JsonObject site(List<String> a) {
        need(a, 4, "site <settlement> cancel <id>");
        Settlement s = settlement(a, 1);
        if (!a.get(2).equalsIgnoreCase("cancel")) throw new ApiError("site takes cancel <id>.");
        Site site = s.site((int) number(a.get(3), "site id"));
        if (site == null) throw new ApiError("No site #" + a.get(3) + ".");
        s.sites.remove(site);
        plugin.settlements().markDirty();
        return ok();
    }

    /** order <s> <item> <amount>  (0 cancels) */
    private JsonObject order(List<String> a) {
        need(a, 4, "order <settlement> <item> <amount>");
        Settlement s = settlement(a, 1);
        Material m = Material.matchMaterial(a.get(2));
        if (m == null || !m.isItem() || m.isAir()) throw new ApiError("Unknown item: " + a.get(2) + ".");
        int n = (int) number(a.get(3), "amount");
        if (n <= 0) s.orders.remove(m);
        else s.orders.put(m, n);
        plugin.settlements().markDirty();
        for (Worker w : workersOf(s)) w.nextScan.clear();
        JsonObject o = ok();
        o.addProperty("item", key(m));
        o.addProperty("want", Math.max(0, n));
        return o;
    }

    /** storage <s> add <name> x y z | remove <name> */
    private JsonObject storage(List<String> a) {
        need(a, 4, "storage <settlement> add <name> x y z | remove <name>");
        Settlement s = settlement(a, 1);
        if (a.get(2).equalsIgnoreCase("remove")) {
            if (s.storages.remove(a.get(3)) == null) throw new ApiError("No storage called " + a.get(3) + ".");
            plugin.settlements().markDirty();
            return ok();
        }
        need(a, 7, "storage <settlement> add <name> x y z");
        String name = name(a.get(3), 24);
        Block b = loc(world(s), a, 4).getBlock();
        if (!(b.getState() instanceof Container)) throw new ApiError("No chest or barrel at " + Items.xyz(b) + ".");
        if (!s.contains(b)) throw new ApiError("That chest isn't inside " + s.name + ".");
        String existing = s.storageName(b.getLocation());
        if (existing != null) s.storages.remove(existing);
        s.storages.put(name, b.getLocation());
        plugin.settlements().markDirty();
        return ok();
    }

    /** worker <name> assign|unassign <zone> | start | stop | chest|pickup <storage|x y z|none> | home|workstation <x y z|none> | join <settlement> | equip */
    private JsonObject worker(CommandSender sender, List<String> a) {
        need(a, 3, "worker <name> assign|unassign|start|stop|chest|pickup|home|workstation|join|equip ...");
        Worker w = plugin.registry().byName(a.get(1));
        if (w == null) throw new ApiError("No worker called " + a.get(1) + ".");
        String op = a.get(2).toLowerCase();
        Settlement s = plugin.settlements().get(w.settlement);
        JsonObject o = ok();
        switch (op) {
            case "assign", "unassign" -> {
                need(a, 4, "worker <name> " + op + " <zone>");
                if (s == null) throw new ApiError(w.name + " isn't in a settlement.");
                Settlement.Zone z = s.zone(a.get(3));
                if (z == null) throw new ApiError("No zone called " + a.get(3) + " in " + s.name + ".");
                if (op.equals("assign")) {
                    w.zones.removeIf(n -> {
                        Settlement.Zone old = s.zone(n);
                        return old == null || old.type() == z.type();
                    });
                    w.zones.add(z.name());
                } else {
                    w.zones.removeIf(n -> n.equalsIgnoreCase(z.name()));
                }
                w.rescan();
                w.clearTarget();
            }
            case "start", "stop" -> {
                w.enabled = op.equals("start");
                w.lastReport = "";
                w.clearTarget();
                w.cooldown = 0;
                w.job = null;
                w.rescan();
                if (Bukkit.getEntity(w.id) instanceof Villager v) {
                    v.getPathfinder().stopPathfinding();
                    plugin.brain().setState(v, w, WorkerState.IDLE);
                }
            }
            case "chest", "pickup" -> {
                need(a, 4, "worker <name> " + op + " <storage name|x y z|none>");
                Location l = null;
                if (!a.get(3).equalsIgnoreCase("none")) {
                    if (a.size() >= 6) {
                        World world = s != null ? world(s) : Bukkit.getEntity(w.id) != null ? Bukkit.getEntity(w.id).getWorld() : Bukkit.getWorlds().get(0);
                        l = loc(world, a, 3);
                    } else {
                        l = s == null ? null : s.storage(a.get(3));
                        if (l == null) throw new ApiError("No storage called " + a.get(3) + ".");
                    }
                    if (!(l.getBlock().getState() instanceof Container)) throw new ApiError("No chest or barrel at " + Items.xyz(l.getBlock()) + ".");
                    l = l.getBlock().getLocation();
                }
                if (op.equals("chest")) w.chest = l;
                else w.pickup = l;
                w.rescan();
            }
            case "home", "workstation" -> {
                need(a, 4, "worker <name> " + op + " <x y z|none>");
                Location l = null;
                if (!a.get(3).equalsIgnoreCase("none")) {
                    need(a, 6, "worker <name> " + op + " x y z");
                    World world = s != null ? world(s) : Bukkit.getWorlds().get(0);
                    Block b = loc(world, a, 3).getBlock();
                    if (op.equals("home")) {
                        if (!(b.getBlockData() instanceof org.bukkit.block.data.type.Bed bed)) throw new ApiError("No bed at " + Items.xyz(b) + ".");
                        if (bed.getPart() == org.bukkit.block.data.type.Bed.Part.FOOT) b = b.getRelative(bed.getFacing());
                    }
                    l = b.getLocation();
                }
                if (op.equals("home")) w.home = l;
                else w.workstation = l;
            }
            case "join" -> {
                need(a, 4, "worker <name> join <settlement>");
                Settlement to = plugin.settlements().get(a.get(3));
                if (to == null) throw new ApiError("No settlement called " + a.get(3) + ".");
                if (!to.name.equalsIgnoreCase(w.settlement)) w.zones.clear();
                w.settlement = to.name;
                w.rescan();
            }
            case "equip" -> {
                if (!(sender instanceof Player p)) throw new ApiError("equip has to be run by a player holding the item.");
                if (!(Bukkit.getEntity(w.id) instanceof Villager v) || v.getWorld() != p.getWorld()
                        || v.getLocation().distanceSquared(p.getLocation()) > 6 * 6) {
                    throw new ApiError(w.name + " must be within 6 blocks of you.");
                }
                String problem = plugin.equipListener().give(p, v);
                if (problem != null) throw new ApiError(problem);
                o.addProperty("jobs", plugin.describeJobs(v));
            }
            default -> throw new ApiError("Unknown worker action " + op + ".");
        }
        plugin.registry().markDirty();
        o.add("worker", worker(w));
        return o;
    }

    /** manager <s> <player|none>: that player gets SETTLE_EVENT lines for problems and finished tasks. */
    private JsonObject manager(List<String> a) {
        need(a, 3, "manager <settlement> <player|none>");
        Settlement s = settlement(a, 1);
        s.manager = a.get(2).equalsIgnoreCase("none") ? null : a.get(2);
        plugin.settlements().markDirty();
        JsonObject o = ok();
        o.addProperty("manager", s.manager);
        return o;
    }

    // ------------------------------------------------------------------ helpers

    private static final class ApiError extends RuntimeException {
        ApiError(String m) {
            super(m, null, false, false);
        }
    }

    private void done(Settlement s) {
        plugin.settlements().markDirty();
        for (Worker w : workersOf(s)) w.nextScan.clear();
    }

    private String zoneFor(Settlement s, Building b, String zone) {
        Settlement.Zone z = s.zone(zone);
        if (z == null) throw new ApiError("No zone called " + zone + ".");
        if (b.type.zoneType() == null) throw new ApiError("Only lumberyards and farms link to a zone.");
        if (b.type.zoneType() != z.type()) throw new ApiError("A " + b.type.id() + " links to a " + b.type.zoneType().name().toLowerCase() + " zone.");
        return z.name();
    }

    private Building building(Settlement s, String n) {
        Building b = s.building(n);
        if (b == null) throw new ApiError("No building called " + n + " in " + s.name + ".");
        return b;
    }

    private static BuildingType type(String t) {
        BuildingType bt = BuildingType.parse(t);
        if (bt == null) throw new ApiError("Building type must be house, warehouse, workshop, lumberyard, farm or townhall.");
        return bt;
    }

    private Settlement settlement(List<String> a, int i) {
        if (a.size() <= i) throw new ApiError("Name a settlement.");
        Settlement s = plugin.settlements().get(a.get(i));
        if (s == null) throw new ApiError("No settlement called " + a.get(i) + ".");
        return s;
    }

    private static World world(Settlement s) {
        World w = Bukkit.getWorld(s.world);
        if (w == null) throw new ApiError("World " + s.world + " isn't loaded.");
        return w;
    }

    private static Location loc(World world, List<String> a, int i) {
        return new Location(world, number(a.get(i), "x"), number(a.get(i + 1), "y"), number(a.get(i + 2), "z"));
    }

    private static long number(String s, String what) {
        try {
            return (long) Math.floor(Double.parseDouble(s));
        } catch (NumberFormatException e) {
            throw new ApiError(what + " must be a number, not " + s + ".");
        }
    }

    private static String name(String n, int max) {
        if (!n.matches("[A-Za-z0-9_-]{1," + max + "}")) throw new ApiError("Names use letters, numbers, - or _ (up to " + max + ").");
        return n;
    }

    private static void need(List<String> a, int n, String usage) {
        if (a.size() < n) throw new ApiError("Usage: /settle api " + usage);
    }

    private List<Worker> workersOf(Settlement s) {
        List<Worker> out = new ArrayList<>();
        for (Worker w : plugin.registry().all()) if (s.name.equalsIgnoreCase(w.settlement)) out.add(w);
        return out;
    }

    private static String key(Material m) {
        return m.getKey().getKey();
    }

    private static JsonObject xyz(Number x, Number y, Number z) {
        JsonObject o = new JsonObject();
        o.addProperty("x", x);
        if (y != null) o.addProperty("y", y);
        o.addProperty("z", z);
        return o;
    }

    private static JsonObject pos(Location l) {
        return xyz(l.getBlockX(), l.getBlockY(), l.getBlockZ());
    }

    private static JsonArray blocks(List<Block> bs) {
        JsonArray arr = new JsonArray();
        for (Block b : bs) arr.add(pos(b.getLocation()));
        return arr;
    }

    private static JsonArray strings(Iterable<String> ss) {
        JsonArray arr = new JsonArray();
        for (String s : ss) arr.add(s);
        return arr;
    }

    private static JsonObject ok() {
        JsonObject o = new JsonObject();
        o.addProperty("ok", true);
        return o;
    }

    private static JsonObject error(String m) {
        JsonObject o = new JsonObject();
        o.addProperty("ok", false);
        o.addProperty("error", m);
        return o;
    }

    private static void send(CommandSender to, String id, JsonObject o) {
        if (id != null) o.addProperty("id", id);
        String json = o.toString();
        if (json.length() <= CHUNK) {
            to.sendMessage(Component.text("SETTLE_API " + json));
            return;
        }
        int n = (json.length() + CHUNK - 1) / CHUNK;
        for (int i = 0; i < n; i++) {
            String part = json.substring(i * CHUNK, Math.min(json.length(), (i + 1) * CHUNK));
            to.sendMessage(Component.text("SETTLE_API_PART " + (i + 1) + "/" + n + " " + (id == null ? "-" : id) + " " + part));
        }
    }
}
