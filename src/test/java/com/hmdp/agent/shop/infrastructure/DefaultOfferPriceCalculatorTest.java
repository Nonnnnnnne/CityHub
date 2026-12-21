package com.hmdp.agent.shop.infrastructure;

import com.hmdp.agent.shop.api.OfferPriceRequest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DefaultOfferPriceCalculatorTest {
    private final DefaultOfferPriceCalculator calculator = new DefaultOfferPriceCalculator();

    @Test
    void calculatesSavingAndEstimatedPriceDeterministically() {
        assertEquals(18000L, calculator.calculate(new OfferPriceRequest(10000L, 2, 5000L, 3000L))
                .getOriginalPrice());
        assertEquals(2000L, calculator.calculate(new OfferPriceRequest(10000L, 2, 5000L, 3000L))
                .getSaving());
        assertEquals(16000L, calculator.calculate(new OfferPriceRequest(10000L, 2, 5000L, 3000L))
                .getEstimatedPrice());
    }

    @Test
    void rejectsNonPositivePeople() {
        assertEquals("INVALID_REQUEST", calculator.calculate(new OfferPriceRequest(100L, 0, 500L, 300L))
                .getError().getCode());
    }
}
