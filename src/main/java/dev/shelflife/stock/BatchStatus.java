package dev.shelflife.stock;

/** Whether a batch can be picked today. */
public enum BatchStatus {
    /** Enough days left to be picked. */
    PICKABLE,
    /** Not expired, but fewer days left than {@code shelflife.min-days-left}. */
    TOO_SHORT,
    /** The expiry date has passed in the warehouse's time zone. Never picked. */
    EXPIRED,
    /** Held back by a person, for example after damage or a recall. Not picked until unblocked. */
    BLOCKED,
    /** Nothing left. */
    EMPTY
}
