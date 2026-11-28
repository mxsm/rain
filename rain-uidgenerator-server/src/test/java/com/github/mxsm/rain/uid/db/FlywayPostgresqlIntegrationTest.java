package com.github.mxsm.rain.uid.db;

import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers(disabledWithoutDocker = true)
class FlywayPostgresqlIntegrationTest extends DatabaseIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18");

    @Override
    PostgreSQLContainer database() {
        return POSTGRES;
    }

    @Test
    void sdkParsesCustomSnowflakeLayoutsInTheirOwnIssuingDomain() {
        // Each database pins a single layout for the lifetime of its issuing domain.
        try (var domain = new PostgreSQLContainer(POSTGRES.getDockerImageName())) {
            domain.start();
            try (var server = startApplication(domain, "--RAIN_UID_SNOWFLAKE_EPOCH=2020-01-01",
                "--RAIN_UID_SNOWFLAKE_TIMESTAMP_BITS=42", "--RAIN_UID_SNOWFLAKE_MACHINE_ID_BITS=9",
                "--RAIN_UID_SNOWFLAKE_MACHINE_ID=5")) {
                assertSdkParseMatches(server);
            }
        }
    }
}
