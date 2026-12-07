package de.campusshop.dispatch.exception;

import java.util.List;

/** The discount failed validation. Mapped to {@code 400 VALIDATION_FAILED}. */
public class DiscountValidationException extends RuntimeException {

    private final List<String> violations;

    public DiscountValidationException(List<String> violations) {
        super("Discount validation failed");
        this.violations = List.copyOf(violations);
    }

    public List<String> violations() {
        return violations;
    }
}
