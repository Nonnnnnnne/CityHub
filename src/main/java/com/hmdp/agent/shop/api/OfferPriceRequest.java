package com.hmdp.agent.shop.api;

import lombok.Value;

@Value
public class OfferPriceRequest {
    Long avgPrice;
    Integer people;
    Long actualValue;
    Long payValue;
}
