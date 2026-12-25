package dev.shelflife.stock;

import java.time.ZoneId;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings that a real warehouse has to confirm. Both defaults are assumptions, see
 * docs/RULES.md.
 *
 * @param zone the warehouse's time zone. A calendar day, and so whether a batch has
 *     expired, starts at midnight there.
 * @param minDaysLeft how many days a batch must still have after today to be picked. 0
 *     means a batch can be picked up to and including its expiry date.
 */
@ConfigurationProperties("shelflife")
public record ShelfLifeProperties(
        @DefaultValue("Europe/Amsterdam") ZoneId zone, @DefaultValue("0") int minDaysLeft) {

    public ShelfLifeProperties {
        if (minDaysLeft < 0) {
            throw new IllegalArgumentException("shelflife.min-days-left must be 0 or more");
        }
    }
}
