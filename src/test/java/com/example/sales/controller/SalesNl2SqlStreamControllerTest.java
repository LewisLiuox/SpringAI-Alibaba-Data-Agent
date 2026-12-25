package com.example.sales.controller;

import com.example.sales.service.SqlStreamService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 阶段 6 第 2 节真实 HTTP SSE 流式接口集成测试：
 * 验证 progress -> result -> complete 事件流、/stop 主动停止取消，以及客户端断开连接后的清理与中断。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "sales.auth.enabled=false")
@ActiveProfiles("h2")
class SalesNl2SqlStreamControllerTest {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private SqlStreamService sqlStreamService;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private ChatModel chatModel;

    @MockitoBean
    private EmbeddingModel embeddingModel;

    @Test
    void streamsProgressResultAndCompleteEventsAcrossRetryAndRepair() throws Exception {
        AtomicInteger calls = new AtomicInteger(0);
        when(chatModel.call(any(Prompt.class))).thenAnswer(invocation -> {
            int attempt = calls.incrementAndGet();
            String json = attempt == 1
                    ? """
                      {"action":"EXECUTE","sql":"SELECT wrong_column FROM products","message":null}
                      """
                    : """
                      {"action":"EXECUTE","sql":"SELECT goods_name FROM products ORDER BY id ASC LIMIT 1","message":null}
                      """;
            return new ChatResponse(List.of(new Generation(new AssistantMessage(json))));
        });

        HttpURLConnection conn = openSseConnection("查第一个商品", null);
        assertEquals(200, conn.getResponseCode());
        assertTrue(conn.getContentType().startsWith(MediaType.TEXT_EVENT_STREAM_VALUE));

        List<String> lines = readAllLines(conn);
        String body = String.join("\n", lines);

        assertTrue(body.contains("\"step\":\"CONNECTED\""));
        assertTrue(body.contains("\"step\":\"PREPARE_CONTEXT\""));
        assertTrue(body.contains("\"step\":\"GENERATE_SQL\""));
        assertTrue(body.contains("\"step\":\"EXECUTE_FAILED\""));
        assertTrue(body.contains("\"step\":\"RETRY\""));
        assertTrue(body.contains("\"step\":\"EXECUTE_SUCCESS\""));
        assertTrue(body.contains("event:result"));
        assertTrue(body.contains("\"Apple\""));
        assertTrue(body.contains("event:complete"));
        assertEquals(2, calls.get());
        awaitActiveCountZero();
    }

    @Test
    void stopsRunningWorkflowMidFlightViaStopEndpoint() throws Exception {
        AtomicInteger calls = new AtomicInteger(0);
        CountDownLatch enteredFirstCall = new CountDownLatch(1);
        CountDownLatch releaseFirstCall = new CountDownLatch(1);

        when(chatModel.call(any(Prompt.class))).thenAnswer(invocation -> {
            int attempt = calls.incrementAndGet();
            if (attempt == 1) {
                enteredFirstCall.countDown();
                releaseFirstCall.await(5, TimeUnit.SECONDS);
                return new ChatResponse(List.of(new Generation(new AssistantMessage(
                        """
                        {"action":"EXECUTE","sql":"SELECT wrong_column FROM products","message":null}
                        """))));
            }
            throw new AssertionError("Should not reach second LLM attempt after /stop.");
        });

        HttpURLConnection conn = openSseConnection("查销量", null);
        assertEquals(200, conn.getResponseCode());

        BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
        String runId = readUntilRunId(reader);
        assertNotNull(runId);
        assertTrue(enteredFirstCall.await(5, TimeUnit.SECONDS));

        ResponseEntity<Void> stopResponse = restTemplate.postForEntity(
                "/api/sales/nl2sql/stop?runId=" + runId,
                null,
                Void.class);
        assertEquals(HttpStatus.NO_CONTENT, stopResponse.getStatusCode());

        releaseFirstCall.countDown();

        List<String> remainingLines = new ArrayList<>();
        String line;
        while ((line = reader.readLine()) != null) {
            remainingLines.add(line);
        }
        reader.close();
        conn.disconnect();

        String remaining = String.join("\n", remainingLines);
        assertTrue(remaining.contains("CANCELLED"));
        assertTrue(remaining.contains("event:complete"));
        assertEquals(1, calls.get());
        awaitActiveCountZero();
    }

    @Test
    void cancelsWorkflowWhenClientDisconnectsMidStream() throws Exception {
        AtomicInteger calls = new AtomicInteger(0);
        CountDownLatch enteredFirstCall = new CountDownLatch(1);
        CountDownLatch releaseFirstCall = new CountDownLatch(1);

        when(chatModel.call(any(Prompt.class))).thenAnswer(invocation -> {
            int attempt = calls.incrementAndGet();
            if (attempt == 1) {
                enteredFirstCall.countDown();
                releaseFirstCall.await(5, TimeUnit.SECONDS);
                return new ChatResponse(List.of(new Generation(new AssistantMessage(
                        """
                        {"action":"EXECUTE","sql":"SELECT wrong_column FROM products","message":null}
                        """))));
            }
            throw new AssertionError("Should not reach second LLM attempt after client disconnect.");
        });

        HttpURLConnection conn = openSseConnection("断连测试", null);
        assertEquals(200, conn.getResponseCode());
        BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
        String runId = readUntilRunId(reader);
        assertNotNull(runId);
        assertTrue(enteredFirstCall.await(5, TimeUnit.SECONDS));

        // 模拟浏览器直接关闭标签页断开 TCP 连接
        reader.close();
        conn.disconnect();
        Thread.sleep(100);

        releaseFirstCall.countDown();
        awaitActiveCountZero();
        Thread.sleep(100);
        assertEquals(1, calls.get());
    }

    @Test
    void returns400WithoutStartingStreamWhenQuestionIsBlank() {
        HttpHeaders headers = new HttpHeaders();
        headers.setAccept(List.of(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON));
        ResponseEntity<JsonNode> response = restTemplate.exchange(
                "/api/sales/nl2sql/stream?question=   ",
                HttpMethod.GET,
                new HttpEntity<>(headers),
                JsonNode.class);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals("question must not be blank.", response.getBody().get("message").asText());
        assertEquals(0, sqlStreamService.activeStreamCount());
    }

    private HttpURLConnection openSseConnection(String question, String runId) throws Exception {
        String encodedQuestion = URLEncoder.encode(question, StandardCharsets.UTF_8);
        String url = "http://localhost:" + port + "/api/sales/nl2sql/stream?question=" + encodedQuestion;
        if (runId != null) {
            url += "&runId=" + URLEncoder.encode(runId, StandardCharsets.UTF_8);
        }
        HttpURLConnection conn = (HttpURLConnection) URI.create(url).toURL().openConnection();
        conn.setRequestMethod("GET");
        conn.setRequestProperty("Accept", MediaType.TEXT_EVENT_STREAM_VALUE);
        conn.setConnectTimeout(5_000);
        conn.setReadTimeout(10_000);
        return conn;
    }

    private String readUntilRunId(BufferedReader reader) throws Exception {
        String line;
        while ((line = reader.readLine()) != null) {
            if (line.startsWith("data:")) {
                String json = line.substring("data:".length()).trim();
                JsonNode node = objectMapper.readTree(json);
                if (node.has("runId") && !node.get("runId").isNull()) {
                    return node.get("runId").asText();
                }
            }
        }
        return null;
    }

    private static List<String> readAllLines(HttpURLConnection conn) throws Exception {
        List<String> lines = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                lines.add(line);
            }
        } finally {
            conn.disconnect();
        }
        return lines;
    }

    private void awaitActiveCountZero() throws InterruptedException {
        long deadline = System.currentTimeMillis() + 3_000L;
        while (sqlStreamService.activeStreamCount() > 0 && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertEquals(0, sqlStreamService.activeStreamCount(), "Expected activeStreams to be cleaned up.");
    }
}
