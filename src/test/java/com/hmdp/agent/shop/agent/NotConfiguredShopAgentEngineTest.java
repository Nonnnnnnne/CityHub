package com.hmdp.agent.shop.agent;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NotConfiguredShopAgentEngineTest {
    private final NotConfiguredShopAgentEngine engine = new NotConfiguredShopAgentEngine();

    @Test
    void returnsExplicitDegradedResponseUntilLlmIsConfigured() {
        ShopAgentResponse response = engine.respond(new ShopAgentRequest("conversation-1", "找茶餐厅"));

        assertEquals("conversation-1", response.getConversationId());
        assertEquals("AGENT_NOT_CONFIGURED", response.getErrorCode());
        assertTrue(response.isDegraded());
    }

    @Test
    void keepsChatContractForInvalidInput() {
        ShopAgentResponse response = engine.respond(null);

        assertEquals("INVALID_REQUEST", response.getErrorCode());
        assertTrue(response.isDegraded());
    }
}
