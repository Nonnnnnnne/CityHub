package com.hmdp.agent.shop.api;

import lombok.Value;

@Value
public class OfferPriceResult {
    Long originalPrice;
    Long saving;
    Long estimatedPrice;
    ToolError error;
}
