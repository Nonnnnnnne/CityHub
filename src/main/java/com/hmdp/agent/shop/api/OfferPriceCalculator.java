package com.hmdp.agent.shop.api;

public interface OfferPriceCalculator {
    OfferPriceResult calculate(OfferPriceRequest request);
}
