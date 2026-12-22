package com.hmdp.agent.shop.agent;

/** Stable orchestration boundary consumed by the chat API and client code. */
public interface ShopAgentEngine {
    ShopAgentResponse respond(ShopAgentRequest request);
}
