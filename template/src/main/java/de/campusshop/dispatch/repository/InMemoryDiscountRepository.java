package de.campusshop.dispatch.repository;

import de.campusshop.dispatch.model.Discount;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory {@link DiscountRepository} for tests and IDE runs ({@code inmemory} profile).
 */
@Repository
@Profile("inmemory")
public class InMemoryDiscountRepository implements DiscountRepository {

    private final Map<String, Discount> discounts = new ConcurrentHashMap<>();

    @Override
    public boolean saveIfNoneActive(Discount discount, Instant now) {
        Discount stored = discounts.compute(discount.tariffCode(),
                (code, existing) -> existing == null || existing.hasEndedAt(now) ? discount : existing);
        return stored == discount;
    }

    @Override
    public Optional<Discount> get(String tariffCode) {
        return Optional.ofNullable(discounts.get(tariffCode));
    }
}
