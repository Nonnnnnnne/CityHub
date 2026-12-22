package com.hmdp.agent.shop.infrastructure;

import com.hmdp.agent.shop.api.OfferPriceCalculator;
import com.hmdp.agent.shop.api.OfferPriceRequest;
import com.hmdp.agent.shop.api.OfferPriceResult;
import com.hmdp.agent.shop.api.ToolError;
import org.springframework.stereotype.Component;

/** Deterministic price calculation used by the agent and its tests. */
@Component
public class DefaultOfferPriceCalculator implements OfferPriceCalculator {
    @Override
    public OfferPriceResult calculate(OfferPriceRequest request) {
        if (request == null || request.getAvgPrice() == null || request.getPeople() == null
                || request.getActualValue() == null || request.getPayValue() == null) {
            return failure("INVALID_REQUEST", "all price fields are required");
        }
        if (request.getAvgPrice() < 0 || request.getPeople() <= 0
                || request.getActualValue() < 0 || request.getPayValue() < 0) {
            return failure("INVALID_REQUEST", "price fields must be non-negative and people must be positive");
        }
        try {
            long originalPrice = Math.multiplyExact(Math.multiplyExact(request.getAvgPrice(), 100L), request.getPeople().longValue());
            long saving = Math.max(0L, request.getActualValue() - request.getPayValue());
            long estimatedPrice = Math.max(0L, originalPrice - saving);
            return new OfferPriceResult(originalPrice, saving, estimatedPrice, null);
        } catch (ArithmeticException ex) {
            return failure("PRICE_OVERFLOW", "price calculation exceeded the supported range");
        }
    }

    private OfferPriceResult failure(String code, String message) {
        return new OfferPriceResult(null, null, null, new ToolError(code, message));
    }
}
