package com.hmdp.agent.shop.agent;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Getter
@Setter
@Component
@ConditionalOnProperty(name = "cityhub.shop-agent.engine", havingValue = "llm")
@ConfigurationProperties(prefix = "cityhub.shop-agent")
class ShopAgentProperties {
    private int maxSessions = 500;
}
