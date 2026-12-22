package io.saasforge.app.db;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.externalautomation.adapter.persistence.mybatis.ExternalAuthChallengeMapper;
import io.saasforge.externalautomation.adapter.persistence.mybatis.ExternalAutomationEntityConverter;
import io.saasforge.externalautomation.adapter.persistence.mybatis.ExternalSiteAccountMapper;
import io.saasforge.externalautomation.adapter.persistence.mybatis.MybatisPlusExternalAuthChallengeRepository;
import io.saasforge.externalautomation.adapter.persistence.mybatis.MybatisPlusExternalSiteAccountRepository;
import io.saasforge.externalautomation.core.ExternalAuthChallenge;
import io.saasforge.externalautomation.core.ExternalAuthChallengeStatus;
import io.saasforge.externalautomation.core.ExternalAuthChallengeType;
import io.saasforge.externalautomation.core.ExternalAuthMode;
import io.saasforge.externalautomation.core.ExternalSiteAccount;
import io.saasforge.externalautomation.core.ExternalSiteAccountStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Import(ExternalAutomationOptimisticLockIntegrationTest.ExternalAutomationMapperConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
class ExternalAutomationOptimisticLockIntegrationTest {

    private static final Long TENANT_ID = 1L;
    private static final Long ACCOUNT_ID = 980001L;
    private static final Long CHALLENGE_ID = 980002L;
    private static final Instant CREATED_AT = Instant.parse("2026-07-13T10:00:00Z");

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ExternalSiteAccountMapper accountMapper;

    @Autowired
    private ExternalAuthChallengeMapper challengeMapper;

    private MybatisPlusExternalSiteAccountRepository accountRepository;
    private MybatisPlusExternalAuthChallengeRepository challengeRepository;

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void setUpRepositories() {
        jdbcTemplate.update("delete from external_auth_challenge");
        jdbcTemplate.update("delete from external_site_account");
        ExternalAutomationEntityConverter converter = new ExternalAutomationEntityConverter(new tools.jackson.databind.json.JsonMapper());
        accountRepository = new MybatisPlusExternalSiteAccountRepository(accountMapper, converter);
        challengeRepository = new MybatisPlusExternalAuthChallengeRepository(challengeMapper, converter);
    }

    @Test
    void siteAccountRepositorySavesTransitionAndRejectsAStaleSaveWithoutInserting() {
        accountRepository.save(siteAccount());
        ExternalSiteAccount current = accountRepository.findById(1L, TENANT_ID, ACCOUNT_ID).orElseThrow();

        assertThat(current.versionNo()).isOne();
        accountRepository.save(current.markVerified(new io.saasforge.externalautomation.core.CredentialIdentity(41L, 1, 1), new io.saasforge.externalautomation.core.CredentialIdentity(41L, 1, 1), io.saasforge.security.SecurityActor.system(), "async-job:9001", CREATED_AT.plusSeconds(60)));

        assertThatThrownBy(() -> accountRepository.save(
                current.associate(current.credentialAssociation().bind(42L, 302L), adminActor(), null, CREATED_AT.plusSeconds(61))
        )).isInstanceOf(IllegalStateException.class)
                .hasMessage("external site account was modified concurrently");
        ExternalSiteAccount persisted = accountRepository.findById(1L, TENANT_ID, ACCOUNT_ID).orElseThrow();
        assertThat(persisted.status()).isEqualTo(ExternalSiteAccountStatus.ACTIVE);
        assertThat(persisted.owner()).isEqualTo(new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L));
        assertThat(persisted.createdByType()).isEqualTo("SYS_USER");
        assertThat(persisted.createdById()).isEqualTo(1001L);
        assertThat(persisted.updatedByType()).isEqualTo("SYSTEM");
        assertThat(persisted.updatedById()).isNull();
        assertThat(persisted.updatedExecutionReference()).isEqualTo("async-job:9001");
        assertThat(persisted.versionNo()).isEqualTo(2L);
        assertThat(countRows("external_site_account")).isOne();
    }

    @Test
    void authChallengeRepositorySavesTransitionAndRejectsAStaleSaveWithoutInserting() {
        accountRepository.save(siteAccount());
        jdbcTemplate.update("delete from async_job where job_id=9001");
        jdbcTemplate.update("""
                insert into async_job(job_id,tenant_id,source_app_id,execution_scope,job_type,biz_type,biz_id,
                    trigger_mode,status,payload,max_attempts,next_run_at,created_at,updated_at,requested_by_type,requested_by_id)
                values(9001,1,1,'APP','external-account-verify','external-site-account','980001',
                    'SCHEDULED','RUNNING','{"externalSiteAccountId":"980001","credentialVersion":1,"acceptanceVersion":2}',
                    3,now(),now(),now(),'SYS_USER',1001)
                """);
        challengeRepository.save(authChallenge());
        ExternalAuthChallenge current = challengeRepository.findById(1L, TENANT_ID, CHALLENGE_ID).orElseThrow();

        assertThat(current.versionNo()).isZero();
        challengeRepository.save(current.answer("cipher-code", "v1",
                new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.CUSTOMER, 5001L, "Owner", null),
                CREATED_AT.plusSeconds(60)));

        assertThatThrownBy(() -> challengeRepository.save(current.cancel(CREATED_AT.plusSeconds(61))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("external auth challenge was modified concurrently");
        ExternalAuthChallenge persisted = challengeRepository.findById(1L, TENANT_ID, CHALLENGE_ID).orElseThrow();
        assertThat(persisted.status()).isEqualTo(ExternalAuthChallengeStatus.ANSWERED);
        assertThat(persisted.owner()).isEqualTo(new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L));
        assertThat(persisted.checkpointKeyVersion()).isEqualTo("v1");
        assertThat(persisted.responseKeyVersion()).isEqualTo("v1");
        assertThat(persisted.answeredByType()).isEqualTo("CUSTOMER");
        assertThat(persisted.answeredBy()).isEqualTo(5001L);
        assertThat(persisted.versionNo()).isOne();
        assertThat(countRows("external_auth_challenge")).isOne();
    }

    private long countRows(String tableName) {
        return jdbcTemplate.queryForObject("select count(*) from " + tableName, Long.class);
    }

    private static ExternalSiteAccount siteAccount() {
        return ExternalSiteAccount.create(1L, TENANT_ID, ACCOUNT_ID, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), "mock", "main account", "a***", "fingerprint", ExternalAuthMode.PASSWORD, "{}", adminActor(), null, CREATED_AT).associate(new io.saasforge.externalautomation.core.ExternalCredentialAssociation(41L, 301L, 1, null), adminActor(), null, CREATED_AT);
    }

    private static ExternalAuthChallenge authChallenge() {
        return ExternalAuthChallenge.create(1L, TENANT_ID, CHALLENGE_ID, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), ACCOUNT_ID, 9001L, new io.saasforge.externalautomation.core.CredentialIdentity(41L, 1, 1), ExternalAuthChallengeType.SMS, "checkpoint-v1", "v1", CREATED_AT.plusSeconds(300), CREATED_AT);
    }

    private static io.saasforge.security.SecurityActor adminActor() {
        return new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL");
    }

    @TestConfiguration
    @MapperScan(basePackageClasses = {ExternalSiteAccountMapper.class, ExternalAuthChallengeMapper.class,
            io.saasforge.app.auth.dingtalk.persistence.ExternalLoginAttemptMapper.class})
    static class ExternalAutomationMapperConfiguration {
    }
}
