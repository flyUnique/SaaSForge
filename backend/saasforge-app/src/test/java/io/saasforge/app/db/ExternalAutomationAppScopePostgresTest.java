package io.saasforge.app.db;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.externalautomation.adapter.persistence.mybatis.ExternalAuthChallengeMapper;
import io.saasforge.externalautomation.adapter.persistence.mybatis.ExternalAutomationEntityConverter;
import io.saasforge.externalautomation.adapter.persistence.mybatis.ExternalSiteAccountMapper;
import io.saasforge.externalautomation.adapter.persistence.mybatis.MybatisPlusExternalAuthChallengeRepository;
import io.saasforge.externalautomation.adapter.persistence.mybatis.MybatisPlusExternalSiteAccountRepository;
import io.saasforge.externalautomation.core.ExternalAccountOwner;
import io.saasforge.externalautomation.core.ExternalAuthChallenge;
import io.saasforge.externalautomation.core.ExternalAuthChallengeType;
import io.saasforge.externalautomation.core.ExternalAuthMode;
import io.saasforge.externalautomation.core.ExternalSiteAccount;
import io.saasforge.externalautomation.port.ExternalSiteAccountFilter;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ExternalAutomationAppScopePostgresTest {
    @Test
    void accountAndChallengeQueriesKeepSameTenantAndOwnerSeparateAcrossAppsAndIndependentDeletion() throws Exception {
        try (var database = new PostgreSQLContainer("postgres:16-alpine")) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            PlatformSchemaFixture.initialize(source);
            PlatformSchemaFixture.seedScope(source, 11L, 21L);
            PlatformSchemaFixture.seedScope(source, 12L, 21L);
            var configuration = new MybatisConfiguration();
            configuration.addMapper(ExternalSiteAccountMapper.class);
            configuration.addMapper(ExternalAuthChallengeMapper.class);
            var interceptor = new MybatisPlusInterceptor();
            interceptor.addInnerInterceptor(new OptimisticLockerInnerInterceptor());
            interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.POSTGRE_SQL));
            var factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(source);
            factory.setConfiguration(configuration);
            factory.setPlugins(interceptor);
            var session = new SqlSessionTemplate(factory.getObject());
            var converter = new ExternalAutomationEntityConverter(new tools.jackson.databind.json.JsonMapper());
            var accounts = new MybatisPlusExternalSiteAccountRepository(session.getMapper(ExternalSiteAccountMapper.class), converter);
            var challenges = new MybatisPlusExternalAuthChallengeRepository(session.getMapper(ExternalAuthChallengeMapper.class), converter);
            var now = Instant.parse("2026-10-11T04:00:00Z");
            var actor = new SecurityActor(PrincipalType.SYS_USER, 31L, "Owner", "INTERNAL");
            var owner = new ExternalAccountOwner("SYS_USER", 31L);
            accounts.save(ExternalSiteAccount.create(11L, 21L, 301L, owner, "test-site", "same-name", "***", "a".repeat(64), ExternalAuthMode.PASSWORD, "{}", actor, null, now.minusSeconds(600)).associate(new io.saasforge.externalautomation.core.ExternalCredentialAssociation(41L, 301L, 1, null), actor, null, now.minusSeconds(600)));
            accounts.save(ExternalSiteAccount.create(12L, 21L, 302L, owner, "test-site", "same-name", "***", "a".repeat(64), ExternalAuthMode.PASSWORD, "{}", actor, null, now.minusSeconds(600)).associate(new io.saasforge.externalautomation.core.ExternalCredentialAssociation(41L, 301L, 1, null), actor, null, now.minusSeconds(600)));
            assertThat(accounts.findById(12L, 21L, 301L)).isEmpty();
            assertThat(accounts.findPage(11L, 21L, ExternalSiteAccountFilter.empty(), 0, 10).records())
                    .extracting(ExternalSiteAccount::accountId).containsExactly(301L);
            assertThat(accounts.findPage(12L, 21L, ExternalSiteAccountFilter.empty(), 0, 10).records())
                    .extracting(ExternalSiteAccount::accountId).containsExactly(302L);
            assertThat(accounts.deleteById(12L, 21L, 301L)).isFalse();
            var jdbc = new JdbcTemplate(source);
            jdbc.update("""
                    insert into async_job(job_id,tenant_id,source_app_id,execution_scope,job_type,biz_type,biz_id,trigger_mode,status,payload,
                        max_attempts,next_run_at,created_at,updated_at,requested_by_type,requested_by_id)
                    values(401,21,11,'APP','external-account-verify','external-site-account','301','MANUAL','RUNNING',
                        '{"externalSiteAccountId":"301","credentialVersion":1,"acceptanceVersion":2}',1,now(),now(),now(),'SYS_USER',31)
                    """);
            var challenge = ExternalAuthChallenge.create(11L, 21L, 501L, owner, 301L, 401L, new io.saasforge.externalautomation.core.CredentialIdentity(41L, 1, 1), ExternalAuthChallengeType.SMS, "checkpoint-test-cipher", "test-key", now.minusSeconds(1), now.minusSeconds(600));
            challenges.save(challenge);
            assertThat(challenges.findById(12L, 21L, 501L)).isEmpty();
            assertThat(challenges.findActiveByJobId(12L, 21L, 401L)).isEmpty();
            assertThat(challenges.findById(11L, 21L, 501L)).contains(challenge);
            assertThat(accounts.deleteById(11L, 21L, 301L)).isTrue();
            jdbc.update("delete from async_job where source_app_id=11 and tenant_id=21 and job_id=401");
            challenges.save(challenge.expire(now));
            assertThat(challenges.findById(11L, 21L, 501L).orElseThrow().sourceAppId()).isEqualTo(11L);
            assertThat(accounts.findById(12L, 21L, 302L)).isPresent();
            var retention = new io.saasforge.externalautomation.adapter.retention.ExternalAuthChallengeRetentionContributor(
                    session.getMapper(ExternalAuthChallengeMapper.class));
            var wrongContext = new io.saasforge.retention.core.RetentionCleanupContext(21L, 12L, 901L,
                    now.plusSeconds(180 * 86400L), now, false, io.saasforge.retention.core.RetentionResourceScope.APP);
            assertThat(retention.findCandidates(wrongContext, null, 10).candidates()).isEmpty();
            assertThat(retention.apply(wrongContext, io.saasforge.retention.core.RetentionAction.DELETE, List.of(501L)).deletedCount()).isZero();
            assertThat(challenges.findById(11L, 21L, 501L)).isPresent();
            var ownContext = new io.saasforge.retention.core.RetentionCleanupContext(21L, 11L, 901L,
                    now.plusSeconds(180 * 86400L), now, false, io.saasforge.retention.core.RetentionResourceScope.APP);
            assertThat(retention.findCandidates(ownContext, null, 10).candidates()).hasSize(1);
            assertThat(retention.apply(ownContext, io.saasforge.retention.core.RetentionAction.DELETE, List.of(501L)).deletedCount()).isEqualTo(1);
        }
    }
}
