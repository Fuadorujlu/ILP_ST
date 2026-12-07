package de.campusshop.dispatch.service;

import de.campusshop.dispatch.client.TariffClient;
import de.campusshop.dispatch.dto.DiscountRequest;
import de.campusshop.dispatch.exception.DiscountValidationException;
import de.campusshop.dispatch.exception.TariffNotFoundException;
import de.campusshop.dispatch.model.Discount;
import de.campusshop.dispatch.model.Tariff;
import de.campusshop.dispatch.repository.DiscountRepository;
import de.campusshop.dispatch.repository.InMemoryDiscountRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link DiscountService} with a mocked tariff client.
 */
@ExtendWith(MockitoExtension.class)
class DiscountServiceTest {

    private static final Instant START = Instant.parse("2026-11-20T09:15:00Z");

    @Mock
    private TariffClient tariffClient;

    private final DiscountRepository discounts = new InMemoryDiscountRepository();

    private DiscountService service;

    @BeforeEach
    void setUp() {
        service = new DiscountService(discounts, tariffClient, Clock.fixed(START, ZoneOffset.UTC));
    }

    private Tariff tariff(BigDecimal baseFee) {
        return new Tariff("TRF-1", "Standard", baseFee, new BigDecimal("1.20"), new BigDecimal("0.10"));
    }

    private DiscountRequest request(BigDecimal discountAmount, Duration duration) {
        return new DiscountRequest("TRF-1", discountAmount, START, START.plus(duration));
    }

    @ParameterizedTest
    @CsvSource({"4.50, 0.00, false", "4.50, 0.01, true", "4.50, 4.49, true", "4.50, 4.50, false",
            "0.01, 0.00, false", "0.01, 0.01, false"})
    void newPriceBoundaries(BigDecimal original, BigDecimal newPrice, boolean accepted) {
        when(tariffClient.findTariff("TRF-1")).thenReturn(Optional.of(tariff(original)));
        DiscountRequest request = request(original.subtract(newPrice), Duration.ofDays(1));

        if (accepted) {
            Discount discount = service.apply(request);

            assertThat(discount.originalCharge()).isEqualTo(original);
            assertThat(discount.discountedCharge()).isEqualTo(newPrice);
            assertThat(discounts.get("TRF-1")).contains(discount);
        } else {
            assertThatThrownBy(() -> service.apply(request))
                    .isInstanceOf(DiscountValidationException.class);
            assertThat(discounts.get("TRF-1")).isEmpty();
        }
    }

    @ParameterizedTest
    @CsvSource({"PT23H59M59S, false", "P1D, true", "P7D, true", "P7DT1S, false", "P-1D, false"})
    void durationBoundaries(Duration duration, boolean accepted) {
        lenient().when(tariffClient.findTariff("TRF-1")).thenReturn(Optional.of(tariff(new BigDecimal("4.50"))));
        DiscountRequest request = request(new BigDecimal("1.00"), duration);

        if (accepted) {
            assertThat(service.apply(request).validUntil()).isEqualTo(START.plus(duration));
        } else {
            assertThatThrownBy(() -> service.apply(request))
                    .isInstanceOfSatisfying(DiscountValidationException.class,
                            e -> assertThat(e.violations()).containsExactly("validUntil: must be 1 to 7 days after validFrom"));
            assertThat(discounts.get("TRF-1")).isEmpty();
        }
    }

    @Test
    void unknownTariffIsNotFound() {
        when(tariffClient.findTariff("TRF-1")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.apply(request(new BigDecimal("1.00"), Duration.ofDays(1))))
                .isInstanceOf(TariffNotFoundException.class);
        assertThat(discounts.get("TRF-1")).isEmpty();
    }
}
