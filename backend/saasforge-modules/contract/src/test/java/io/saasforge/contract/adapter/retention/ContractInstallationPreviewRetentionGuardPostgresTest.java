package io.saasforge.contract.adapter.retention;

import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class ContractInstallationPreviewRetentionGuardPostgresTest {
    @Container static final PostgreSQLContainer PG = new PostgreSQLContainer("postgres:16-alpine");

    @Test
    void protectsRequestsAndProofsWithoutCrossingCandidateOrTenantBoundaries() {
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword()));
        jdbc.execute("create table async_job(job_id bigint primary key,tenant_id bigint,source_app_id bigint)");
        jdbc.execute("create table contract_installation_preview_request(id bigint primary key,app_id bigint,operation_tenant_id bigint,async_job_id bigint)");
        jdbc.execute("create table contract_installation_preview_proof(id bigint primary key,app_id bigint,request_id bigint,async_job_id bigint)");
        jdbc.update("insert into async_job values (101,1,10),(102,1,10),(103,1,10),(201,1,20),(301,2,10)");
        jdbc.update("insert into contract_installation_preview_request values (11,10,1,101),(12,10,1,null),(21,20,1,201),(31,10,2,301)");
        jdbc.update("insert into contract_installation_preview_proof values (1,10,12,102)");
        var guard = new ContractInstallationPreviewRetentionGuard(jdbc);

        assertThat(guard.supports("async-job")).isTrue();
        assertThat(guard.supports("async-job-failed")).isTrue();
        assertThat(guard.supports("async-job-payload")).isFalse();
        assertThat(guard.blockedResourceIds(1L, Set.of(101L,102L,103L,301L), Instant.EPOCH))
                .containsExactlyInAnyOrder(101L,102L);
        assertThat(guard.blockedResourceIds(1L, Set.of(201L), Instant.EPOCH)).containsExactly(201L);
        assertThat(guard.blockedResourceIds(2L, Set.of(301L), Instant.EPOCH)).containsExactly(301L);
    }
}
