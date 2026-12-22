package com.hmdp.agent.shop.api;

import lombok.Value;

import java.time.LocalDateTime;

@Value
public class VoucherLookupRequest {
    Long shopId;
    LocalDateTime asOf;
}
