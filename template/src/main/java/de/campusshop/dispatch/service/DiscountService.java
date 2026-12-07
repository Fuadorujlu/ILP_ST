package de.campusshop.dispatch.service;

import de.campusshop.dispatch.client.TariffClient;
import de.campusshop.dispatch.dto.DiscountRequest;
import de.campusshop.dispatch.exception.ActiveDiscountException;
import de.campusshop.dispatch.exception.DiscountValidationException;
import de.campusshop.dispatch.exception.TariffNotFoundException;
import de.campusshop.dispatch.model.Discount;
import de.campusshop.dispatch.model.Tariff;
import de.campusshop.dispatch.repository.DiscountRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

/**
 * Applies time-limited discounts to tariffs. Only active where a {@link DiscountRepository} exists.
 */
@Service
@Profile("inmemory")
public class DiscountService {

    private static final Logger log = LoggerFactory.getLogger(DiscountService.class);

    private static final BigDecimal MIN_CHARGE = new BigDecimal("0.01");
    private static final Duration MIN_DURATION = Duration.ofDays(1);
    private static final Duration MAX_DURATION = Duration.ofDays(7);

    private final DiscountRepository discounts;
    private final TariffClient tariffClient;
    private final Clock clock;

    public DiscountService(DiscountRepository discounts, TariffClient tariffClient, Clock clock) {
        this.discounts = discounts;
        this.tariffClient = tariffClient;
        this.clock = clock;
    }

    /** @param request the parsed and validated request */
    public Discount apply(DiscountRequest request) {
        Duration duration = Duration.between(request.validFrom(), request.validUntil());
        if(duration.compareTo(MIN_DURATION) < 0 || duration.compareTo(MAX_DURATION) > 0) {
            throw new DiscountValidationException(List.of("validUntil: must be 1 to 7 days after validFrom"));
        }

        BigDecimal originalCharge = tariffClient.findTariff(request.tariffCode())
                .map(Tariff::baseFee)
                .orElseThrow(() -> new TariffNotFoundException(request.tariffCode()));
        Discount discount = new Discount(
                request.tariffCode(),
                originalCharge,
                request.discountAmount(),
                request.validFrom(),
                request.validUntil()
        );
        BigDecimal newCharge = discount.discountedCharge();
        if(newCharge.compareTo(MIN_CHARGE) < 0 || newCharge.compareTo(originalCharge) >= 0) {
            throw new DiscountValidationException(List.of("discountAmount: new price must be at least 0.01 and below " + originalCharge));
        }

        if(!discounts.saveIfNoneActive(discount, clock.instant())) {
            throw new ActiveDiscountException(request.tariffCode());
        }
        log.info("Applied discount on {} until {}", discount.tariffCode(), discount.validUntil());
        return discount;
    }
}
