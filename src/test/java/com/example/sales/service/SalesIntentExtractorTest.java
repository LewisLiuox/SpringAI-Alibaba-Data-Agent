package com.example.sales.service;

import com.example.sales.dto.IntentAction;
import com.example.sales.dto.SalesQueryIntent;
import com.example.sales.exception.LlmGatewayException;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * SalesIntentExtractor 纯单元测试：用内存桩 ChatModel 验证合法解析与坏 JSON / 非法枚举 / 空响应向 LlmGatewayException 的转换。
 */
class SalesIntentExtractorTest {

    @Test
    void parsesValidStructuredIntentFromModelResponse() {
        String validJson = """
                {
                  "action": "QUERY",
                  "status": "COMPLETED",
                  "startDate": "2026-11-01",
                  "endDate": "2026-12-01",
                  "sortBy": "COUNT",
                  "message": null
                }
                """;
        SalesIntentExtractor extractor = extractorReturning(validJson);

        SalesQueryIntent intent = extractor.extract("Query last month sales", LocalDate.of(2026, 12, 16));

        assertEquals(IntentAction.QUERY, intent.action());
        assertEquals("COMPLETED", intent.status());
        assertEquals(LocalDate.of(2026, 11, 1), intent.startDate());
        assertEquals(LocalDate.of(2026, 12, 1), intent.endDate());
        assertEquals("COUNT", intent.sortBy());
    }

    @Test
    void wrapsMalformedJsonAndInvalidEnumIntoLlmGatewayException() {
        SalesIntentExtractor malformedExtractor = extractorReturning("not-a-json-response");
        assertThrows(LlmGatewayException.class,
                () -> malformedExtractor.extract("Query sales", LocalDate.of(2026, 12, 16)));

        SalesIntentExtractor invalidEnumExtractor = extractorReturning("""
                {
                  "action": "UNKNOWN_ACTION",
                  "status": "COMPLETED",
                  "startDate": "2026-11-01",
                  "endDate": "2026-12-01",
                  "sortBy": "COUNT",
                  "message": null
                }
                """);
        assertThrows(LlmGatewayException.class,
                () -> invalidEnumExtractor.extract("Query sales", LocalDate.of(2026, 12, 16)));

        SalesIntentExtractor emptyExtractor = extractorReturning(null);
        assertThrows(LlmGatewayException.class,
                () -> emptyExtractor.extract("Query sales", LocalDate.of(2026, 12, 16)));
    }

    @Test
    void rejectsBlankQuestionWithoutCallingModel() {
        AtomicInteger calls = new AtomicInteger(0);
        ChatModel countingModel = prompt -> {
            calls.incrementAndGet();
            return new ChatResponse(List.of(new Generation(new AssistantMessage("{}"))));
        };
        SalesIntentExtractor extractor = new SalesIntentExtractor(ChatClient.builder(countingModel));

        assertThrows(IllegalArgumentException.class,
                () -> extractor.extract("   ", LocalDate.of(2026, 12, 16)));
        assertEquals(0, calls.get());
    }

    private static SalesIntentExtractor extractorReturning(String content) {
        ChatModel stubModel = prompt -> new ChatResponse(List.of(new Generation(new AssistantMessage(content))));
        return new SalesIntentExtractor(ChatClient.builder(stubModel));
    }
}
