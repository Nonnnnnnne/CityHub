package com.hmdp.agent.shop.api;

import lombok.Value;

@Value
public class ShopSummary {
    Long id;
    String name;
    String address;
    Long avgPrice;
    Integer score;
    String openHours;
}
