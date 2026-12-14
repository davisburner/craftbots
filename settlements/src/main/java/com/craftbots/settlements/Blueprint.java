package com.craftbots.settlements;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Bed;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.block.data.type.TrapDoor;
import org.bukkit.block.structure.StructureRotation;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A saved building (Phase 6): every non-air block inside a marked box, relative to the
 * box's lowest corner, plus which way the player faced when saving it.
 * Stored as plugins/Settlements/blueprints/name.yml.
 */
public final class Blueprint {

    public record Entry(int x, int y, int z, BlockData data) {}

    public final String name;
    public final int sizeX, sizeY, sizeZ;
    public final int facing; // 0 south, 1 west, 2 north, 3 east (Minecraft yaw order)
    public final List<Entry> blocks;

    public Blueprint(String name, int sizeX, int sizeY, int sizeZ, int facing, List<Entry> blocks) {
        this.name = name;
        this.sizeX = sizeX;
        this.sizeY = sizeY;
        this.sizeZ = sizeZ;
        this.facing = facing;
        this.blocks = blocks;
    }

    public static int facingOf(float yaw) {
        return Math.floorMod(Math.round(yaw / 90f), 4);
    }

    public static Blueprint capture(String name, World world, int x1, int y1, int z1, int x2, int y2, int z2, int facing) {
        int minX = Math.min(x1, x2), minY = Math.min(y1, y2), minZ = Math.min(z1, z2);
        int maxX = Math.max(x1, x2), maxY = Math.max(y1, y2), maxZ = Math.max(z1, z2);
        List<Entry> out = new ArrayList<>();
        for (int y = minY; y <= maxY; y++) {
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    Block b = world.getBlockAt(x, y, z);
                    if (b.getType().isAir()) continue;
                    BlockData d = gatherable(b.getBlockData().clone());
                    if (d == null) continue;
                    out.add(new Entry(x - minX, y - minY, z - minZ, d));
                }
            }
        }
        return new Blueprint(name, maxX - minX + 1, maxY - minY + 1, maxZ - minZ + 1, facing, out);
    }

    // ------------------------------------------------------------------ rotation

    /** Footprint size after rotating r quarter turns clockwise: {x, z}. */
    public int[] rotatedSize(int r) {
        return r % 2 == 0 ? new int[]{sizeX, sizeZ} : new int[]{sizeZ, sizeX};
    }

    /** Position of a blueprint column after rotating r quarter turns clockwise: {x, z}. */
    public int[] rotate(int x, int z, int r) {
        return switch (Math.floorMod(r, 4)) {
            case 1 -> new int[]{sizeZ - 1 - z, x};
            case 2 -> new int[]{sizeX - 1 - x, sizeZ - 1 - z};
            case 3 -> new int[]{z, sizeX - 1 - x};
            default -> new int[]{x, z};
        };
    }

    public static BlockData rotateData(BlockData d, int r) {
        BlockData c = d.clone();
        StructureRotation rot = switch (Math.floorMod(r, 4)) {
            case 1 -> StructureRotation.CLOCKWISE_90;
            case 2 -> StructureRotation.CLOCKWISE_180;
            case 3 -> StructureRotation.COUNTERCLOCKWISE_90;
            default -> StructureRotation.NONE;
        };
        if (rot != StructureRotation.NONE) c.rotate(rot);
        return c;
    }

    // ------------------------------------------------------------------ materials

    /** Blocks that are never built (liquids, fire). */
    public static boolean skipped(BlockData d) {
        Material m = d.getMaterial();
        return m == Material.WATER || m == Material.LAVA || m == Material.BUBBLE_COLUMN || m == Material.FIRE
                || m == Material.SOUL_FIRE || m == Material.BEDROCK || m == Material.LIGHT || m == Material.BARRIER
                || m == Material.STRUCTURE_VOID || m == Material.MOVING_PISTON || m == Material.PISTON_HEAD;
    }

    /**
     * Blocks workers can't get without silk touch or shears are swapped for one they can
     * (grass block, podzol, mycelium, path, farmland become dirt; an ore becomes stone or
     * deepslate), and loose plants and other things nobody needs to build are dropped
     * (short grass, ferns, vines, snow layers, leaves, cobwebs, ice, coral, sculk...).
     * Returns the block to build, or null to leave the spot empty.
     */
    public static BlockData gatherable(BlockData d) {
        Material m = d.getMaterial();
        String n = m.name();
        if (m == Material.GRASS_BLOCK || m == Material.PODZOL || m == Material.MYCELIUM
                || m == Material.DIRT_PATH || m == Material.FARMLAND) return Material.DIRT.createBlockData();
        if (n.endsWith("_ORE") && m != Material.NETHER_GOLD_ORE && m != Material.NETHER_QUARTZ_ORE)
            return (n.startsWith("DEEPSLATE_") ? Material.COBBLED_DEEPSLATE : Material.COBBLESTONE).createBlockData();
        if (n.startsWith("NETHER_") && n.endsWith("_ORE")) return Material.NETHERRACK.createBlockData();
        if (n.startsWith("INFESTED_")) {
            Material base = Material.matchMaterial(n.substring("INFESTED_".length()));
            return base != null && base.isBlock() ? base.createBlockData() : null;
        }
        if (Tag.REPLACEABLE.isTagged(m) || Tag.LEAVES.isTagged(m) || Tag.CORAL_BLOCKS.isTagged(m)
                || Tag.CORALS.isTagged(m) || Tag.WALL_CORALS.isTagged(m)) return null;
        if (n.contains("SCULK") || n.endsWith("AMETHYST_BUD") || n.endsWith("_MUSHROOM_BLOCK")) return null;
        return switch (m) {
            case COBWEB, ICE, PACKED_ICE, BLUE_ICE, BUDDING_AMETHYST, AMETHYST_CLUSTER, MUSHROOM_STEM,
                 TURTLE_EGG, SNIFFER_EGG, FROGSPAWN, SPAWNER, TRIAL_SPAWNER, VAULT, REINFORCED_DEEPSLATE,
                 END_PORTAL_FRAME, NETHER_PORTAL, END_PORTAL, END_GATEWAY, BEE_NEST, SUSPICIOUS_SAND,
                 SUSPICIOUS_GRAVEL, CHORUS_PLANT, KELP_PLANT, BAMBOO_SAPLING, BIG_DRIPLEAF_STEM,
                 TWISTING_VINES_PLANT, WEEPING_VINES_PLANT, CAVE_VINES_PLANT, POWDER_SNOW -> null;
            default -> d;
        };
    }

    /** The item used up to place this block, or null if it comes free (top half of a door, head of a bed). */
    public static Material cost(BlockData d) {
        if (d instanceof Bed bed && bed.getPart() == Bed.Part.HEAD) return null;
        if (d instanceof Bisected b && b.getHalf() == Bisected.Half.TOP && !(d instanceof Stairs) && !(d instanceof TrapDoor)) return null;
        Material m = d.getPlacementMaterial();
        if (m == null || m.isAir() || !m.isItem()) return null;
        return m;
    }

    public Map<Material, Integer> materials() {
        Map<Material, Integer> out = new HashMap<>();
        for (Entry e : blocks) {
            if (skipped(e.data())) continue;
            Material m = cost(e.data());
            if (m != null) out.merge(m, 1, Integer::sum);
        }
        return out;
    }

    // ------------------------------------------------------------------ files

    public void save(File file) throws IOException {
        YamlConfiguration yml = new YamlConfiguration();
        yml.set("name", name);
        yml.set("size", List.of(sizeX, sizeY, sizeZ));
        yml.set("facing", facing);
        List<String> palette = new ArrayList<>();
        Map<String, Integer> index = new HashMap<>();
        List<String> rows = new ArrayList<>();
        for (Entry e : blocks) {
            String s = e.data().getAsString();
            Integer i = index.get(s);
            if (i == null) {
                i = palette.size();
                palette.add(s);
                index.put(s, i);
            }
            rows.add(e.x() + " " + e.y() + " " + e.z() + " " + i);
        }
        yml.set("palette", palette);
        yml.set("blocks", rows);
        file.getParentFile().mkdirs();
        yml.save(file);
    }

    public static Blueprint load(File file) {
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
        List<Integer> size = yml.getIntegerList("size");
        if (size.size() != 3) return null;
        List<BlockData> palette = new ArrayList<>();
        for (String s : yml.getStringList("palette")) {
            BlockData d;
            try {
                d = Bukkit.createBlockData(s);
            } catch (IllegalArgumentException ex) {
                d = null; // block from another Minecraft version
            }
            palette.add(d);
        }
        List<Entry> out = new ArrayList<>();
        for (String row : yml.getStringList("blocks")) {
            String[] p = row.split(" ");
            if (p.length != 4) continue;
            int i = Integer.parseInt(p[3]);
            if (i < 0 || i >= palette.size() || palette.get(i) == null) continue;
            BlockData d = gatherable(palette.get(i)); // older blueprints may still hold grass, leaves, ores...
            if (d == null) continue;
            out.add(new Entry(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]), d));
        }
        String name = yml.getString("name", file.getName().replace(".yml", ""));
        return new Blueprint(name, size.get(0), size.get(1), size.get(2), yml.getInt("facing", 0), out);
    }

    public static BlockFace face(int facing) {
        return switch (Math.floorMod(facing, 4)) {
            case 1 -> BlockFace.WEST;
            case 2 -> BlockFace.NORTH;
            case 3 -> BlockFace.EAST;
            default -> BlockFace.SOUTH;
        };
    }
}
