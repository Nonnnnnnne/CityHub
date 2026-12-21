package com.hmdp.agent.shop.api;

import lombok.Value;

import java.util.List;

@Value
public class ShopSearchResult {
    List<ShopSummary> shops;
    ToolError error;
}
