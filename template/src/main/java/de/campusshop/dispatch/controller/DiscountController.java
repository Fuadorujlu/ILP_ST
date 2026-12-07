package de.campusshop.dispatch.controller;

import de.campusshop.dispatch.model.Discount;
import de.campusshop.dispatch.service.DiscountReader;
import de.campusshop.dispatch.service.DiscountService;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Applies discounts. There is no endpoint that ends a discount early.
 */
@RestController
@Profile("inmemory")
public class DiscountController {

    private final DiscountReader reader;
    private final DiscountService discounts;

    public DiscountController(DiscountReader reader, DiscountService discounts) {
        this.reader = reader;
        this.discounts = discounts;
    }

    /**
     * Apply a discount to a tariff. 400 for an unreadable or invalid discount, 404 for an unknown
     * tariff, 409 when the tariff already has an active discount.
     */
    @PostMapping(value = "/discounts", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public Discount apply(@RequestBody(required = false) byte[] body) {
        return discounts.apply(reader.read(body));
    }
}
