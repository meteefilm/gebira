package io.github.meteefilm.gebira.openapi;

import org.springdoc.core.customizers.GlobalOpenApiCustomizer;
import org.springdoc.core.customizers.GlobalOperationCustomizer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

@AutoConfiguration
@ConditionalOnClass({GlobalOpenApiCustomizer.class, GlobalOperationCustomizer.class})
public class ModeOpenApiAutoConfiguration {
    @Bean
    GlobalOperationCustomizer gebiraModeContractCapture() {
        return ModeOpenApiCustomizer::capture;
    }

    @Bean
    @Order(Ordered.LOWEST_PRECEDENCE)
    GlobalOpenApiCustomizer gebiraModeOpenApiCustomizer() {
        return ModeOpenApiCustomizer::customize;
    }
}
