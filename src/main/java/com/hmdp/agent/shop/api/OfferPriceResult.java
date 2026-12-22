package com.hmdp.agent.shop.api;

import lombok.Value;

/** All monetary results are expressed in fen. */
@Value
public class OfferPriceResult {
    Long originalPrice;
    Long saving;
    Long estimatedPrice;
    ToolError error;
}
