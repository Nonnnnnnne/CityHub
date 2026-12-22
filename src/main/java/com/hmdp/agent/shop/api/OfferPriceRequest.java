package com.hmdp.agent.shop.api;

import lombok.Value;

/** avgPrice takes whole yuan from ShopSummary; voucher amounts are in fen. */
@Value
public class OfferPriceRequest {
    Long avgPrice;
    Integer people;
    Long actualValue;
    Long payValue;
}
