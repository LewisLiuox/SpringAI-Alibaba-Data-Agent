package com.example.sales.config;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.protocol.ProtocolVersion;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.data.redis.LettuceClientConfigurationBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Redis 客户端协议配置：
 * 显式使用 RESP2 协议，确保 Lettuce 6.x 与本机 Redis 3.0.504 稳定握手（也完全兼容 Redis 5/6/7）。
 */
@Configuration
@ConditionalOnProperty(name = "sales.cache.enabled", havingValue = "true")
public class RedisClientConfig {

    @Bean
    LettuceClientConfigurationBuilderCustomizer lettuceResp2Customizer() {
        return builder -> builder.clientOptions(
                ClientOptions.builder()
                        .protocolVersion(ProtocolVersion.RESP2)
                        .build());
    }
}
