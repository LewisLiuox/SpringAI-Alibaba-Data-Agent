package com.example.sales.service;

import com.example.sales.dto.SalesQueryIntent;
import com.example.sales.exception.LlmGatewayException;
import com.fasterxml.jackson.core.JsonProcessingException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ResponseEntity;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.stereotype.Service;

import java.time.LocalDate;

/**
 * 使用 Spring AI ChatClient 调用兼容大模型，结合 @Tool 本地工具，把自然语言销量提问抽取为结构化 SalesQueryIntent。
 */
@Service
public class SalesIntentExtractor {

    private static final Logger log = LoggerFactory.getLogger(SalesIntentExtractor.class);

    private final ChatClient chatClient;

    // Spring Boot 引入 spring-ai-starter-model-openai 后，会自动配置好 ChatClient.Builder 供构造器注入
    public SalesIntentExtractor(ChatClient.Builder chatClientBuilder) {
        this.chatClient = chatClientBuilder.build();
    }

    public SalesQueryIntent extract(String question, LocalDate today) {
        return extractWithTrace(question, today).intent();
    }

    /**
     * 执行意图抽取并返回含工具调用次数、Token 消耗与耗时的完整观测轨迹（供 Skill 评测使用）。
     */
    public IntentExtractionTrace extractWithTrace(String question, LocalDate today) {
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException("question must not be blank.");
        }
        LocalDate referenceDate = today == null ? LocalDate.now() : today;
        SalesQueryTools tools = new SalesQueryTools(referenceDate);

        // 注意：故意不在提示词里写死“今天几号”和业务口径，逼着模型在需要时主动调用 getSalesBusinessRules 工具
        String systemPrompt = """
                你是商品销量统计系统的查询意图抽取助手，只负责把用户的自然语言问题翻译成结构化查询条件。
                判定规则：
                1. 如果用户的问题涉及商品销量或销售额查询，且需要当前系统日期或查询口径来计算时间范围，请先调用 getSalesBusinessRules 工具获取，再给出最终结果。
                2. 只有当用户在问商品销量/销售额，且能明确算出起止日期时，action 才填 QUERY。
                3. 当用户在问销量，但缺少时间范围或排序口径含糊时，action 填 CLARIFY，并在 message 里用中文礼貌追问。
                4. 当问题与商品销量统计无关（如查天气、写代码、闲聊），不要调用任何工具，直接把 action 填为 UNSUPPORTED，并在 message 里用中文说明仅支持商品销量查询。
                """;

        long startNanos = System.nanoTime();

        ResponseEntity<ChatResponse, SalesQueryIntent> result;
        try {
            result = chatClient.prompt()
                    .system(systemPrompt)
                    .user(question)
                    .tools(tools)
                    .call()
                    .responseEntity(SalesQueryIntent.class);
        } catch (RuntimeException e) {
            if (hasCause(e, JsonProcessingException.class)) {
                throw new LlmGatewayException("Failed to parse structured intent from LLM response.", e);
            }
            throw e;
        }

        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;
        SalesQueryIntent intent = result.entity();
        logMetadata(result.response(), intent, elapsedMs, tools.getCallCount());
        if (intent == null || intent.action() == null) {
            throw new LlmGatewayException("LLM returned an empty or incomplete intent.");
        }
        Usage usage = (result.response() == null || result.response().getMetadata() == null)
                ? null
                : result.response().getMetadata().getUsage();
        int promptTokens = (usage == null || usage.getPromptTokens() == null) ? 0 : usage.getPromptTokens();
        int completionTokens = (usage == null || usage.getCompletionTokens() == null) ? 0 : usage.getCompletionTokens();
        return new IntentExtractionTrace(intent, tools.getCallCount(), promptTokens, completionTokens, elapsedMs);
    }

    public record IntentExtractionTrace(
            SalesQueryIntent intent,
            int toolCalls,
            int promptTokens,
            int completionTokens,
            long elapsedMs
    ) {
    }

    static boolean hasCause(Throwable throwable, Class<? extends Throwable> targetType) {
        Throwable current = throwable;
        while (current != null) {
            if (targetType.isInstance(current)) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private static void logMetadata(ChatResponse response, SalesQueryIntent intent, long elapsedMs, int toolCalls) {
        String model = response.getMetadata() == null ? "unknown" : response.getMetadata().getModel();
        Usage usage = response.getMetadata() == null ? null : response.getMetadata().getUsage();
        Integer promptTokens = usage == null ? null : usage.getPromptTokens();
        Integer completionTokens = usage == null ? null : usage.getCompletionTokens();
        log.info("LLM intent extracted: model={}, action={}, toolCalls={}, elapsedMs={}, promptTokens={}, completionTokens={}",
                model,
                intent == null ? null : intent.action(),
                toolCalls,
                elapsedMs,
                promptTokens,
                completionTokens);
    }
}
