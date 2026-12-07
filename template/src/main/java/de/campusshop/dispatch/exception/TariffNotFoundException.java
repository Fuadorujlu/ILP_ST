package de.campusshop.dispatch.exception;

/** No tariff exists for the code. Mapped to {@code 404 TARIFF_NOT_FOUND}. */
public class TariffNotFoundException extends RuntimeException {

    public TariffNotFoundException(String tariffCode) {
        super("No tariff exists for tariffCode " + tariffCode);
    }
}
