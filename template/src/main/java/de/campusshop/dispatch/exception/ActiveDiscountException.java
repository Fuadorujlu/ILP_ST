package de.campusshop.dispatch.exception;

/** The tariff already has a discount that has not ended. Mapped to {@code 409 ACTIVE_DISCOUNT}. */
public class ActiveDiscountException extends RuntimeException {

    public ActiveDiscountException(String tariffCode) {
        super("Tariff " + tariffCode + " already has an active discount");
    }
}
