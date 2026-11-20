package com.yeyu.config;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AgentConfig {

    @Bean
    public ChatModel chatModel(@Value("${agent.deepseek.api-key:}") String apiKey) {
        // 显式校验：key 为 null 时 langchain4j 会静默不发 Authorization 头，最后表现为 401
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException(
                    "未配置 agent.deepseek.api-key，请设置环境变量 DEEPSEEK_API_KEY 或 VM options -DDEEPSEEK_API_KEY=xxx");
        }
        return OpenAiChatModel.builder()
                .baseUrl("https://api.deepseek.com")
                .apiKey(apiKey)
                .modelName("deepseek-flash")
                .temperature(0.0)
                .logRequests(true)    // 调试期打开，能看到实际发出的 prompt
                .logResponses(true)
                .build();
    }
}
