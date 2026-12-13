package com.craftbots.settlements;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Ageable;
import org.bukkit.entity.Villager;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Hoe: harvest ripe crops in the area.
 * Hoe + seeds (wheat seeds, carrots, potatoes, beetroot seeds): also plant empty
 * farmland, and till dirt or grass next to water into new farmland.
 */
public final class FarmJob implements Job {

    private enum Task { HARVEST, PLANT, TILL }

    private final SettlementsPlugin plugin;
    private final WorkerBrain brain;

    public FarmJob(SettlementsPlugin plugin, WorkerBrain brain) {
        this.plugin = plugin;
        this.brain = brain;
    }

    @Override public String id() { return "farm"; }
    @Override public String description() { return "farm crops"; }
    @Override public String verb() { return "Farming"; }
    @Override public Tag<Material> toolTag() { return Tag.ITEMS_HOES; }
    @Override public int idleSeconds() { return 20; }

    @Override
    public boolean wantsItem(Worker w, Material m) {
        return Items.isSeed(m) || m == Material.WHEAT || m == Material.BEETROOT || m == Material.POISONOUS_POTATO;
    }

    @Override
    public int keepAmount(SettlementsPlugin plugin, Material m) {
        return Items.isSeed(m) ? plugin.getConfig().getInt("keep-seeds", 16) : 0;
    }

    @Override
    public Block findTarget(Villager v, Worker w) {
        boolean hasSeeds = WorkerBrain.has(v, Items::isSeed);
        List<Block> found = scan(w, hasSeeds, null, 0);
        if (found.isEmpty()) return null;
        Location here = v.getLocation();
        found.sort(Comparator.comparingDouble(b -> b.getLocation().add(0.5, 0, 0.5).distanceSquared(here)));
        return found.get(0);
    }

    @Override
    public boolean arrive(Villager v, Worker w) {
        // Work on everything within 3 blocks of the target in one go.
        boolean hasSeeds = WorkerBrain.has(v, Items::isSeed);
        List<Block> nearby = scan(w, hasSeeds, w.target, 3);
        if (nearby.isEmpty()) return false;
        Location here = v.getLocation();
        nearby.sort(Comparator.comparingDouble(b -> b.getLocation().add(0.5, 0, 0.5).distanceSquared(here)));
        w.queue.clear();
        w.queue.addAll(nearby);
        return true;
    }

    @Override
    public Step work(Villager v, Worker w, ItemStack hoe) {
        Block b = w.queue.pollFirst();
        if (b == null) return Step.DONE;
        boolean hasSeeds = WorkerBrain.has(v, Items::isSeed);
        Task task = classify(w, b, hasSeeds);
        if (task == null) return Step.CONTINUE;
        if (!WorkerBrain.isNear(v, b, 4.0, 3.0)) {
            // Too far for this batch; it will be found again on the next scan.
            return Step.CONTINUE;
        }
        v.lookAt(b.getLocation().add(0.5, 0.5, 0.5));
        v.swingMainHand();
        w.cooldown = 1; // about one action per second
        switch (task) {
            case HARVEST -> {
                w.lastCrop = b.getType();
                b.breakNaturally(true);
                w.actionsThisTrip++;
                // Replant right away if we already carry the right seed.
                plant(v, w, b);
            }
            case PLANT -> plant(v, w, b);
            case TILL -> {
                Block ground = b.getRelative(BlockFace.DOWN);
                ground.setType(Material.FARMLAND);
                b.getWorld().playSound(ground.getLocation().add(0.5, 1, 0.5), Sound.ITEM_HOE_TILL, 1f, 1f);
                if (!brain.wearTool(v, w)) return Step.CONTINUE;
                plant(v, w, b);
            }
        }
        return Step.CONTINUE;
    }

    private void plant(Villager v, Worker w, Block spot) {
        if (!spot.getType().isAir() || spot.getRelative(BlockFace.DOWN).getType() != Material.FARMLAND) return;
        Material preferred = w.lastCrop == null ? null : Items.CROP_TO_SEED.get(w.lastCrop);
        Material seed = WorkerBrain.takeOne(v, Items::isSeed, preferred);
        if (seed == null) return;
        spot.setType(Items.SEED_TO_CROP.get(seed));
    }

    /**
     * Each column's top block, classified. The "block" returned for a task is the
     * space the crop is (or will be) in: the crop itself, or the air above farmland/dirt.
     */
    private List<Block> scan(Worker w, boolean hasSeeds, Block around, int radius) {
        List<Block> out = new ArrayList<>();
        WorkArea a = w.areaFor(this);
        World world = Bukkit.getWorld(a.world());
        if (world == null) return out;
        int x0 = a.minX(), x1 = a.maxX(), z0 = a.minZ(), z1 = a.maxZ();
        if (around != null) {
            x0 = Math.max(x0, around.getX() - radius);
            x1 = Math.min(x1, around.getX() + radius);
            z0 = Math.max(z0, around.getZ() - radius);
            z1 = Math.min(z1, around.getZ() + radius);
        }
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                if (!world.isChunkLoaded(x >> 4, z >> 4)) continue;
                for (int y = a.groundTop(); y >= a.minY(); y--) {
                    Block b = world.getBlockAt(x, y, z);
                    if (b.getType().isAir()) continue;
                    // b is the top block of this column.
                    Block space = Tag.CROPS.isTagged(b.getType()) ? b : b.getRelative(BlockFace.UP);
                    if (!w.skipped.contains(space) && classify(w, space, hasSeeds) != null) out.add(space);
                    break;
                }
            }
        }
        return out;
    }

    private Task classify(Worker w, Block space, boolean hasSeeds) {
        Material type = space.getType();
        if (Items.CROP_TO_SEED.containsKey(type)) {
            if (space.getBlockData() instanceof Ageable age && age.getAge() >= age.getMaximumAge()) return Task.HARVEST;
            return null;
        }
        if (!type.isAir() || !hasSeeds) return null;
        Material ground = space.getRelative(BlockFace.DOWN).getType();
        if (ground == Material.FARMLAND) return Task.PLANT;
        if ((ground == Material.DIRT || ground == Material.GRASS_BLOCK)
                && plugin.getConfig().getBoolean("till", true)
                && nearWater(space.getRelative(BlockFace.DOWN))) {
            return Task.TILL;
        }
        return null;
    }

    /** Farmland stays wet within 4 blocks of water at the same level. */
    private static boolean nearWater(Block ground) {
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                Material m = ground.getRelative(dx, 0, dz).getType();
                if (m == Material.WATER) return true;
            }
        }
        return false;
    }
}
