package com.hmdp.agent.shop.agent.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** HTTP adapter for providers exposing the OpenAI-compatible chat-completions tool-call format. */
@Component
@ConditionalOnProperty(name = "cityhub.shop-agent.engine", havingValue = "llm")
public class OpenAiCompatibleShopAgentLlmClient implements ShopAgentLlmClient {
    private static final String DEFAULT_ENDPOINT = "https://api.openai.com/v1/chat/completions";

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    private final String endpoint;
    private final String apiKey;
    private final String model;

    public OpenAiCompatibleShopAgentLlmClient(
            ObjectMapper objectMapper,
            @Value("${cityhub.shop-agent.llm.endpoint:" + DEFAULT_ENDPOINT + "}") String endpoint,
            @Value("${cityhub.shop-agent.llm.api-key:}") String apiKey,
            @Value("${cityhub.shop-agent.llm.model:gpt-4o-mini}") String model,
            @Value("${cityhub.shop-agent.llm.timeout-ms:5000}") int timeoutMs) {
        this(newRestTemplate(timeoutMs), objectMapper, endpoint, apiKey, model);
    }

    public OpenAiCompatibleShopAgentLlmClient(RestTemplate restTemplate, ObjectMapper objectMapper,
                                               String endpoint, String apiKey, String model) {
        if (restTemplate == null || objectMapper == null || isBlank(endpoint) || isBlank(apiKey) || isBlank(model)) {
            throw new IllegalArgumentException("LLM endpoint, API key, model, and HTTP dependencies are required");
        }
        this.restTemplate = restTemplate;
        this.objectMapper = objectMapper;
        this.endpoint = endpoint;
        this.apiKey = apiKey;
        this.model = model;
    }

    @Override
    public ShopAgentLlmTurn complete(List<ShopAgentLlmMessage> messages,
                                     List<ShopAgentLlmToolDefinition> tools) {
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("model", model);
            payload.put("messages", encodeMessages(messages));
            payload.put("tools", encodeTools(tools));

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.setBearerAuth(apiKey);
            ResponseEntity<JsonNode> response = restTemplate.postForEntity(endpoint,
                    new HttpEntity<>(payload, headers), JsonNode.class);
            return decodeTurn(response.getBody());
        } catch (RestClientException | IllegalArgumentException ex) {
            throw new ShopAgentLlmException("LLM request failed", ex);
        }
    }

    private List<Map<String, Object>> encodeMessages(List<ShopAgentLlmMessage> messages) {
        List<Map<String, Object>> encoded = new ArrayList<>();
        for (ShopAgentLlmMessage message : messages) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("role", message.getRole());
            if (message.getContent() != null) {
                item.put("content", message.getContent());
            }
            if (message.getToolCallId() != null) {
                item.put("tool_call_id", message.getToolCallId());
                item.put("name", message.getName());
            }
            if (message.getToolCalls() != null && !message.getToolCalls().isEmpty()) {
                List<Map<String, Object>> calls = new ArrayList<>();
                for (ShopAgentLlmToolCall call : message.getToolCalls()) {
                    Map<String, Object> function = new LinkedHashMap<>();
                    function.put("name", call.getName());
                    function.put("arguments", call.getArgumentsJson());
                    Map<String, Object> encodedCall = new LinkedHashMap<>();
                    encodedCall.put("id", call.getId());
                    encodedCall.put("type", "function");
                    encodedCall.put("function", function);
                    calls.add(encodedCall);
                }
                item.put("tool_calls", calls);
            }
            encoded.add(item);
        }
        return encoded;
    }

    private List<Map<String, Object>> encodeTools(List<ShopAgentLlmToolDefinition> tools) {
        List<Map<String, Object>> encoded = new ArrayList<>();
        for (ShopAgentLlmToolDefinition tool : tools) {
            Map<String, Object> function = new LinkedHashMap<>();
            function.put("name", tool.getName());
            function.put("description", tool.getDescription());
            function.put("parameters", tool.getParameters());
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("type", "function");
            item.put("function", function);
            encoded.add(item);
        }
        return encoded;
    }

    private ShopAgentLlmTurn decodeTurn(JsonNode body) {
        JsonNode message = body == null ? null : body.path("choices").path(0).path("message");
        if (message == null || message.isMissingNode() || message.isNull()) {
            throw new ShopAgentLlmException("LLM returned no assistant message");
        }
        JsonNode contentNode = message.get("content");
        String content = contentNode == null || contentNode.isNull() ? null
                : contentNode.isTextual() ? contentNode.asText() : null;
        List<ShopAgentLlmToolCall> calls = new ArrayList<>();
        JsonNode callsNode = message.path("tool_calls");
        if (callsNode.isArray()) {
            for (JsonNode call : callsNode) {
                JsonNode function = call.path("function");
                String id = text(call, "id");
                String name = text(function, "name");
                String arguments = text(function, "arguments");
                if (isBlank(id) || isBlank(name) || arguments == null) {
                    throw new ShopAgentLlmException("LLM returned an incomplete tool call");
                }
                calls.add(new ShopAgentLlmToolCall(id, name, arguments));
            }
        }
        if (calls.isEmpty() && isBlank(content)) {
            throw new ShopAgentLlmException("LLM returned an empty assistant message");
        }
        return new ShopAgentLlmTurn(content, calls);
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    private static RestTemplate newRestTemplate(int timeoutMs) {
        if (timeoutMs < 100 || timeoutMs > 60000) {
            throw new IllegalArgumentException("LLM timeout must be between 100 and 60000 milliseconds");
        }
        org.springframework.http.client.SimpleClientHttpRequestFactory factory =
                new org.springframework.http.client.SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(timeoutMs);
        factory.setReadTimeout(timeoutMs);
        return new RestTemplate(factory);
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
