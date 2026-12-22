package com.hmdp.controller;

import com.hmdp.agent.shop.agent.ShopAgentEngine;
import com.hmdp.agent.shop.agent.ShopAgentRequest;
import com.hmdp.agent.shop.agent.ShopAgentResponse;
import org.junit.jupiter.api.Test;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ShopAgentChatControllerTest {
    @Test
    void delegatesTheStableChatContractToTheEngine() {
        ShopAgentEngine engine = mock(ShopAgentEngine.class);
        ShopAgentRequest request = new ShopAgentRequest("c-1", "找店");
        ShopAgentResponse expected = new ShopAgentResponse("c-1", "答案", Collections.emptyList(),
                Collections.emptyList(), false, null);
        when(engine.respond(request)).thenReturn(expected);

        assertSame(expected, new ShopAgentChatController(engine).chat(request));
    }
}
