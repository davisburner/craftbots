package com.craftbots.settlements;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * One villager worker. The villager entity (its hand and its 8-slot inventory)
 * stays the real source of truth for items; this record only holds the job
 * assignment plus some runtime bookkeeping.
 */
public final class Worker {

    // ---- persisted ----
    public final UUID id;
    public String name;
    public UUID owner;
    public boolean enabled;
    public WorkArea area;
    public Location chest;              // where it delivers
    public Location pickup;             // couriers: where it collects from
    public String settlement;           // name of the settlement it belongs to, or null
    public final List<String> zones = new ArrayList<>(); // assigned zone names in that settlement
    public Location home;               // its bed
    public Location workstation;        // where it waits when there's nothing to do
    /** Copy of the held tool, only used to restore it if vanilla code clears the villager's hand. */
    public ItemStack handBackup;
    /** Jobs it has had the tool for. If the tool breaks it fetches a new one from storage. */
    public final Set<String> skills = new java.util.LinkedHashSet<>();

    // ---- runtime only ----
    public WorkerState state = WorkerState.UNASSIGNED;
    public Job job;                     // job being worked on right now
    public String lastReport = "";
    public Location pos1;               // area corners while they are being marked
    public Location pos2;
    public Block target;                // what the current job is walking to / working on
    public final Deque<Block> queue = new ArrayDeque<>();
    public int cooldown;                // cycles until the next action
    public int progress;                // work cycles spent on the current block
    public Location lastPos;
    public int stuckCycles;
    public int nudges;
    public int phaseCycles;             // cycles spent in the current phase
    public final Map<String, Long> nextScan = new HashMap<>();
    public final Set<Block> skipped = new HashSet<>();
    public final Set<Material> expectedDrops = new HashSet<>();
    public Block replantSpot;
    public Material replantSapling;
    public Material lastCrop;
    public int actionsThisTrip;
    public boolean reportedUnloaded;
    // production (Phase 5)
    public List<SupplyJob.Want> wants = List.of();   // what a supply trip is fetching
    public Recipes.CraftPlan craft;                  // what the crafter is making
    public String craftProblem;
    public final Set<Block> fetchedFrom = new HashSet<>();
    public int mode;                                 // job-specific step (fetch / craft / load / take)
    public Material smeltInput;
    public final Set<Material> keepTypes = new HashSet<>();
    public final Set<Material> buildMaterials = new HashSet<>(); // builder: what its site still needs

    public Worker(UUID id, String name) {
        this.id = id;
        this.name = name;
    }

    public void resetMovement() {
        lastPos = null;
        stuckCycles = 0;
        nudges = 0;
        phaseCycles = 0;
    }

    public void clearTarget() {
        target = null;
        queue.clear();
        progress = 0;
        resetMovement();
    }

    /** The area a job works in: an assigned zone of the right type, else the worker's own pos1/pos2 area. */
    public WorkArea areaFor(Job job) {
        ZoneType type = ZoneType.forJob(job.id());
        Settlement s = SettlementsPlugin.instance().settlements().get(settlement);
        if (type != null && s != null) {
            for (String zn : zones) {
                Settlement.Zone z = s.zone(zn);
                if (z != null && z.type() == type) return z.area();
            }
        }
        return area;
    }

    /** Every area this worker may work in (its own area plus all assigned zones). */
    public List<WorkArea> allAreas() {
        List<WorkArea> out = new ArrayList<>();
        if (area != null) out.add(area);
        Settlement s = SettlementsPlugin.instance().settlements().get(settlement);
        if (s != null) {
            for (String zn : zones) {
                Settlement.Zone z = s.zone(zn);
                if (z != null) out.add(z.area());
            }
        }
        return out;
    }

    /** Forget scan timers and skipped targets, e.g. after the area changes. */
    public void rescan() {
        nextScan.clear();
        skipped.clear();
    }
}
