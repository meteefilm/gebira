package io.github.meteefilm.gebira.boot;

import io.github.meteefilm.gebira.web.*;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
public class GebiraAutoConfiguration {
    @Bean @ConditionalOnMissingBean
    WriteFailureAdvice gebiraWriteFailureAdvice() { return new WriteFailureAdvice(); }

    @Bean @ConditionalOnMissingBean
    CustomListSchemaNames gebiraSchemaNames() { return new CustomListSchemaNames(); }
}
