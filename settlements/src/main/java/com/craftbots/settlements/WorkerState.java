package com.craftbots.settlements;

/** Villager worker states from the design brief (section 08). */
public enum WorkerState {
    UNASSIGNED("Unassigned"),          // missing work area or storage
    AWAITING_EQUIPMENT("Needs a tool"), // no usable tool or item
    IDLE("Idle"),                      // stopped, or nothing to do right now
    TRAVELING("Traveling"),            // walking to work
    WORKING("Working"),                // label comes from the job (Chopping, Farming...)
    COLLECTING("Collecting"),          // picking up dropped items
    TRANSPORTING("Hauling"),           // walking to the chest
    DEPOSITING("Depositing"),          // putting items in the chest
    BLOCKED("Blocked"),                // something is wrong; see last report
    RESTING("Resting");                // night time, in or walking to its bed

    public final String label;

    WorkerState(String label) {
        this.label = label;
    }
}
