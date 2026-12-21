package com.hmdp.agent.shop.agent;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class ShopAgentRequest {
    String conversationId;
    String message;
}
