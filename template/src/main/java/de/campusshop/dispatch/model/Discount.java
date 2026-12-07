package de.campusshop.dispatch.model;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * A time-limited discount on one tariff. {@code originalCharge} is the baseFee at the moment the
 * discount was applied; the discounted price is always computed, never stored.
 */
public record Discount(
        String tariffCode,
        BigDecimal originalCharge,
        BigDecimal discountAmount,
        Instant validFrom,
        Instant validUntil) {

    public boolean isActiveAt(Instant time) {
        return !time.isBefore(validFrom) && !hasEndedAt(time);
    }

    /** {@code validUntil} itself is already outside the window. */
    public boolean hasEndedAt(Instant time) {
        return !time.isBefore(validUntil);
    }

    public BigDecimal discountedCharge() {
        return originalCharge.subtract(discountAmount);
    }
}
