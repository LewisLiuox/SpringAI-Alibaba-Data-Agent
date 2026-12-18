package com.example.sales.service;

import com.example.sales.dto.GeneratedSqlPlan;
import com.example.sales.dto.Nl2SqlAction;
import com.example.sales.dto.SalesNl2SqlResponse;
import com.example.sales.dto.SqlQueryResult;
import com.example.sales.dto.TableMetadata;
import com.example.sales.exception.LlmGatewayException;
import com.fasterxml.jackson.core.JsonProcessingException;

import org.apache.ibatis.jdbc.SQL;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ResponseEntity;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.stereotype.Service;

import java.sql.SQLClientInfoException;
import java.sql.SQLDataException;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;

/**
 * 阶段 5 Text-to-SQL 核心编排服务：
 * 1. 通过 SchemaMetadataService 读取白名单表的实时结构与样本值；
 * 2. 通过 ChatClient 让大模型生成结构化 GeneratedSqlPlan（EXECUTE 或 REJECT）；
 * 3. 通过 ReadOnlySqlExecutor（内置 SqlSafetyValidator AST 安检）在只读与超时保护下执行 SQL，返回 SqlQueryResult。
 */
@Service
public class TextToSqlService {

    static final List<String> ALLOWED_TABLES = List.of("products", "orders", "order_items");

    private static final Logger log = LoggerFactory.getLogger(TextToSqlService.class);

    private final ChatClient chatClient;
    private final SchemaMetadataService schemaMetadataService;
    private final ReadOnlySqlExecutor readOnlySqlExecutor;

    public TextToSqlService(
            ChatClient.Builder chatClientBuilder,
            SchemaMetadataService schemaMetadataService,
            ReadOnlySqlExecutor readOnlySqlExecutor) {
        this.chatClient = chatClientBuilder.build();
        this.schemaMetadataService = schemaMetadataService;
        this.readOnlySqlExecutor = readOnlySqlExecutor;
    }

    public SalesNl2SqlResponse query(String question) {
        return query(question, LocalDate.now());
    }

    /**
     * 执行完整的动态 Text-to-SQL 闭环。
     */
    public SalesNl2SqlResponse query(String question, LocalDate today) {
        // TODO 请独立完成 Text-to-SQL 主编排流程：
        // 1. 判空卫语句：若 question == null || question.isBlank()，抛出 IllegalArgumentException("question must not be blank.")
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException("question must not be blank.");
        }

        // 2. 准备当前日期：LocalDate referenceDate = today == null ? LocalDate.now() : today;
        LocalDate referenceDate = today == null ? LocalDate.now() : today;
        // 3. 现场读取白名单 Schema 并排版：
        //    List<TableMetadata> tables = schemaMetadataService.loadAllowedTables(ALLOWED_TABLES);
        //    String schemaPrompt = schemaMetadataService.formatPromptSchema(tables);

        List<TableMetadata> tables = schemaMetadataService.loadAllowedTables(ALLOWED_TABLES);
        String schemaPrompt = schemaMetadataService.formatPromptSchema(tables);

        GeneratedSqlPlan plan = generateSqlPlan(question, schemaPrompt, referenceDate);
        if (plan.action() == Nl2SqlAction.REJECT) {
            return SalesNl2SqlResponse.ofReject(plan.message());
        }
        else{
            if (plan.sql() == null || plan.sql().isBlank()) {
                throw new LlmGatewayException("LLM returns an Empty SQL.");
            }
            try {
                SqlQueryResult result = readOnlySqlExecutor.execute(plan.sql(), ALLOWED_TABLES);
                return SalesNl2SqlResponse.ofExecute(plan.sql(), result);
            } catch (IllegalArgumentException | IllegalStateException e) {
                log.error("Generated SQL failed validation or execution. sql={}", plan.sql(), e);
                throw new LlmGatewayException("LLM generated an invalid or unsafe SQL query.", e);
            }
        }
    }

    private GeneratedSqlPlan generateSqlPlan(String question, String schemaPrompt, LocalDate referenceDate) {
        String systemPrompt = """
                你是精通 H2 SQL 的只读数据分析助手，负责根据提供的数据库 Schema 将用户提问转化为单条 H2 SELECT 查询。
                当前系统日期：%s

                ## 允许访问的数据库 Schema
                %s

                ## 严格规则
                1. 只能使用上面 Schema 中明确出现的表名、列名和外键关联，不得猜测未出现的表或列。
                2. action 为 EXECUTE 时，sql 只能是单条只读 SELECT（或 WITH ... SELECT）：
                   - 禁止 INSERT、UPDATE、DELETE、DROP、ALTER、TRUNCATE、FOR UPDATE、INTO；
                   - 禁止分号拼接多条语句、禁止输出末尾分号、禁止保留 '?' 占位符、禁止包含 ```sql 代码块；
                   - 日期包含完整结束日时使用左闭右开（如 >= '2026-12-01' AND < '2027-01-01'）；
                   - 若用户未指定返回条数，默认加 LIMIT 100；
                   - 同时出现普通列与聚合函数（如 SUM/COUNT）时必须正确写 GROUP BY。
                3. 若用户要求删改数据、询问 Schema 之外的表，或提问与商品/订单销量统计无关，请把 action 设为 REJECT，sql 填 null，在 message 中用简短礼貌的中文说明拒绝原因。
                """.formatted(referenceDate, schemaPrompt);

        long startNanos = System.nanoTime();
        ResponseEntity<ChatResponse, GeneratedSqlPlan> responseEntity;
        try {
            responseEntity = chatClient.prompt()
                    .system(systemPrompt)
                    .user(question)
                    .call()
                    .responseEntity(GeneratedSqlPlan.class);
        } catch (RuntimeException e) {
            if (SalesIntentExtractor.hasCause(e, JsonProcessingException.class)) {
                throw new LlmGatewayException("Failed to parse generated SQL plan from LLM response.", e);
            }
            throw e;
        }

        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;
        GeneratedSqlPlan plan = responseEntity.entity();
        logMetadata(responseEntity.response(), plan, elapsedMs);
        if (plan == null || plan.action() == null) {
            throw new LlmGatewayException("LLM returned an empty or incomplete SQL plan.");
        }
        return plan;
    }

    private static void logMetadata(ChatResponse response, GeneratedSqlPlan plan, long elapsedMs) {
        String model = response.getMetadata() == null ? "unknown" : response.getMetadata().getModel();
        Usage usage = response.getMetadata() == null ? null : response.getMetadata().getUsage();
        Integer promptTokens = usage == null ? null : usage.getPromptTokens();
        Integer completionTokens = usage == null ? null : usage.getCompletionTokens();
        log.info("LLM nl2sql generated: model={}, action={}, elapsedMs={}, promptTokens={}, completionTokens={}, sql={}",
                model,
                plan == null ? null : plan.action(),
                elapsedMs,
                promptTokens,
                completionTokens,
                plan == null ? null : plan.sql());
    }
}
