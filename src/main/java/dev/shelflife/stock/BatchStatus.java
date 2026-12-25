package dev.shelflife.stock;

/** Whether a batch can be picked today. */
public enum BatchStatus {
    /** Enough days left to be picked. */
    PICKABLE,
    /** Not expired, but fewer days left than {@code shelflife.min-days-left}. */
    TOO_SHORT,
    /** The expiry date has passed in the warehouse's time zone. Never picked. */
    EXPIRED,
    /** Nothing left. */
    EMPTY
}
