package com.craftbots.settlements;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.TileState;
import org.bukkit.entity.Villager;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Pickaxe (miner) or shovel (digger): clear the exact box between the two corners,
 * top layer first. Only blocks the tool is made for, never containers, and never a
 * block touching water or lava.
 */
public final class DigJob implements Job {

    private final SettlementsPlugin plugin;
    private final WorkerBrain brain;
    private final String id;
    private final String description;
    private final String verb;
    private final Tag<Material> tool;
    private final Tag<Material> mineable;

    private DigJob(SettlementsPlugin plugin, WorkerBrain brain, String id, String description, String verb,
                   Tag<Material> tool, Tag<Material> mineable) {
        this.plugin = plugin;
        this.brain = brain;
        this.id = id;
        this.description = description;
        this.verb = verb;
        this.tool = tool;
        this.mineable = mineable;
    }

    public static DigJob miner(SettlementsPlugin plugin, WorkerBrain brain) {
        return new DigJob(plugin, brain, "mine", "mine blocks", "Mining", Tag.ITEMS_PICKAXES, Tag.MINEABLE_PICKAXE);
    }

    public static DigJob digger(SettlementsPlugin plugin, WorkerBrain brain) {
        return new DigJob(plugin, brain, "dig", "dig terrain", "Digging", Tag.ITEMS_SHOVELS, Tag.MINEABLE_SHOVEL);
    }

    @Override public String id() { return id; }
    @Override public String description() { return description; }
    @Override public String verb() { return verb; }
    @Override public Tag<Material> toolTag() { return tool; }
    @Override public double reach() { return 3.0; }

    @Override
    public boolean wantsItem(Worker w, Material m) {
        return w.expectedDrops.contains(m);
    }

    @Override
    public Block findTarget(Villager v, Worker w) {
        ItemStack held = toolFor(v);
        if (held == null) return null;
        WorkArea a = w.areaFor(this);
        World world = Bukkit.getWorld(a.world());
        if (world == null || !world.equals(v.getWorld())) return null;
        int top = a.exactMaxY();
        int bottom = Math.max(a.exactMinY(), top - plugin.getConfig().getInt("max-dig-height", 6) + 1);
        Location here = v.getLocation();
        for (int y = top; y >= bottom; y--) {
            List<Block> layer = new ArrayList<>();
            for (int x = a.minX(); x <= a.maxX(); x++) {
                for (int z = a.minZ(); z <= a.maxZ(); z++) {
                    if (!world.isChunkLoaded(x >> 4, z >> 4)) continue;
                    Block b = world.getBlockAt(x, y, z);
                    if (diggable(w, b, held)) layer.add(b);
                }
            }
            if (!layer.isEmpty()) {
                layer.sort(Comparator.comparingDouble(b -> b.getLocation().add(0.5, 0, 0.5).distanceSquared(here)));
                return layer.get(0);
            }
        }
        return null;
    }

    @Override
    public boolean arrive(Villager v, Worker w) {
        ItemStack held = v.getEquipment().getItemInMainHand();
        if (!diggable(w, w.target, held)) return false;
        w.queue.clear();
        w.queue.add(w.target);
        // Plus other blocks in the same layer within reach.
        int y = w.target.getY();
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                Block b = w.target.getWorld().getBlockAt(w.target.getX() + dx, y, w.target.getZ() + dz);
                if (!b.equals(w.target) && diggable(w, b, held) && WorkerBrain.isNear(v, b, 4.0, 3.5)) w.queue.add(b);
            }
        }
        return true;
    }

    @Override
    public Step work(Villager v, Worker w, ItemStack held) {
        Block b = w.queue.peekFirst();
        if (b == null) return Step.DONE;
        if (!diggable(w, b, held) || !WorkerBrain.isNear(v, b, 4.5, 4.0)) {
            w.queue.pollFirst();
            return Step.CONTINUE;
        }
        v.lookAt(b.getLocation().add(0.5, 0.5, 0.5));
        v.swingMainHand();
        w.progress++;
        // Stone with an iron pickaxe: about 1 s. Tuning guess.
        int cycles = Math.max(1, (int) Math.ceil(b.getType().getHardness() * 6.0 / Items.tierSpeed(held.getType())));
        if (w.progress < cycles) return Step.CONTINUE;
        w.progress = 0;
        w.queue.pollFirst();
        for (ItemStack drop : b.getDrops(held, v)) w.expectedDrops.add(drop.getType());
        b.breakNaturally(held, true);
        w.actionsThisTrip++;
        brain.wearTool(v, w);
        return Step.CONTINUE;
    }

    private ItemStack toolFor(Villager v) {
        ItemStack hand = v.getEquipment().getItemInMainHand();
        if (Items.is(hand, tool)) return hand;
        for (ItemStack it : v.getInventory().getContents()) {
            if (Items.is(it, tool)) return it;
        }
        return null;
    }

    private boolean diggable(Worker w, Block b, ItemStack held) {
        Material m = b.getType();
        if (m.isAir() || !mineable.isTagged(m) || !w.areaFor(this).containsExact(b) || w.skipped.contains(b)) return false;
        if (m.getHardness() < 0 || m.getHardness() > 10) return false; // bedrock, obsidian and the like
        if (held == null || !Items.is(held, tool) || !b.isPreferredTool(held)) return false; // would drop nothing
        if (w.chest != null && (b.getLocation().equals(w.chest) || b.getLocation().add(0, 1, 0).equals(w.chest))) return false;
        if (w.pickup != null && (b.getLocation().equals(w.pickup) || b.getLocation().add(0, 1, 0).equals(w.pickup))) return false;
        if (b.getState() instanceof TileState) return false; // chests, furnaces, spawners...
        for (BlockFace f : new BlockFace[]{BlockFace.UP, BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST, BlockFace.DOWN}) {
            if (b.getRelative(f).isLiquid()) return false;
        }
        return true;
    }
}
