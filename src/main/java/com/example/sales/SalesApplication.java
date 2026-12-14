package com.example.sales;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

import java.sql.SQLException;

/**
 * Spring Boot 应用启动入口，并向容器注册 SalesRepository Bean。
 */
@SpringBootApplication
public class SalesApplication {

    public static void main(String[] args) {
        SpringApplication.run(SalesApplication.class, args);
    }

    /**
     * 初始化一份带默认订单数据的 H2 内存库，并装配 JdbcSalesRepository 交给 Spring 容器管理。
     */
    @Bean
    public SalesRepository salesRepository() throws SQLException {
        String jdbcUrl = H2SalesDatabase.memoryUrl("sales_web");
        H2SalesDatabase.resetSchema(jdbcUrl, "sa", "");
        H2SalesDatabase.seedDefaultData(jdbcUrl, "sa", "");
        return new JdbcSalesRepository(jdbcUrl, "sa", "");
    }
}
