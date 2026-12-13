package com.craftbots.settlements;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayDeque;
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
    /** Copy of the held tool, only used to restore it if vanilla code clears the villager's hand. */
    public ItemStack handBackup;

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

    /** Forget scan timers and skipped targets, e.g. after the area changes. */
    public void rescan() {
        nextScan.clear();
        skipped.clear();
    }
}
