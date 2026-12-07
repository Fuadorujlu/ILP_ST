package de.campusshop.dispatch.repository;

import de.campusshop.dispatch.model.Discount;

import java.time.Instant;
import java.util.Optional;

/**
 * The latest discount of each tariff.
 */
public interface DiscountRepository {

    /**
     * Checks and saves in one atomic step.
     *
     * @return false when the tariff has a discount that has not ended at {@code now}; nothing is saved
     */
    boolean saveIfNoneActive(Discount discount, Instant now);

    /** The latest discount of the tariff, ended or not. */
    Optional<Discount> get(String tariffCode);
}
