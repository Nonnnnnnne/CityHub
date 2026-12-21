package com.hmdp.agent.shop.api;

import lombok.Value;

import java.util.List;

@Value
public class VoucherLookupResult {
    List<VoucherOffer> vouchers;
    ToolError error;
}
