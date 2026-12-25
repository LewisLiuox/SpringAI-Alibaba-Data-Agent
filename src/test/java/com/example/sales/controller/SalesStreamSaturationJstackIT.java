package com.example.sales.controller;

import com.example.sales.service.SqlStreamService;
import com.fasterxml.jackson.databind.JsonNode;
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
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 阶段 7 A3 真机 jstack 并发压测与线程栈抓包实验（默认 mvn test 不触发）：
 * 1. 并发打满 8 条 nl2sql-stream-* 工作线程与 16 个有界队列槽位（共 24 个在途 SSE）；
 * 2. 第 25 个请求触发 AbortPolicy，立即快速返回 HTTP 503（不阻塞 Tomcat）；
 * 3. 在高水位现场直接调用系统 jcmd 与 jstack 抓取当前 JVM 进程完整线程栈并核对状态。
 * 手动执行：mvn -f sales-practice/pom.xml -o -Dtest=SalesStreamSaturationJstackIT test
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "sales.auth.enabled=false")
@ActiveProfiles("h2")
class SalesStreamSaturationJstackIT {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private SqlStreamService sqlStreamService;

    @MockitoBean
    private ChatModel chatModel;

    @MockitoBean
    private EmbeddingModel embeddingModel;

    @Test
    void capturesRealJstackWhilePoolAndQueueAreSaturatedAndRejects25thWith503() throws Exception {
        CountDownLatch eightWorkersBlocked = new CountDownLatch(8);
        CountDownLatch releaseWorkers = new CountDownLatch(1);
        AtomicInteger callSeq = new AtomicInteger(0);

        when(chatModel.call(any(Prompt.class))).thenAnswer(invocation -> {
            int seq = callSeq.incrementAndGet();
            if (seq <= 8) {
                eightWorkersBlocked.countDown();
            }
            releaseWorkers.await(20, TimeUnit.SECONDS);
            return new ChatResponse(List.of(new Generation(new AssistantMessage(
                    """
                    {"action":"EXECUTE","sql":"SELECT goods_name FROM products ORDER BY id ASC LIMIT 1","message":null}
                    """))));
        });

        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        List<CompletableFuture<Integer>> inFlightStreams = new ArrayList<>();

        try {
            // 1. 一次打入 24 个并发 SSE：前 4 个进核心池、中间 16 个填满队列、最后 4 个迫使线程池扩容到最大 8 条线程
            for (int i = 1; i <= 24; i++) {
                inFlightStreams.add(openSseAsync(httpClient, "busy-" + i));
            }
            assertTrue(eightWorkersBlocked.await(15, TimeUnit.SECONDS),
                    "Expected all 8 worker threads to enter mocked LLM call.");
            awaitActiveCountAtLeast(24);

            // 3. 第 25 个请求到达时：8 在跑 + 16 排队已满，应立刻被 AbortPolicy 拒绝并返回 503
            long start25Ms = System.currentTimeMillis();
            HttpHeaders headers = new HttpHeaders();
            headers.setAccept(List.of(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON));
            ResponseEntity<JsonNode> rejected25 = restTemplate.exchange(
                    "/api/sales/nl2sql/stream?question=" + URLEncoder.encode("overflow-25", StandardCharsets.UTF_8)
                            + "&runId=overflow-25",
                    HttpMethod.GET,
                    new HttpEntity<>(headers),
                    JsonNode.class);
            long elapsed25Ms = System.currentTimeMillis() - start25Ms;

            assertEquals(HttpStatus.SERVICE_UNAVAILABLE, rejected25.getStatusCode());
            assertNotNull(rejected25.getBody());
            assertEquals("Stream service is busy, please retry later.", rejected25.getBody().get("message").asText());
            assertTrue(elapsed25Ms < 2_000L, "Expected fast 503 fail-fast, took " + elapsed25Ms + " ms");
            assertEquals(24, sqlStreamService.activeStreamCount());

            // 4. 趁 8 条线程正卡住，调用真机 jcmd 与 jstack 抓取此 JVM 的现场线程栈
            long pid = ProcessHandle.current().pid();
            String jcmdOut = runTool("jcmd");
            String jstackOut = runTool("jstack", String.valueOf(pid));

            System.out.println("=== REAL jcmd OUTPUT (PID=" + pid + ") ===");
            System.out.println(jcmdOut);
            System.out.println("=== REAL jstack STREAM & TOMCAT THREAD SNIPPETS ===");
            printThreadBlocks(jstackOut, "nl2sql-stream-", "exec-", "HikariPool-1 housekeeper");

            for (int n = 1; n <= 8; n++) {
                assertTrue(jstackOut.contains("\"nl2sql-stream-" + n + "\""),
                        "Expected jstack output to contain nl2sql-stream-" + n);
            }
            assertTrue(jstackOut.contains("com.example.sales.service.SqlWorkflowService"),
                    "Expected jstack stack trace to point to SqlWorkflowService.");
            System.out.printf("=== 25th Request Result === status=%s, elapsedMs=%d, activeStreams=%d%n",
                    rejected25.getStatusCode(), elapsed25Ms, sqlStreamService.activeStreamCount());
        } finally {
            releaseWorkers.countDown();
            for (CompletableFuture<Integer> future : inFlightStreams) {
                assertEquals(200, future.get(20, TimeUnit.SECONDS));
            }
            awaitActiveCountZero();
        }
    }

    private CompletableFuture<Integer> openSseAsync(HttpClient client, String runId) {
        String url = "http://localhost:" + port + "/api/sales/nl2sql/stream?question="
                + URLEncoder.encode("查销量", StandardCharsets.UTF_8)
                + "&runId=" + URLEncoder.encode(runId, StandardCharsets.UTF_8);
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .header("Accept", MediaType.TEXT_EVENT_STREAM_VALUE)
                .timeout(Duration.ofSeconds(30))
                .GET()
                .build();
        return client.sendAsync(request, HttpResponse.BodyHandlers.discarding())
                .thenApply(HttpResponse::statusCode);
    }

    private static String runTool(String... cmd) throws Exception {
        Process process = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String output;
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            output = reader.lines().collect(Collectors.joining("\n"));
        }
        int exitCode = process.waitFor();
        assertEquals(0, exitCode, "Tool command failed: " + String.join(" ", cmd) + "\n" + output);
        return output;
    }

    private static void printThreadBlocks(String jstackOut, String... prefixes) {
        String[] blocks = jstackOut.split("\r?\n\r?\n");
        for (String block : blocks) {
            String firstLine = block.lines().findFirst().orElse("");
            for (String prefix : prefixes) {
                if (firstLine.contains(prefix)) {
                    System.out.println(block);
                    System.out.println();
                    break;
                }
            }
        }
    }

    private void awaitActiveCountAtLeast(int expected) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 10_000L;
        while (sqlStreamService.activeStreamCount() < expected && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertEquals(expected, sqlStreamService.activeStreamCount());
    }

    private void awaitActiveCountZero() throws InterruptedException {
        long deadline = System.currentTimeMillis() + 10_000L;
        while (sqlStreamService.activeStreamCount() > 0 && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertEquals(0, sqlStreamService.activeStreamCount());
    }
}
