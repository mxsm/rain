package com.github.mxsm.rain.uid.config;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConfigurationProperties(prefix = "mxsm.uid.security")
public class UidSecurityProperties {

    private boolean enabled = false;

    private volatile TokenList tokens = TokenList.copyOf(List.of());

    private volatile TokenList adminTokens = TokenList.copyOf(List.of());

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public List<String> getTokens() {
        return tokens.values();
    }

    public void setTokens(List<String> tokens) {
        this.tokens = TokenList.copyOf(tokens);
    }

    public List<String> getAdminTokens() {
        return adminTokens.values();
    }

    public void setAdminTokens(List<String> adminTokens) {
        this.adminTokens = TokenList.copyOf(adminTokens);
    }

    public Set<String> generationTokenSet() {
        return tokens.membership();
    }

    public Set<String> adminTokenSet() {
        return adminTokens.membership();
    }

    private record TokenList(List<String> values, Set<String> membership) {
        static TokenList copyOf(List<String> input) {
            if (input == null || input.isEmpty()) {
                return new TokenList(List.of(), Set.of());
            }
            List<String> values = Collections.unmodifiableList(new ArrayList<>(input));
            return new TokenList(values, Collections.unmodifiableSet(new HashSet<>(values)));
        }
    }
}
