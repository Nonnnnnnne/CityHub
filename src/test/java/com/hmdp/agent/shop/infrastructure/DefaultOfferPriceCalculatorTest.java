package com.hmdp.agent.shop.infrastructure;

import com.hmdp.agent.shop.api.OfferPriceRequest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DefaultOfferPriceCalculatorTest {
    private final DefaultOfferPriceCalculator calculator = new DefaultOfferPriceCalculator();

    @Test
    void calculatesSavingAndEstimatedPriceDeterministically() {
        assertEquals(20000L, calculator.calculate(new OfferPriceRequest(100L, 2, 5000L, 3000L))
                .getOriginalPrice());
        assertEquals(2000L, calculator.calculate(new OfferPriceRequest(100L, 2, 5000L, 3000L))
                .getSaving());
        assertEquals(18000L, calculator.calculate(new OfferPriceRequest(100L, 2, 5000L, 3000L))
                .getEstimatedPrice());
    }

    @Test
    void quotesTwoPeopleUsingShopSearchPriceInYuan() {
        com.hmdp.agent.shop.api.ShopSummary shop = new com.hmdp.agent.shop.api.ShopSummary(
                1L, "茶餐厅", "中心街", 80L, 45, "09:00-20:00");
        assertEquals(15750L, calculator.calculate(new OfferPriceRequest(
                shop.getAvgPrice(), 2, 5000L, 4750L)).getEstimatedPrice());
    }

    @Test
    void rejectsNonPositivePeople() {
        assertEquals("INVALID_REQUEST", calculator.calculate(new OfferPriceRequest(100L, 0, 500L, 300L))
                .getError().getCode());
    }
}
