package de.campusshop.dispatch.dto;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Inbound body of {@code POST /discounts}.
 */
public record DiscountRequest(
        @NotNull @Pattern(regexp = "TRF-\\d{1,9}") String tariffCode,
        @NotNull @Digits(integer = 9, fraction = 2) BigDecimal discountAmount,
        @NotNull Instant validFrom,
        @NotNull Instant validUntil) {
}
