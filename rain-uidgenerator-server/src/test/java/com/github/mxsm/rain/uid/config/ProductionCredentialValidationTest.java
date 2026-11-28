package com.github.mxsm.rain.uid.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;

class ProductionCredentialValidationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withUserConfiguration(ProductionCredentialValidation.class);

    @Test
    void productionRequiresBothDeclaredRolesAndRejectsSampleOrUnresolvedValues() {
        var prod = runner.withPropertyValues("spring.profiles.active=prod", "mxsm.uid.security.tokens=issued-reader");
        for (String value : new String[]{"", " ", "change-me-admin", "${UNDEFINED_CREDENTIAL}", "issued-admin,change-me"}) {
            prod.withPropertyValues("mxsm.uid.security.admin-tokens=" + value).run(context ->
                assertThat(context.getStartupFailure()).hasMessageContaining("mxsm.uid.security.admin-tokens")
                    .hasMessageNotContaining("issued-admin").hasMessageNotContaining("change-me"));
        }
        prod.run(context -> assertThat(context.getStartupFailure()).hasMessageContaining("mxsm.uid.security.admin-tokens"));
        runner.withPropertyValues("spring.profiles.active=prod", "mxsm.uid.security.admin-tokens=issued-admin")
            .run(context -> assertThat(context.getStartupFailure()).hasMessageContaining("mxsm.uid.security.tokens"));
        prod.withPropertyValues("mxsm.uid.security.admin-tokens=issued-admin")
            .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void localProfileStartsWithDevelopmentDefaults() {
        runner.withPropertyValues("spring.profiles.active=local").run(context -> assertThat(context).hasNotFailed());
    }
}
