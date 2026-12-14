package com.craftbots.settlements;

import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.entity.Villager;
import org.bukkit.inventory.ItemStack;

/**
 * One capability unlocked by an item (brief section 04). The shared WorkerBrain does
 * the walking, collecting and hauling; a Job only says what to work on and how.
 */
public interface Job {

    enum Step { CONTINUE, DONE }

    /** Short id used in logs and events, e.g. "lumber". */
    String id();

    /** Shown in /worker status, e.g. "harvest trees". */
    String description();

    /** Name-tag label while working, e.g. "Chopping". */
    String verb();

    /** The tool this job needs in hand, or null if none. */
    Tag<Material> toolTag();

    /** Does the villager carry the item that unlocks this job? Default: the job's tool, in hand or inventory. */
    default boolean equipped(WorkerBrain brain, Villager v) {
        return brain.hasTool(v, this);
    }

    /** Other requirements besides the tool (e.g. a chest item, a pickup chest). Report what is missing, or null if fine. */
    default String missing(Villager v, Worker w) {
        if (w.areaFor(this) != null) return null;
        ZoneType t = ZoneType.forJob(id());
        return "a work area (/worker assign <" + (t == null ? "zone" : t.name().toLowerCase()) + " zone>, or /worker pos1 and pos2)";
    }

    /** Should collected item of this type be picked up by this worker? */
    boolean wantsItem(Worker w, Material m);

    /** How many of this item to keep in the inventory instead of depositing. */
    default int keepAmount(SettlementsPlugin plugin, Material m) {
        return 0;
    }

    /** Like keepAmount, but may depend on what this worker is doing (crafter ingredients, smelter fuel). */
    default int keepFor(Worker w, SettlementsPlugin plugin, Material m) {
        return keepAmount(plugin, m);
    }

    /** Head to the chest as soon as anything is carried (couriers). */
    default boolean depositEagerly() {
        return false;
    }

    /** Seconds to wait before scanning again when nothing was found. */
    default int idleSeconds() {
        return 30;
    }

    /** Where to go next, or null when there is no work. */
    Block findTarget(Villager v, Worker w);

    /** How close the villager must get to the target. */
    default double reach() {
        return 2.5;
    }

    /** Close enough to start working? */
    default boolean inReach(Villager v, Block target) {
        return WorkerBrain.isNear(v, target, reach(), reach() + 0.5);
    }

    /** Where to stand to work on the target. */
    default org.bukkit.Location standSpot(Worker w, Block target) {
        return WorkerBrain.standSpotNear(target);
    }

    /** Called on arrival. Fill w.queue; return false if the target is no longer valid. */
    boolean arrive(Villager v, Worker w);

    /** One half-second work step. */
    Step work(Villager v, Worker w, ItemStack tool);

    /** Pick up drops near the target after working. */
    default boolean collectsDrops() {
        return true;
    }

    /** After collecting (e.g. replant). */
    default void afterCollect(Villager v, Worker w) {}
}
