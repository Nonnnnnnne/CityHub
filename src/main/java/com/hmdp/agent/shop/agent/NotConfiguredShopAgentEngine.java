package com.hmdp.agent.shop.agent;

import org.springframework.stereotype.Component;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.util.Collections;
import java.util.UUID;

/** Explicit fallback so the chat API remains usable before the LLM adapter is delivered. */
@Component
@ConditionalOnProperty(name = "cityhub.shop-agent.engine", havingValue = "fallback", matchIfMissing = true)
public class NotConfiguredShopAgentEngine implements ShopAgentEngine {
    @Override
    public ShopAgentResponse respond(ShopAgentRequest request) {
        String conversationId = request == null ? null : request.getConversationId();
        if (conversationId == null || conversationId.trim().isEmpty()) {
            conversationId = UUID.randomUUID().toString();
        }
        if (request == null || request.getMessage() == null || request.getMessage().trim().isEmpty()
                || request.getMessage().length() > 1000) {
            return new ShopAgentResponse(conversationId, "请输入找店需求。", Collections.emptyList(),
                    Collections.singletonList(new ToolTraceItem("input-validation", "rejected", "message is required")),
                    true, "INVALID_REQUEST");
        }
        return new ShopAgentResponse(conversationId,
                "智能店铺助手尚未配置语言模型，请先使用 /agent/shop 规则版接口。",
                Collections.emptyList(),
                Collections.singletonList(new ToolTraceItem("agent-engine", "degraded", "LLM engine is not configured")),
                true, "AGENT_NOT_CONFIGURED");
    }
}
