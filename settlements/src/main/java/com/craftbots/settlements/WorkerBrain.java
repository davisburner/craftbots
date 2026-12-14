package com.craftbots.settlements;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Container;
import org.bukkit.block.Lidded;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Villager;
import org.bukkit.entity.memory.MemoryKey;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static com.craftbots.settlements.EventReporter.Kind;

/**
 * Runs every worker every half second. Shared by all jobs:
 *
 *   pick a job that has work (swap in its tool) -> walk there -> job works
 *   -> pick up drops -> repeat until carrying enough -> walk to chest -> deposit
 *
 * Which jobs a villager can do depends only on the items it has (brief section 04).
 * Plain game logic, no language model.
 */
public final class WorkerBrain {

    public static final int CYCLE_TICKS = 10;

    private static final int STUCK_CYCLES = 8;        // 4 s without moving counts as stuck
    private static final int MAX_NUDGES = 4;
    private static final int TRAVEL_TIMEOUT = 240;    // 2 minutes
    private static final int COLLECT_TIMEOUT = 30;    // 15 s
    private static final int BLOCKED_RETRY = 60;      // 30 s

    private static final BlockFace[] SIDES = {BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST};

    private final SettlementsPlugin plugin;
    /** In priority order: farming first (ripe crops can't wait), hauling last. */
    private final List<Job> jobs;
    private final SupplyJob supply;

    public WorkerBrain(SettlementsPlugin plugin) {
        this.plugin = plugin;
        this.jobs = List.of(
                new FarmJob(plugin, this),
                new LumberJob(plugin, this),
                DigJob.miner(plugin, this),
                DigJob.digger(plugin, this),
                new CourierJob(plugin, this),
                new CraftJob(plugin, this),
                new SmeltJob(plugin, this),
                new BuildJob(plugin, this));
        this.supply = new SupplyJob(plugin, this);
    }

    public Job job(String id) {
        for (Job j : jobs) if (j.id().equals(id)) return j;
        return null;
    }

    /** The player took this item back: stop fetching replacements for the jobs it unlocked. */
    public void forgetSkillsFor(Worker w, Material m) {
        for (Job j : jobs) {
            if (j.toolTag() != null && j.toolTag().isTagged(m) && w.skills.remove(j.id())) plugin.registry().markDirty();
        }
    }

    public SettlementsPlugin plugin() {
        return plugin;
    }

    // ------------------------------------------------------------------ main tick

    public void tick(Worker w) {
        Entity e = Bukkit.getEntity(w.id);
        if (!(e instanceof Villager v) || !v.isValid()) {
            if (!w.reportedUnloaded) {
                w.reportedUnloaded = true;
                plugin.getLogger().info("[" + w.name + "] is not loaded right now; pausing until its chunk loads.");
            }
            return;
        }
        w.reportedUnloaded = false;

        restoreHandIfCleared(v, w);

        if (!w.enabled) {
            setState(v, w, WorkerState.IDLE);
            return;
        }
        findHome(v, w);
        if (w.home != null && isNight(v) && plugin.getConfig().getBoolean("rest-at-night", true)) {
            rest(v, w);
            return;
        }
        if (w.state == WorkerState.RESTING) setState(v, w, WorkerState.IDLE);
        if (deliveryFor(w) == null) {
            setState(v, w, WorkerState.UNASSIGNED);
            plugin.reporter().report(w, Kind.PROBLEM, "NOT_ASSIGNED",
                    "I need a chest to deliver to. Look at one and type /worker chest, or register a warehouse.", v.getLocation());
            return;
        }
        if (v.isSleeping()) v.wakeup();

        if (w.state != WorkerState.COLLECTING && w.state != WorkerState.DEPOSITING) {
            pickUpNearby(v, w, 1.6);
        }

        if (w.cooldown > 0) {
            w.cooldown--;
            return;
        }

        switch (w.state) {
            case TRAVELING -> doTravel(v, w);
            case WORKING -> doWork(v, w);
            case COLLECTING -> doCollect(v, w);
            case TRANSPORTING -> doHaul(v, w);
            case DEPOSITING -> doDeposit(v, w);
            default -> decide(v, w); // IDLE, UNASSIGNED, AWAITING_EQUIPMENT, BLOCKED
        }
    }

    // ------------------------------------------------------------------ capabilities

    /** Jobs this villager has the items for, whether or not they are fully set up. */
    public List<Job> equippedJobs(Villager v) {
        List<Job> out = new ArrayList<>();
        for (Job j : jobs) {
            if (j.equipped(this, v)) out.add(j);
        }
        return out;
    }

    public boolean hasTool(Villager v, Job j) {
        if (j.toolTag() == null) return false;
        if (Items.is(v.getEquipment().getItemInMainHand(), j.toolTag())) return true;
        for (ItemStack it : v.getInventory().getContents()) {
            if (Items.is(it, j.toolTag())) return true;
        }
        return false;
    }

    public static boolean hasItem(Villager v, Material... types) {
        for (Material m : types) {
            if (v.getEquipment().getItemInMainHand().getType() == m) return true;
            for (ItemStack it : v.getInventory().getContents()) {
                if (!Items.isEmpty(it) && it.getType() == m && !Items.isProduct(it)) return true;
            }
        }
        return false;
    }

    /** Put the job's tool in the villager's hand, swapping the current one into its inventory. */
    private boolean equipTool(Villager v, Worker w, Job job) {
        if (job.toolTag() == null) return true;
        ItemStack hand = v.getEquipment().getItemInMainHand();
        if (Items.is(hand, job.toolTag())) return true;
        Inventory inv = v.getInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack it = inv.getItem(i);
            if (Items.is(it, job.toolTag())) {
                inv.setItem(i, Items.isEmpty(hand) ? null : hand);
                v.getEquipment().setItemInMainHand(it);
                v.getEquipment().setItemInMainHandDropChance(1.0f);
                w.handBackup = it.clone();
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ deciding

    private void decide(Villager v, Worker w) {
        if (shouldDeposit(v, w)) {
            setState(v, w, WorkerState.TRANSPORTING);
            return;
        }
        List<Job> equipped = equippedJobs(v);
        long now = System.currentTimeMillis();
        for (Job j : equipped) {
            if (j.toolTag() != null && w.skills.add(j.id())) plugin.registry().markDirty();
        }
        // Restock from storage: a replacement tool, seeds, saplings.
        if (now >= w.nextScan.getOrDefault(supply.id(), 0L)) {
            List<SupplyJob.Want> needs = supplyNeeds(v, w, equipped);
            if (!needs.isEmpty()) {
                Block src = Storage.mostOf(Storage.sources(w), m -> needs.stream().anyMatch(n -> n.match().test(m)));
                if (src != null) {
                    w.clearTarget();
                    w.job = supply;
                    w.target = src;
                    w.wants = needs;
                    setState(v, w, WorkerState.TRAVELING);
                    return;
                }
            }
            w.nextScan.put(supply.id(), now + 30_000L);
        }
        if (equipped.isEmpty()) {
            v.getPathfinder().stopPathfinding();
            setState(v, w, WorkerState.AWAITING_EQUIPMENT);
            plugin.reporter().report(w, Kind.PROBLEM, "NEEDS_EQUIPMENT",
                    "Give me a tool (axe, hoe, pickaxe or shovel), a chest, a crafting table, a furnace or a brick: sneak + right-click me with it.", v.getLocation());
            return;
        }
        List<String> missing = new ArrayList<>();
        for (Job job : equipped) {
            String need = job.missing(v, w);
            if (need != null) {
                missing.add(job.description() + " needs " + need);
                continue;
            }
            if (now < w.nextScan.getOrDefault(job.id(), 0L)) continue;
            Block target = job.findTarget(v, w);
            if (target == null) {
                w.nextScan.put(job.id(), now + job.idleSeconds() * 1000L);
                continue;
            }
            if (!equipTool(v, w, job)) continue;
            w.clearTarget();
            w.job = job;
            w.target = target;
            setState(v, w, WorkerState.TRAVELING);
            return;
        }
        if (depositable(v, w) > 0) {
            setState(v, w, WorkerState.TRANSPORTING);
            return;
        }
        if (!missing.isEmpty() && missing.size() == equipped.size()) {
            setState(v, w, WorkerState.UNASSIGNED);
            plugin.reporter().report(w, Kind.PROBLEM, "NOT_ASSIGNED", "Can't start: " + String.join("; ", missing) + ".", v.getLocation());
            return;
        }
        setState(v, w, WorkerState.IDLE);
        plugin.reporter().report(w, Kind.TASK_COMPLETE, "AREA_CLEARED",
                "Nothing to do right now. I'll keep checking.", v.getLocation());
        // Wait at the workstation (or its workplace, or the town hall) instead of wandering.
        Location wait = idleSpot(w);
        if (wait != null && wait.getWorld() == v.getWorld() && !isNear(v, wait.getBlock(), 2.5, 2.5)) {
            w.phaseCycles++;
            Location dest = standSpotNear(wait.getBlock());
            if (dest == null) dest = wait.clone().add(0.5, 1, 0.5);
            if (move(v, w, dest) == Move.GAVE_UP || w.phaseCycles > TRAVEL_TIMEOUT) w.resetMovement();
        }
    }

    // ------------------------------------------------------------------ buildings (Phase 7)

    /** The building whose zone this worker works in (lumberyard or farm), for the given job or any. */
    public Building workplace(Worker w, Job job) {
        Settlement s = plugin.settlements().get(w.settlement);
        if (s == null) return null;
        ZoneType want = job == null ? null : ZoneType.forJob(job.id());
        for (String zn : w.zones) {
            Settlement.Zone z = s.zone(zn);
            if (z == null || (want != null && z.type() != want)) continue;
            Building b = s.buildingForZone(z.name());
            if (b != null) return b;
        }
        return null;
    }

    /**
     * Where this worker delivers: its own chest if it has one, else a chest in the lumberyard
     * or farm linked to its zone, else a warehouse chest with room. Null if none.
     */
    public Location deliveryFor(Worker w) {
        if (w.chest != null) return w.chest;
        Settlement s = plugin.settlements().get(w.settlement);
        if (s == null) return null;
        Location here = Bukkit.getEntity(w.id) instanceof Villager v ? v.getLocation() : null;
        if (!(w.job instanceof CourierJob)) {
            Building wp = workplace(w, w.job);
            if (wp != null) {
                Block c = nearestWithRoom(wp.containers(), here);
                if (c != null) return c.getLocation();
            }
        }
        List<Block> all = new ArrayList<>();
        for (Building b : s.buildings(BuildingType.WAREHOUSE)) all.addAll(b.containers());
        Block c = nearestWithRoom(all, here);
        return c == null ? null : c.getLocation();
    }

    private static Block nearestWithRoom(List<Block> blocks, Location here) {
        Block best = null;
        double bestD = Double.MAX_VALUE;
        for (Block b : blocks) {
            Inventory inv = Storage.inv(b);
            if (inv == null || inv.firstEmpty() == -1) continue;
            double d = here == null || here.getWorld() != b.getWorld() ? 0 : b.getLocation().distanceSquared(here);
            if (d < bestD) {
                bestD = d;
                best = b;
            }
        }
        return best;
    }

    /** Where to wait when idle: workstation, else its lumberyard/farm, else the town hall. */
    private Location idleSpot(Worker w) {
        if (w.workstation != null) return w.workstation;
        Building wp = workplace(w, null);
        Settlement s = plugin.settlements().get(w.settlement);
        if (wp == null && s != null && !s.buildings(BuildingType.TOWNHALL).isEmpty()) wp = s.buildings(BuildingType.TOWNHALL).get(0);
        if (wp == null) return null;
        org.bukkit.World world = Bukkit.getWorld(wp.box.world());
        return world == null ? null : wp.gatherPoint(world);
    }

    /** Give a worker without a bed a free bed in one of the settlement's houses. */
    private void findHome(Villager v, Worker w) {
        if (w.home != null && org.bukkit.Tag.BEDS.isTagged(w.home.getBlock().getType())) return;
        long now = System.currentTimeMillis();
        if (now < w.nextScan.getOrDefault("home", 0L)) return;
        w.nextScan.put("home", now + 20_000L);
        Settlement s = plugin.settlements().get(w.settlement);
        if (s == null) return;
        java.util.Set<Block> taken = new java.util.HashSet<>();
        for (Worker o : plugin.registry().all()) if (o != w && o.home != null) taken.add(o.home.getBlock());
        for (Building house : s.buildings(BuildingType.HOUSE)) {
            for (Block bed : house.beds()) {
                if (taken.contains(bed)) continue;
                boolean hadHome = w.home != null;
                w.home = bed.getLocation();
                plugin.registry().markDirty();
                plugin.reporter().report(w, Kind.INFO, "MOVED_IN", (hadHome ? "My old bed is gone, so I moved" : "I moved")
                        + " into " + house.name + " (bed at " + Items.xyz(bed) + ").", bed.getLocation());
                return;
            }
        }
    }

    /** Tools it is missing for jobs it had (shown in /settle info), or null. */
    public String wants(Worker w) {
        if (!(Bukkit.getEntity(w.id) instanceof Villager v)) return null;
        List<String> out = new ArrayList<>();
        for (String id : w.skills) {
            Job j = job(id);
            if (j == null || j.toolTag() == null || hasTool(v, j)) continue;
            String t = j.toolTag() == org.bukkit.Tag.ITEMS_AXES ? "axe" : j.toolTag() == org.bukkit.Tag.ITEMS_HOES ? "hoe"
                    : j.toolTag() == org.bukkit.Tag.ITEMS_PICKAXES ? "pickaxe" : j.toolTag() == org.bukkit.Tag.ITEMS_SHOVELS ? "shovel" : j.id();
            if (!out.contains(t)) out.add(t);
        }
        if (out.isEmpty() && equippedJobs(v).isEmpty()) out.add("a tool, chest, crafting table, furnace or brick");
        return out.isEmpty() ? null : String.join(", ", out);
    }

    /** What this worker should fetch from storage before working. */
    private List<SupplyJob.Want> supplyNeeds(Villager v, Worker w, List<Job> equipped) {
        List<SupplyJob.Want> out = new ArrayList<>();
        for (String id : w.skills) {
            Job j = job(id);
            if (j == null || j.toolTag() == null || hasTool(v, j)) continue;
            out.add(new SupplyJob.Want("tool for " + j.description(), j.toolTag()::isTagged, 1));
        }
        if (v.getInventory().firstEmpty() == -1) return out;
        for (Job j : equipped) {
            if (j instanceof FarmJob && w.areaFor(j) != null) {
                int have = countOf(v, Items::isSeed);
                int keep = plugin.getConfig().getInt("keep-seeds", 16);
                if (have < 4) out.add(new SupplyJob.Want("seeds", Items::isSeed, keep - have));
            }
            if (j instanceof LumberJob && w.areaFor(j) != null && plugin.getConfig().getBoolean("replant", true)) {
                int have = countOf(v, m -> org.bukkit.Tag.ITEMS_SAPLINGS.isTagged(m));
                int keep = plugin.getConfig().getInt("keep-saplings", 16);
                if (have < 2) out.add(new SupplyJob.Want("saplings", m -> org.bukkit.Tag.ITEMS_SAPLINGS.isTagged(m), keep - have));
            }
        }
        return out;
    }

    private static int countOf(Villager v, java.util.function.Predicate<Material> want) {
        return Storage.count(v.getInventory(), want);
    }

    // ------------------------------------------------------------------ resting

    public static boolean isNight(Villager v) {
        long t = v.getWorld().getTime();
        return t >= 12500 && t < 23500;
    }

    /** Night: walk to its bed and sleep there. Work resumes in the morning. */
    private void rest(Villager v, Worker w) {
        if (w.state != WorkerState.RESTING) {
            v.getPathfinder().stopPathfinding();
            w.clearTarget();
            w.job = null;
            v.setMemory(MemoryKey.HOME, w.home.clone());
            setState(v, w, WorkerState.RESTING);
        }
        if (v.isSleeping()) return;
        Block bed = w.home.getBlock();
        if (!org.bukkit.Tag.BEDS.isTagged(bed.getType())) {
            plugin.reporter().report(w, Kind.PROBLEM, "HOME_MISSING",
                    "My bed at " + Items.xyz(bed) + " is gone. Set a new one with /worker home.", v.getLocation());
            return;
        }
        if (isNear(v, bed, 2.0, 2.0)) {
            v.sleep(w.home.clone());
            return;
        }
        w.phaseCycles++;
        Location dest = standSpotNear(bed);
        if (dest == null) dest = w.home.clone().add(0.5, 0, 0.5);
        if (move(v, w, dest) == Move.GAVE_UP || w.phaseCycles > TRAVEL_TIMEOUT) {
            w.resetMovement();
            plugin.reporter().report(w, Kind.PROBLEM, "HOME_UNREACHABLE",
                    "I can't reach my bed at " + Items.xyz(bed) + ".", v.getLocation());
        }
    }

    private boolean shouldDeposit(Villager v, Worker w) {
        int n = depositable(v, w);
        if (n == 0) return false;
        if (w.job != null && w.job.depositEagerly()) return true;
        return n >= plugin.getConfig().getInt("deposit-threshold", 32) || v.getInventory().firstEmpty() == -1;
    }

    /** Items it would hand in: everything except tools, the courier's chest, and kept seeds/saplings. */
    private int depositable(Villager v, Worker w) {
        Map<Material, Integer> keep = new HashMap<>();
        int n = 0;
        for (ItemStack it : v.getInventory().getContents()) {
            if (Items.isEmpty(it)) continue;
            if (Items.isProduct(it)) {
                n += it.getAmount(); // made for storage: always delivered
                continue;
            }
            int k = keep.computeIfAbsent(it.getType(), m -> keepAmount(v, w, m));
            int give = Math.max(0, it.getAmount() - k);
            keep.put(it.getType(), Math.max(0, k - it.getAmount()));
            n += give;
        }
        return n;
    }

    private int keepAmount(Villager v, Worker w, Material m) {
        if (Items.isTool(m)) {
            // Keep tools its jobs use (axe, hoe, pickaxe, shovel); hand in anything else, like swords.
            for (Job j : jobs) if (j.toolTag() != null && j.toolTag().isTagged(m)) return Integer.MAX_VALUE;
            return 0;
        }
        // Never hand in the item that gives it a job (chest, crafting table, furnace).
        int k = Items.isJobItem(m) ? 1 : 0;
        for (Job j : equippedJobs(v)) k = Math.max(k, j.keepFor(w, plugin, m));
        return k;
    }

    // ------------------------------------------------------------------ traveling and working

    private void doTravel(Villager v, Worker w) {
        Job job = w.job;
        Block target = w.target;
        if (job == null || target == null) {
            w.clearTarget();
            setState(v, w, WorkerState.IDLE);
            return;
        }
        if (job.inReach(v, target)) {
            v.getPathfinder().stopPathfinding();
            if (!job.arrive(v, w)) {
                w.clearTarget();
                setState(v, w, WorkerState.IDLE);
                return;
            }
            setState(v, w, WorkerState.WORKING);
            return;
        }
        w.phaseCycles++;
        Location dest = job.standSpot(w, target);
        if (dest == null) dest = target.getLocation().add(0.5, 0, 0.5);
        if (move(v, w, dest) == Move.GAVE_UP || w.phaseCycles > TRAVEL_TIMEOUT) {
            w.skipped.add(target);
            plugin.reporter().report(w, Kind.PROBLEM, "UNREACHABLE",
                    "I can't reach " + Items.xyz(target) + ", so I'm skipping it.", target.getLocation());
            w.clearTarget();
            setState(v, w, WorkerState.IDLE);
        }
    }

    private void doWork(Villager v, Worker w) {
        Job job = w.job;
        if (job == null) {
            setState(v, w, WorkerState.IDLE);
            return;
        }
        ItemStack tool = v.getEquipment().getItemInMainHand();
        if (job.toolTag() != null && !Items.is(tool, job.toolTag())) {
            w.clearTarget();
            setState(v, w, WorkerState.IDLE);
            return;
        }
        if (job.work(v, w, tool) == Job.Step.DONE) {
            if (job.collectsDrops()) {
                setState(v, w, WorkerState.COLLECTING);
                w.cooldown = 2; // let the drops land
            } else {
                setState(v, w, WorkerState.IDLE);
            }
        }
    }

    /** Use one point of the held tool. Returns false (and reports) if it broke. */
    public boolean wearTool(Villager v, Worker w) {
        Material type = v.getEquipment().getItemInMainHand().getType();
        v.damageItemStack(EquipmentSlot.HAND, 1);
        ItemStack after = v.getEquipment().getItemInMainHand();
        if (!Items.isEmpty(after)) {
            w.handBackup = after.clone();
            return true;
        }
        w.handBackup = null;
        plugin.registry().markDirty();
        w.clearTarget();
        setState(v, w, WorkerState.IDLE);
        plugin.reporter().report(w, Kind.PROBLEM, "TOOL_BROKE",
                "My " + Items.pretty(type) + " broke. Give me a new one, or put one in storage and I'll fetch it.", v.getLocation());
        return false;
    }

    // ------------------------------------------------------------------ collecting

    private void doCollect(Villager v, Worker w) {
        w.phaseCycles++;
        pickUpNearby(v, w, 1.6);
        Job job = w.job;
        if (v.getInventory().firstEmpty() == -1) {
            if (job != null) job.afterCollect(v, w);
            setState(v, w, WorkerState.TRANSPORTING);
            return;
        }
        Location center = w.target != null ? w.target.getLocation().add(0.5, 0, 0.5) : v.getLocation();
        List<Item> items = wantedItemsNear(center, w, 8, 24);
        if (items.isEmpty() || w.phaseCycles > COLLECT_TIMEOUT) {
            pickUpNearby(v, w, 3.0); // anything caught in nearby leaves
            if (job != null) job.afterCollect(v, w);
            setState(v, w, WorkerState.IDLE);
            return;
        }
        Location here = v.getLocation();
        items.sort(Comparator.comparingDouble(i -> horizontalDistSq(i.getLocation(), here)));
        move(v, w, items.get(0).getLocation());
    }

    private void pickUpNearby(Villager v, Worker w, double radius) {
        for (Item item : wantedItemsNear(v.getLocation(), w, radius, 12)) {
            ItemStack stack = item.getItemStack();
            int before = stack.getAmount();
            Map<Integer, ItemStack> left = v.getInventory().addItem(stack.clone());
            int leftover = left.values().stream().mapToInt(ItemStack::getAmount).sum();
            if (leftover >= before) continue; // no room
            v.playPickupItemAnimation(item, before - leftover);
            if (leftover == 0) {
                item.remove();
            } else {
                ItemStack rest = stack.clone();
                rest.setAmount(leftover);
                item.setItemStack(rest);
            }
        }
    }

    /** Dropped items this worker's jobs care about, inside (or just outside) its work area. */
    private List<Item> wantedItemsNear(Location center, Worker w, double horizontal, double vertical) {
        List<Item> out = new ArrayList<>();
        List<WorkArea> areas = w.allAreas();
        if (center.getWorld() == null || areas.isEmpty()) return out;
        Entity self = Bukkit.getEntity(w.id);
        if (!(self instanceof Villager v)) return out;
        List<Job> equipped = equippedJobs(v);
        for (Entity e : center.getWorld().getNearbyEntities(center, horizontal, vertical, horizontal)) {
            if (!(e instanceof Item item) || !item.isValid()) continue;
            if (horizontalDistSq(item.getLocation(), center) > horizontal * horizontal) continue;
            boolean inside = false;
            for (WorkArea a : areas) {
                if (a.containsColumn(item.getLocation(), 3)) {
                    inside = true;
                    break;
                }
            }
            if (!inside) continue;
            Material m = item.getItemStack().getType();
            for (Job j : equipped) {
                if (j.wantsItem(w, m)) {
                    out.add(item);
                    break;
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ hauling and depositing

    private void doHaul(Villager v, Worker w) {
        Location to = deliveryFor(w);
        if (to == null) {
            block(v, w, "STORAGE_FULL", "There's no chest with room to deliver to.");
            return;
        }
        Block chest = to.getBlock();
        if (!(chest.getState() instanceof Container)) {
            block(v, w, "STORAGE_MISSING", "My chest at " + Items.xyz(chest) + " is gone. Set a new one with /worker chest.");
            return;
        }
        if (isNear(v, chest, 2.5, 2.5)) {
            v.getPathfinder().stopPathfinding();
            setState(v, w, WorkerState.DEPOSITING);
            return;
        }
        w.phaseCycles++;
        Location dest = standSpotNear(chest);
        if (dest == null) dest = chest.getLocation().add(0.5, 1, 0.5);
        if (move(v, w, dest) == Move.GAVE_UP || w.phaseCycles > TRAVEL_TIMEOUT) {
            block(v, w, "STORAGE_UNREACHABLE", "I can't reach my chest at " + Items.xyz(chest) + ".");
        }
    }

    private void doDeposit(Villager v, Worker w) {
        Location to = deliveryFor(w);
        if (to == null) {
            block(v, w, "STORAGE_FULL", "There's no chest with room to deliver to.");
            return;
        }
        Block block = to.getBlock();
        if (!(block.getState() instanceof Container container)) {
            block(v, w, "STORAGE_MISSING", "My chest at " + Items.xyz(block) + " is gone. Set a new one with /worker chest.");
            return;
        }
        v.lookAt(block.getLocation().add(0.5, 0.5, 0.5));
        animateLid(block);

        Inventory chestInv = container.getInventory();
        Inventory mine = v.getInventory();
        Map<Material, Integer> keepLeft = new HashMap<>();
        Map<String, Integer> delivered = new TreeMap<>();
        boolean full = false;

        for (int i = 0; i < mine.getSize(); i++) {
            ItemStack it = mine.getItem(i);
            if (Items.isEmpty(it)) continue;
            boolean product = Items.isProduct(it);
            int keepHere = 0;
            if (!product) {
                int keep = keepLeft.computeIfAbsent(it.getType(), m -> keepAmount(v, w, m));
                keepHere = Math.min(keep, it.getAmount());
                keepLeft.put(it.getType(), keep == Integer.MAX_VALUE ? keep : keep - keepHere);
            }
            int offered = it.getAmount() - keepHere;
            if (offered <= 0) continue;
            ItemStack give = Items.unmark(it);
            give.setAmount(offered);
            int leftover = chestInv.addItem(give).values().stream().mapToInt(ItemStack::getAmount).sum();
            int moved = offered - leftover;
            if (moved > 0) {
                delivered.merge(Items.pretty(it.getType()), moved, Integer::sum);
                int remain = it.getAmount() - moved;
                if (remain <= 0) {
                    mine.setItem(i, null);
                } else {
                    it.setAmount(remain);
                    mine.setItem(i, it);
                }
            }
            if (leftover > 0) full = true;
        }

        if (!delivered.isEmpty()) {
            StringBuilder sb = new StringBuilder("Delivered ");
            delivered.forEach((k, n) -> sb.append(n).append(' ').append(k).append(", "));
            sb.setLength(sb.length() - 2);
            sb.append('.');
            plugin.reporter().report(w, Kind.TASK_COMPLETE, "DEPOSITED", sb.toString(), block.getLocation());
        }
        w.actionsThisTrip = 0;
        if (full) {
            block(v, w, "STORAGE_FULL", "My chest at " + Items.xyz(block) + " is full. Empty it or give me a new chest.");
        } else {
            w.job = null;
            setState(v, w, WorkerState.IDLE);
        }
    }

    public void animateLid(Block block) {
        if (block.getState() instanceof Lidded lid) {
            lid.open();
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (block.getState() instanceof Lidded l) l.close();
            }, 30L);
        }
    }

    public void block(Villager v, Worker w, String type, String message) {
        v.getPathfinder().stopPathfinding();
        setState(v, w, WorkerState.BLOCKED);
        w.cooldown = BLOCKED_RETRY;
        plugin.reporter().report(w, Kind.PROBLEM, type, message + " I'll try again in 30 seconds.", v.getLocation());
    }

    // ------------------------------------------------------------------ movement

    private enum Move { MOVING, GAVE_UP }

    /**
     * Walk with Minecraft's own pathfinder. The goal is re-sent every cycle because
     * the villager's built-in brain sometimes picks its own walk targets.
     * If the villager stops making progress, it gets a small hop toward the goal.
     */
    private Move move(Villager v, Worker w, Location dest) {
        Location here = v.getLocation();
        if (dest.getWorld() == null || !dest.getWorld().equals(here.getWorld())) return Move.GAVE_UP;
        if (v.isSleeping()) v.wakeup();
        v.getPathfinder().setCanOpenDoors(true); // e.g. out of a house it just built
        v.getPathfinder().setCanPassDoors(true);
        v.getPathfinder().moveTo(dest, plugin.getConfig().getDouble("walk-speed", 0.7));

        if (w.lastPos != null && w.lastPos.getWorld() == here.getWorld()
                && w.lastPos.distanceSquared(here) < 0.05) {
            w.stuckCycles++;
        } else {
            w.stuckCycles = 0;
        }
        w.lastPos = here.clone();

        if (w.stuckCycles >= STUCK_CYCLES) {
            w.stuckCycles = 0;
            w.nudges++;
            if (w.nudges > MAX_NUDGES || !plugin.getConfig().getBoolean("allow-nudge", true)) return Move.GAVE_UP;
            nudgeToward(v, dest);
        }
        return Move.MOVING;
    }

    private void nudgeToward(Villager v, Location dest) {
        Location here = v.getLocation();
        double dx = dest.getX() - here.getX();
        double dz = dest.getZ() - here.getZ();
        double dist = Math.sqrt(dx * dx + dz * dz);
        World world = here.getWorld();
        int tx, tz;
        if (dist < 0.5) {
            // Right below or above the goal (e.g. down in a pit): try straight up/down.
            tx = here.getBlockX();
            tz = here.getBlockZ();
        } else {
            double step = Math.min(3.0, dist);
            tx = (int) Math.floor(here.getX() + dx / dist * step);
            tz = (int) Math.floor(here.getZ() + dz / dist * step);
        }
        int[] offsets = dest.getY() > here.getY() ? new int[]{1, 0, 2, 3, -1, -2, -3}
                : dest.getY() < here.getY() - 2.5 ? new int[]{-1, -2, -3, -4, -5, -6, -7, -8, 0, 1} // stuck up high: hop down
                : new int[]{0, 1, -1, 2, -2, 3, -3};
        for (int off : offsets) {
            Block feet = world.getBlockAt(tx, here.getBlockY() + off, tz);
            if (isStandable(feet)) {
                Location to = feet.getLocation().add(0.5, 0, 0.5);
                to.setYaw(here.getYaw());
                v.teleport(to);
                return;
            }
        }
    }

    /** A spot next to (or on top of) a block where a villager can stand. */
    public static Location standSpotNear(Block target) {
        int[] dys = {0, -1, 1};
        for (int dy : dys) {
            for (BlockFace face : SIDES) {
                Block feet = target.getRelative(face).getRelative(0, dy, 0);
                if (isStandable(feet)) return feet.getLocation().add(0.5, 0, 0.5);
            }
        }
        Block top = target.getRelative(BlockFace.UP);
        if (isStandable(top)) return top.getLocation().add(0.5, 0, 0.5);
        return null;
    }

    public static boolean isStandable(Block feet) {
        return feet.isPassable() && !feet.isLiquid()
                && feet.getRelative(BlockFace.UP).isPassable()
                && feet.getRelative(BlockFace.DOWN).getType().isSolid();
    }

    public static boolean isNear(Villager v, Block b, double horizontal, double vertical) {
        Location here = v.getLocation();
        if (!b.getWorld().equals(here.getWorld())) return false;
        Location c = b.getLocation().add(0.5, 0, 0.5);
        return horizontalDistSq(c, here) <= horizontal * horizontal && Math.abs(c.getY() - here.getY()) <= vertical;
    }

    public static double horizontalDistSq(Location a, Location b) {
        double dx = a.getX() - b.getX();
        double dz = a.getZ() - b.getZ();
        return dx * dx + dz * dz;
    }

    // ------------------------------------------------------------------ helpers

    public void setState(Villager v, Worker w, WorkerState s) {
        if (w.state != s) {
            w.state = s;
            w.resetMovement();
        }
        String label = s == WorkerState.WORKING && w.job != null ? w.job.verb() : s.label;
        Component name = Component.text(w.name, NamedTextColor.GOLD)
                .append(Component.text(" - " + label, NamedTextColor.GRAY));
        if (!name.equals(v.customName())) {
            v.customName(name);
            v.setCustomNameVisible(true);
        }
    }

    private void restoreHandIfCleared(Villager v, Worker w) {
        if (w.handBackup != null && v.getEquipment().getItemInMainHand().isEmpty()) {
            // Vanilla villagers briefly hold trade items and then clear their hand. Put the tool back.
            v.getEquipment().setItemInMainHand(w.handBackup.clone());
        }
    }

    /** Take one of the given item from the villager's inventory. Returns the type taken, or null. */
    public static Material takeOne(Villager v, java.util.function.Predicate<Material> want, Material preferred) {
        Inventory inv = v.getInventory();
        int slot = preferred == null ? -1 : inv.first(preferred);
        if (slot < 0) {
            for (int i = 0; i < inv.getSize(); i++) {
                ItemStack it = inv.getItem(i);
                if (!Items.isEmpty(it) && want.test(it.getType())) {
                    slot = i;
                    break;
                }
            }
        }
        if (slot < 0) return null;
        ItemStack it = inv.getItem(slot);
        if (it == null) return null;
        Material type = it.getType();
        it.setAmount(it.getAmount() - 1);
        inv.setItem(slot, it.getAmount() <= 0 ? null : it);
        return type;
    }

    public static boolean has(Villager v, java.util.function.Predicate<Material> want) {
        for (ItemStack it : v.getInventory().getContents()) {
            if (!Items.isEmpty(it) && want.test(it.getType())) return true;
        }
        return false;
    }
}
