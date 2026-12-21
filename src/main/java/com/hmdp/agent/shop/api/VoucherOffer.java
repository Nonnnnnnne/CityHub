package com.hmdp.agent.shop.api;

import lombok.Value;

import java.time.LocalDateTime;

@Value
public class VoucherOffer {
    Long id;
    Long shopId;
    String title;
    String subTitle;
    String rules;
    Long payValue;
    Long actualValue;
    Integer type;
    Integer stock;
    LocalDateTime beginTime;
    LocalDateTime endTime;
    Long saving;
}
