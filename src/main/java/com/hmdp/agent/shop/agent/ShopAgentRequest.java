package com.hmdp.agent.shop.agent;

import lombok.Value;

@Value
public class ShopAgentRequest {
    String conversationId;
    String message;
}
