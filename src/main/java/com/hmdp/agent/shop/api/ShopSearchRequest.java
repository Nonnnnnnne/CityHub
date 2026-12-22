package com.hmdp.agent.shop.api;

import lombok.Value;

@Value
public class ShopSearchRequest {
    String keyword;
    Integer maxAvgPrice;
    int limit;
}
