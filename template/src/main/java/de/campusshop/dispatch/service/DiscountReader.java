package de.campusshop.dispatch.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.campusshop.dispatch.dto.DiscountRequest;
import de.campusshop.dispatch.exception.DiscountValidationException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;

/**
 * Parses and validates the raw body of a discount request.
 */
@Component
public class DiscountReader {

    private final ObjectMapper objectMapper;
    private final Validator validator;

    public DiscountReader(ObjectMapper objectMapper, Validator validator) {
        this.objectMapper = objectMapper;
        this.validator = validator;
    }

    /** @throws DiscountValidationException when the body is missing, unreadable or fails validation */
    public DiscountRequest read(byte[] body) {
        DiscountRequest request = parse(body);
        if (request == null) {
            throw new DiscountValidationException(List.of("body: must not be empty"));
        }
        List<String> violations = validator.validate(request).stream()
                .map(DiscountReader::describe)
                .sorted()
                .toList();
        if (!violations.isEmpty()) {
            throw new DiscountValidationException(violations);
        }
        return request;
    }

    private DiscountRequest parse(byte[] body) {
        if (body == null) {
            return null;
        }
        try {
            return objectMapper.readValue(body, DiscountRequest.class);
        } catch (IOException e) {
            throw new DiscountValidationException(List.of("body: must be a valid JSON discount"));
        }
    }

    private static String describe(ConstraintViolation<DiscountRequest> violation) {
        return violation.getPropertyPath() + ": " + violation.getMessage();
    }
}
