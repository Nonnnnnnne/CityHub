package com.hmdp.agent.shop.agent.llm;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import java.util.Collections;
import java.util.LinkedHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class OpenAiCompatibleShopAgentLlmClientTest {
    @Test
    void sendsProviderNeutralToolDefinitionsAndParsesToolCalls() {
        RestTemplate restTemplate = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.bindTo(restTemplate).build();
        server.expect(requestTo("https://llm.example.test/v1/chat/completions"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer test-key"))
                .andExpect(jsonPath("$.model").value("test-model"))
                .andExpect(jsonPath("$.tools[0].function.name").value("search_shops"))
                .andRespond(withSuccess("{\"choices\":[{\"message\":{\"content\":null,\"tool_calls\":[{" +
                        "\"id\":\"call-1\",\"type\":\"function\",\"function\":{\"name\":\"search_shops\",\"arguments\":\"{\\\"keyword\\\":\\\"tea\\\"}\"}}]}}]}",
                        MediaType.APPLICATION_JSON));

        LinkedHashMap<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", Collections.<String, Object>emptyMap());
        ShopAgentLlmClient client = new OpenAiCompatibleShopAgentLlmClient(restTemplate, new ObjectMapper(),
                "https://llm.example.test/v1/chat/completions", "test-key", "test-model");

        ShopAgentLlmTurn turn = client.complete(
                Collections.singletonList(ShopAgentLlmMessage.text("user", "find tea")),
                Collections.singletonList(new ShopAgentLlmToolDefinition("search_shops", "Search shops", schema)));

        assertTrue(turn.getToolCalls().size() == 1);
        assertEquals("search_shops", turn.getToolCalls().get(0).getName());
        assertEquals("{\"keyword\":\"tea\"}", turn.getToolCalls().get(0).getArgumentsJson());
        server.verify();
    }
}
