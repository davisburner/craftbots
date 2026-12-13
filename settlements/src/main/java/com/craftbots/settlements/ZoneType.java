package com.craftbots.settlements;

/** What a named zone is for. Each job works in zones of one type. */
public enum ZoneType {
    FOREST("lumber"),
    FARM("farm"),
    MINE("mine"),
    DIG("dig");

    /** The Job.id() that works in this kind of zone. */
    public final String jobId;

    ZoneType(String jobId) {
        this.jobId = jobId;
    }

    public static ZoneType parse(String s) {
        for (ZoneType t : values()) if (t.name().equalsIgnoreCase(s)) return t;
        return null;
    }

    public static ZoneType forJob(String jobId) {
        for (ZoneType t : values()) if (t.jobId.equals(jobId)) return t;
        return null;
    }
}
