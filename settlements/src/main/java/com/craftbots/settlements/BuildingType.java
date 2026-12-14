package com.craftbots.settlements;

/** What a registered building is for (Phase 7). Its contents decide what it can do. */
public enum BuildingType {
    HOUSE("beds inside are homes for workers"),
    WAREHOUSE("chests inside are settlement storage; couriers bring goods here"),
    WORKSHOP("crafters and smelters use its crafting tables and furnaces"),
    LUMBERYARD("drop-off for lumberjacks of its linked forest zone"),
    FARM("drop-off for farmers of its linked farm zone"),
    TOWNHALL("idle workers gather here");

    public final String what;

    BuildingType(String what) {
        this.what = what;
    }

    public String id() {
        return name().toLowerCase();
    }

    public static BuildingType parse(String s) {
        if (s == null) return null;
        String k = s.toUpperCase().replace("-", "").replace("_", "").replace(" ", "");
        if (k.equals("TOWNHALL") || k.equals("HALL") || k.equals("HQ")) return TOWNHALL;
        if (k.equals("HOME") || k.equals("HOUSING")) return HOUSE;
        if (k.equals("STORAGE")) return WAREHOUSE;
        if (k.equals("SMITHY") || k.equals("BLACKSMITH")) return WORKSHOP;
        for (BuildingType t : values()) if (t.name().equals(k)) return t;
        return null;
    }

    /** The zone type a lumberyard or farm links to. */
    public ZoneType zoneType() {
        return this == LUMBERYARD ? ZoneType.FOREST : this == FARM ? ZoneType.FARM : null;
    }
}
