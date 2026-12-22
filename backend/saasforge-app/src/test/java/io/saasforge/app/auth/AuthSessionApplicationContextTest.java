package io.saasforge.app.auth;

import io.saasforge.app.auth.otp.OtpLoginApplicationService;
import io.saasforge.app.auth.web.AuthController;
import io.saasforge.authsession.adapter.persistence.mybatis.AuthRefreshSessionMapper;
import io.saasforge.authsession.adapter.persistence.mybatis.AuthRefreshTokenMapper;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.port.RefreshSessionRepository;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.verification.application.VerificationApplicationService;
import io.saasforge.verification.application.VerificationException;
import io.saasforge.verification.application.command.CreateVerificationChallengeCommand;
import io.saasforge.verification.application.command.VerifyChallengeCommand;
import io.saasforge.verification.domain.VerificationChannel;
import io.saasforge.verification.domain.VerificationPurpose;
import io.saasforge.verification.port.VerificationCodeGenerator;
import io.saasforge.verification.port.VerificationNotificationPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers(disabledWithoutDocker = true)
@Import(AuthSessionApplicationContextTest.OtpLoginSmokeConfiguration.class)
class AuthSessionApplicationContextTest {

    private static final VerificationPurpose LOGIN = VerificationPurpose.of("LOGIN");

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private AuthRefreshSessionMapper sessionMapper;

    @Autowired
    private AuthRefreshTokenMapper tokenMapper;

    @Autowired
    private RefreshSessionRepository repository;

    @Autowired
    private RefreshSessionService service;

    @Autowired
    private IamAuthenticationService iamAuthenticationService;

    @Autowired
    private VerificationApplicationService verificationApplicationService;

    @Autowired
    private OtpLoginApplicationService otpLoginApplicationService;

    @Autowired
    private AuthController authController;

    @Autowired
    private io.saasforge.iam.application.directory.DirectoryUserProvisioningService directoryProvisioning;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void directoryProvisioningUsesApplicationTransactions() {
        assertThat(AopUtils.isAopProxy(directoryProvisioning)).isTrue();
    }

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("saasforge.auth.otp-login-secret", () -> "application-context-otp-login-secret-with-at-least-32-bytes");
        registry.add("saasforge.verification.code-secret", () -> "application-context-verification-secret-with-at-least-32-bytes");
    }

    @BeforeEach
    void cleanVerificationTables() {
        jdbcTemplate.execute("truncate audit_log");
        jdbcTemplate.update("delete from verification_challenge");
    }

    @Test
    void registersRefreshSessionBeansInApplicationContext() {
        assertThat(sessionMapper).isNotNull();
        assertThat(tokenMapper).isNotNull();
        assertThat(repository).isNotNull();
        assertThat(service).isNotNull();
    }

    @Test
    void assemblesRealOtpLoginControllerChain() {
        assertThat(iamAuthenticationService).isNotNull();
        assertThat(verificationApplicationService).isNotNull();
        assertThat(otpLoginApplicationService).isNotNull();
        assertThat(authController).isNotNull();
    }

    @Test
    void fiveWrongCodeRequestsPersistNativeFailureCountAndLockThroughTheSpringProxy() {
        assertThat(AopUtils.isAopProxy(verificationApplicationService)).isTrue();
        SecurityContext context = preAuthContext();
        Long challengeId = verificationApplicationService.createChallenge(new CreateVerificationChallengeCommand(
                context,
                VerificationChannel.EMAIL,
                LOGIN,
                "customer@example.com",
                "CUSTOMER_LOGIN",
                "CUSTOMER:1:2001",
                "127.0.0.1",
                "browser-1",
                true
        )).challengeId();

        for (int attempt = 1; attempt <= 5; attempt++) {
            String expectedCode = attempt == 5 ? "VERIFICATION_CHALLENGE_LOCKED" : "VERIFICATION_CODE_INVALID";
            assertThatThrownBy(() -> verificationApplicationService.verifyChallenge(new VerifyChallengeCommand(
                    context,
                    challengeId,
                    "000000",
                    LOGIN,
                    "CUSTOMER_LOGIN",
                    "CUSTOMER:1:2001",
                    true
            ))).isInstanceOf(VerificationException.class)
                    .extracting(error -> ((VerificationException) error).errorCode())
                    .isEqualTo(expectedCode);

            assertThat(jdbcTemplate.queryForObject(
                    "select attempt_count from verification_challenge where id = ?",
                    Integer.class,
                    challengeId
            )).isEqualTo(attempt);
        }

        assertThat(jdbcTemplate.queryForObject(
                "select status from verification_challenge where id = ?",
                String.class,
                challengeId
        )).isEqualTo("LOCKED");
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from audit_log where resource_type='verification_challenge' and resource_id = ?::text and payload->>'result' in ('FAILED', 'LOCKED')",
                Long.class,
                challengeId
        )).isZero();
        assertThatThrownBy(() -> verificationApplicationService.verifyChallenge(new VerifyChallengeCommand(
                context, challengeId, "000000", LOGIN, "CUSTOMER_LOGIN", "CUSTOMER:1:2001", true)))
                .isInstanceOf(VerificationException.class)
                .extracting(error -> ((VerificationException) error).errorCode())
                .isEqualTo("VERIFICATION_CHALLENGE_LOCKED");
        assertThat(jdbcTemplate.queryForObject("select attempt_count from verification_challenge where id=?", Integer.class, challengeId))
                .isEqualTo(5);
    }

    private static SecurityContext preAuthContext() {
        return SecurityContext.anonymousRequest(
                new TenantContext(1L, "admin", "ADMIN", "Admin", 0L),
                new AppContext(1L, "app-one", "App One", 0L),
                "trace-verification-lockout",
                "test-request:AuthSessionApplicationContextTest",
                Set.of(
                        "verification:email:create",
                        "verification:email:verify",
                        "verification:email:consume"
                )
        );
    }

    @TestConfiguration
    static class OtpLoginSmokeConfiguration {

        @Bean
        VerificationNotificationPort verificationNotificationPort() {
            return command -> true;
        }

        @Bean
        VerificationCodeGenerator verificationCodeGenerator() {
            return () -> "123456";
        }
    }
}
