package com.github.mxsm.rain.uid.config;

import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
@Profile("prod")
class ProductionCredentialValidation {

    private static final Set<String> EXAMPLES = Set.of("change-me", "change-me-admin", "...");

    @Bean
    static BeanFactoryPostProcessor verifyProductionCredentials(Environment environment) {
        return ignored -> {
            Binder binder = Binder.get(environment);
            if (binder.bind("mxsm.uid.security.enabled", Boolean.class).orElse(true)) {
                validate(binder, "mxsm.uid.security.tokens");
                validate(binder, "mxsm.uid.security.admin-tokens");
            }
        };
    }

    private static void validate(Binder binder, String key) {
        List<String> tokens = binder.bind(key, Bindable.listOf(String.class)).orElse(List.of());
        if (tokens.isEmpty() || tokens.stream().anyMatch(token -> token == null || token.isBlank()
            || token.contains("${") || EXAMPLES.contains(token.strip()))) {
            throw new IllegalStateException("Configure production credentials for " + key);
        }
    }
}
