package io.saasforge.verification.application;

import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.verification.adapter.memory.InMemoryVerificationRepository;
import io.saasforge.verification.application.command.ConsumeVerifiedChallengeCommand;
import io.saasforge.verification.application.command.CreateEmailChallengeCommand;
import io.saasforge.verification.application.command.CreateSmsChallengeCommand;
import io.saasforge.verification.application.command.CreateVerificationChallengeCommand;
import io.saasforge.verification.application.command.VerifyChallengeCommand;
import io.saasforge.verification.application.result.VerificationChallengeResult;
import io.saasforge.verification.application.result.VerificationConsumptionResult;
import io.saasforge.verification.domain.VerificationPurpose;

import static io.saasforge.verification.TestVerificationPurposes.SERVICE_REQUEST;
import static io.saasforge.verification.TestVerificationPurposes.ACTION_CONFIRM;
import static io.saasforge.verification.TestVerificationPurposes.CONTACT_VERIFY;
import static io.saasforge.verification.TestVerificationPurposes.LOGIN;
import static io.saasforge.verification.TestVerificationPurposes.ORDER_SUBMIT;
import static io.saasforge.verification.TestVerificationPurposes.EXTERNAL_ENROLLMENT;
import io.saasforge.verification.domain.VerificationChallenge;
import io.saasforge.verification.domain.VerificationChannel;
import io.saasforge.verification.domain.VerificationGrant;
import io.saasforge.verification.port.SendVerificationCodeCommand;
import io.saasforge.verification.port.VerificationNotificationPort;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class VerificationApplicationServiceTest {

    private static final Instant NOW = Instant.parse("2026-07-27T10:00:00Z");
    private static final Long NEW_TENANT_ID = 2093184399095910402L;

    @Test
    void customerCanCreateAndVerifyEmailChallengeWithoutGrant() {
        VerificationApplicationService service = service(new RecordingNotificationPort(true));
        SecurityContext context = customerContext(Set.of(
                "verification:email:create",
                "verification:email:verify",
                "verification:email:consume"
        ));
        VerificationChallengeResult created = service.createEmailChallenge(new CreateEmailChallengeCommand(
                context,
                CONTACT_VERIFY,
                "customer@example.com",
                "CUSTOMER_DOCUMENT",
                "1001",
                "127.0.0.1",
                "device-1"
        ));

        var verified = service.verifyChallenge(new VerifyChallengeCommand(
                context,
                created.challengeId(),
                "123456",
                CONTACT_VERIFY,
                "CUSTOMER_DOCUMENT",
                "1001"
        , false));

        assertThat(verified.verified()).isTrue();
        assertThat(verified.recipientMask()).isEqualTo("c***@example.com");
    }

    @Test
    void sysUserCannotVerifyCustomerChallenge() {
        VerificationApplicationService service = service(new RecordingNotificationPort(true));
        SecurityContext customer = customerContext(Set.of("verification:email:create", "verification:email:verify"));
        VerificationChallengeResult created = service.createEmailChallenge(new CreateEmailChallengeCommand(
                customer,
                CONTACT_VERIFY,
                "customer@example.com",
                "CUSTOMER_DOCUMENT",
                "1001",
                "127.0.0.1",
                "device-1"
        ));
        SecurityContext sysUser = sysUserContext(Set.of("verification:email:verify"));

        assertThatThrownBy(() -> service.verifyChallenge(new VerifyChallengeCommand(
                sysUser,
                created.challengeId(),
                "123456",
                CONTACT_VERIFY,
                "CUSTOMER_DOCUMENT",
                "1001"
        , false))).isInstanceOf(VerificationException.class)
                .hasMessageContaining("verification challenge is not found");
    }

    @Test
    void verifiesExplicitGrantSmsPurposeAndSubject() {
        VerificationApplicationService service = service(new RecordingNotificationPort(true));
        var created = service.createSmsChallenge(new CreateSmsChallengeCommand(
                sessionContext(),
                SERVICE_REQUEST,
                "15755362637",
                "channel_onboarding_application",
                null,
                "203.0.113.10",
                "device-1"
        ));

        var verified = service.verifyChallenge(new VerifyChallengeCommand(
                sessionContext(),
                created.challengeId(),
                "123456"
        , SERVICE_REQUEST, "channel_onboarding_application", null, false));

        assertThat(verified.verified()).isTrue();
    }

    @Test
    void rejectsVerificationWithoutExplicitPurposeAndActionBinding() {
        VerificationApplicationService service = service(new RecordingNotificationPort(true));
        var created = service.createSmsChallenge(createChallengeCommand());

        assertThatThrownBy(() -> service.verifyChallenge(new VerifyChallengeCommand(
                sessionContext(), created.challengeId(), "123456", null, null, null, false)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsDifferentGrantSubject() {
        InMemoryVerificationRepository repository = new InMemoryVerificationRepository();
        repository.saveGrant(sessionGrant(1002L, SERVICE_REQUEST));
        VerificationApplicationService service = service(
                repository,
                new RecordingNotificationPort(true),
                Clock.fixed(NOW, ZoneOffset.UTC),
                new AtomicLong(3000L)
        );
        var created = service.createSmsChallenge(createChallengeCommand());

        assertThatThrownBy(() -> service.verifyChallenge(new VerifyChallengeCommand(
                sessionContext(1002L, SERVICE_REQUEST),
                created.challengeId(),
                "123456"
        , SERVICE_REQUEST, "channel_onboarding_application", null, false))).isInstanceOf(VerificationException.class)
                .hasMessageContaining("verification challenge is not found");
    }

    @Test
    void requiresChallengePurposePermission() {
        VerificationApplicationService service = service(new RecordingNotificationPort(true));
        var created = service.createSmsChallenge(createChallengeCommand());

        assertThatThrownBy(() -> service.verifyChallenge(new VerifyChallengeCommand(
                sessionContext(1001L, EXTERNAL_ENROLLMENT),
                created.challengeId(),
                "123456"
        , SERVICE_REQUEST, "channel_onboarding_application", null, false))).isInstanceOf(VerificationException.class)
                .hasMessageContaining("verification operation is forbidden");
    }

    @Test
    void preAuthEmailChallengeCanOnlyBeVerifiedThroughPreAuthBinding() {
        VerificationApplicationService service = service(new RecordingNotificationPort(true));
        SecurityContext preAuth = anonymousPreAuthContext(Set.of("verification:email:create", "verification:email:verify"));
        VerificationChallengeResult created = service.createChallenge(new CreateVerificationChallengeCommand(
                preAuth,
                VerificationChannel.EMAIL,
                LOGIN,
                "customer@example.com",
                "PRE_AUTH_LOGIN",
                "login-1",
                "127.0.0.1",
                "device-1",
                true
        ));

        assertThatThrownBy(() -> service.verifyChallenge(new VerifyChallengeCommand(
                customerContext(Set.of("verification:email:verify")),
                created.challengeId(),
                "123456",
                LOGIN,
                "PRE_AUTH_LOGIN",
                "login-1",
                false
        ))).isInstanceOf(VerificationException.class)
                .hasMessageContaining("verification challenge is not found");

        var verified = service.verifyChallenge(new VerifyChallengeCommand(
                preAuth,
                created.challengeId(),
                "123456",
                LOGIN,
                "PRE_AUTH_LOGIN",
                "login-1",
                true
        ));

        assertThat(verified.verified()).isTrue();
    }

    @Test
    void emailChallengeCannotBeConsumedAsSms() {
        VerificationApplicationService service = service(new RecordingNotificationPort(true));
        SecurityContext context = customerContext(Set.of(
                "verification:email:create",
                "verification:email:verify",
                "verification:email:consume"
        ));
        VerificationChallengeResult created = createAndVerifyEmailChallenge(service, context, "customer@example.com", "1001");

        assertThatThrownBy(() -> service.consumeVerifiedChallenge(new ConsumeVerifiedChallengeCommand(
                context,
                CONTACT_VERIFY,
                "CUSTOMER_DOCUMENT",
                "1001",
                created.challengeId(),
                VerificationChannel.SMS,
                null
        ))).isInstanceOf(VerificationException.class)
                .hasMessageContaining("verification challenge is not found");
    }

    @Test
    void emailChallengeCannotBeConsumedWithDifferentRecipient() {
        VerificationApplicationService service = service(new RecordingNotificationPort(true));
        SecurityContext context = customerContext(Set.of(
                "verification:email:create",
                "verification:email:verify",
                "verification:email:consume"
        ));
        VerificationChallengeResult created = createAndVerifyEmailChallenge(service, context, "customer@example.com", "1001");

        assertThatThrownBy(() -> service.consumeVerifiedChallenge(new ConsumeVerifiedChallengeCommand(
                context,
                CONTACT_VERIFY,
                "CUSTOMER_DOCUMENT",
                "1001",
                created.challengeId(),
                VerificationChannel.EMAIL,
                "other@example.com"
        ))).isInstanceOf(VerificationException.class)
                .hasMessageContaining("verification challenge is not found");
    }

    @Test
    void challengeLookupAndVerificationAreIsolatedBySourceApp() {
        VerificationApplicationService service = service(new RecordingNotificationPort(true));
        SecurityContext firstApp = customerContext(Set.of("verification:email:create", "verification:email:verify"));
        SecurityContext secondApp = withApp(firstApp, 2L, "other-app");
        VerificationChallengeResult first = service.createEmailChallenge(new CreateEmailChallengeCommand(
                firstApp,
                CONTACT_VERIFY,
                "customer@example.com",
                "CUSTOMER_DOCUMENT",
                "1001",
                "127.0.0.1",
                "device-1"
        ));

        assertThatThrownBy(() -> service.verifyChallenge(new VerifyChallengeCommand(
                secondApp,
                first.challengeId(),
                "123456",
                CONTACT_VERIFY,
                "CUSTOMER_DOCUMENT",
                "1001"
        , false))).isInstanceOf(VerificationException.class)
                .hasMessageContaining("verification challenge is not found");

        VerificationChallengeResult second = service.createEmailChallenge(new CreateEmailChallengeCommand(
                secondApp,
                CONTACT_VERIFY,
                "customer@example.com",
                "CUSTOMER_DOCUMENT",
                "1001",
                "127.0.0.1",
                "device-1"
        ));

        assertThat(second.challengeId()).isNotEqualTo(first.challengeId());
    }

    @Test
    void createsSmsChallengeAndSendsNotification() {
        RecordingNotificationPort notificationPort = new RecordingNotificationPort(true);
        VerificationApplicationService service = service(notificationPort);

        var result = service.createSmsChallenge(new CreateSmsChallengeCommand(
                sessionContext(),
                SERVICE_REQUEST,
                "15755362637",
                "channel_onboarding_application",
                null,
                "203.0.113.10",
                "device-1"
        ));

        assertThat(result.challengeId()).isEqualTo(3001L);
        assertThat(result.recipientMask()).isEqualTo("+86****2637");
        assertThat(notificationPort.commands).hasSize(1);
        assertThat(notificationPort.commands.getFirst().variables()).containsEntry("code", "123456");
    }

    @Test
    void createsSmsChallengeWithNewTenantNotificationContext() {
        InMemoryVerificationRepository repository = new InMemoryVerificationRepository();
        repository.saveGrant(sessionGrant(NEW_TENANT_ID, 1002L, SERVICE_REQUEST));
        RecordingNotificationPort notificationPort = new RecordingNotificationPort(true);
        VerificationApplicationService service = service(
                repository,
                notificationPort,
                Clock.fixed(NOW, ZoneOffset.UTC),
                new AtomicLong(3000L)
        );

        service.createSmsChallenge(new CreateSmsChallengeCommand(
                newTenantSessionContext(),
                SERVICE_REQUEST,
                "15850570616",
                "channel_onboarding_application",
                "2093256465807593473",
                "203.0.113.10",
                "device-new-tenant"
        ));

        assertThat(notificationPort.commands).singleElement()
                .extracting(SendVerificationCodeCommand::context)
                .extracting(context -> context.tenantContext().tenantId())
                .isEqualTo(NEW_TENANT_ID);
    }

    @Test
    void verifyChallengeRejectsWrongCodeAndLocksAfterFiveAttempts() {
        InMemoryVerificationRepository repository = new InMemoryVerificationRepository();
        VerificationApplicationService service = service(repository, new RecordingNotificationPort(true),
                Clock.fixed(NOW, ZoneOffset.UTC), new AtomicLong(3000L));
        var created = service.createSmsChallenge(new CreateSmsChallengeCommand(
                sessionContext(),
                SERVICE_REQUEST,
                "15755362637",
                "channel_onboarding_application",
                null,
                "203.0.113.10",
                "device-1"
        ));

        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> service.verifyChallenge(new VerifyChallengeCommand(
                    sessionContext(),
                    created.challengeId(),
                    "000000",
                    SERVICE_REQUEST,
                    "channel_onboarding_application",
                    null
            , false))).isInstanceOf(VerificationException.class)
                    .hasMessageContaining("verification code is invalid");
            assertThat(repository.findChallengeById(sessionContext().tenantId(), created.challengeId()).orElseThrow().attemptCount())
                    .isEqualTo(i + 1);
        }

        assertThatThrownBy(() -> service.verifyChallenge(new VerifyChallengeCommand(
                sessionContext(),
                created.challengeId(),
                "000000",
                SERVICE_REQUEST,
                "channel_onboarding_application",
                null
        , false))).isInstanceOf(VerificationException.class)
                    .hasMessageContaining("verification challenge is locked");
        var locked = repository.findChallengeById(sessionContext().tenantId(), created.challengeId()).orElseThrow();
        assertThat(locked.attemptCount()).isEqualTo(5);
        assertThat(locked.status()).isEqualTo(io.saasforge.verification.domain.VerificationChallengeStatus.LOCKED);
    }

    @Test
    void emailDeliveryFailureUsesEmailErrorContract() {
        VerificationApplicationService service = service(new RecordingNotificationPort(false));
        SecurityContext context = customerContext(Set.of("verification:email:create"));

        assertThatThrownBy(() -> service.createEmailChallenge(new CreateEmailChallengeCommand(
                context,
                CONTACT_VERIFY,
                "customer@example.com",
                "CUSTOMER_DOCUMENT",
                "1001",
                "127.0.0.1",
                "device-1"
        ))).isInstanceOf(VerificationException.class)
                .extracting(error -> ((VerificationException) error).errorCode())
                .isEqualTo("VERIFICATION_EMAIL_SEND_FAILED");
    }

    @Test
    void consumesVerifiedChallengeOnce() {
        VerificationApplicationService service = service(new RecordingNotificationPort(true));
        SecurityContext context = sessionContext();
        var created = service.createSmsChallenge(new CreateSmsChallengeCommand(
                context,
                SERVICE_REQUEST,
                "15755362637",
                "channel_onboarding_application",
                "draft-1",
                "203.0.113.10",
                "device-1"
        ));
        service.verifyChallenge(new VerifyChallengeCommand(
                context,
                created.challengeId(),
                "123456",
                SERVICE_REQUEST,
                "channel_onboarding_application",
                "draft-1"
        , false));

        var consumed = service.consumeVerifiedChallenge(new ConsumeVerifiedChallengeCommand(
                context,
                SERVICE_REQUEST,
                "channel_onboarding_application",
                "draft-1",
                created.challengeId()
        ));

        assertThat(consumed.recipientAddress()).isEqualTo("+8615755362637");
        assertThatThrownBy(() -> service.consumeVerifiedChallenge(new ConsumeVerifiedChallengeCommand(
                context,
                SERVICE_REQUEST,
                "channel_onboarding_application",
                "draft-1",
                created.challengeId()
        ))).isInstanceOf(VerificationException.class)
                .hasMessageContaining("verification challenge is already consumed");
    }

    @Test
    void rejectsConsumingVerifiedChallengeWhenCommandBizIdDoesNotMatchChallengeBizId() {
        InMemoryVerificationRepository repository = new InMemoryVerificationRepository();
        VerificationApplicationService service = service(
                repository,
                new RecordingNotificationPort(true),
                Clock.fixed(NOW, ZoneOffset.UTC),
                new AtomicLong(3000L)
        );
        SecurityContext context = sessionContext();
        var created = service.createSmsChallenge(new CreateSmsChallengeCommand(
                context,
                SERVICE_REQUEST,
                "15755362637",
                "channel_onboarding_application",
                null,
                "203.0.113.10",
                "device-1"
        ));
        service.verifyChallenge(new VerifyChallengeCommand(
                context,
                created.challengeId(),
                "123456",
                SERVICE_REQUEST,
                "channel_onboarding_application",
                null
        , false));

        assertThatThrownBy(() -> service.consumeVerifiedChallenge(new ConsumeVerifiedChallengeCommand(
                context,
                SERVICE_REQUEST,
                "channel_onboarding_application",
                "draft-1",
                created.challengeId()
        ))).isInstanceOf(VerificationException.class)
                .hasMessageContaining("verification challenge is not found");
        assertThat(repository.findChallengeById(1L, created.challengeId()).orElseThrow().status())
                .isEqualTo(io.saasforge.verification.domain.VerificationChallengeStatus.VERIFIED);
    }

    @Test
    void rejectsGrantPurposeMismatch() {
        VerificationApplicationService service = service(new RecordingNotificationPort(true));

        assertThatThrownBy(() -> service.createSmsChallenge(new CreateSmsChallengeCommand(
                sessionContext(1001L, EXTERNAL_ENROLLMENT),
                SERVICE_REQUEST,
                "15755362637",
                "channel_onboarding_application",
                null,
                "203.0.113.10",
                "device-1"
        ))).isInstanceOf(VerificationException.class)
                .hasMessageContaining("verification operation is forbidden");
    }

    @Test
    void expiresActiveChallengeBeforeCreatingAnotherOne() {
        InMemoryVerificationRepository repository = new InMemoryVerificationRepository();
        RecordingNotificationPort notificationPort = new RecordingNotificationPort(true);
        AtomicLong ids = new AtomicLong(3000L);
        SecurityContext context = sessionContext();
        VerificationApplicationService service = service(
                repository,
                notificationPort,
                Clock.fixed(NOW, ZoneOffset.UTC),
                ids
        );
        var first = service.createSmsChallenge(new CreateSmsChallengeCommand(
                context,
                SERVICE_REQUEST,
                "15755362637",
                "channel_onboarding_application",
                null,
                "203.0.113.10",
                "device-1"
        ));
        VerificationApplicationService laterService = service(
                repository,
                notificationPort,
                Clock.fixed(NOW.plusSeconds(301), ZoneOffset.UTC),
                ids
        );

        var second = laterService.createSmsChallenge(new CreateSmsChallengeCommand(
                context,
                SERVICE_REQUEST,
                "15755362637",
                "channel_onboarding_application",
                null,
                "203.0.113.10",
                "device-1"
        ));

        assertThat(repository.findChallengeById(1L, first.challengeId()).orElseThrow().status())
                .isEqualTo(io.saasforge.verification.domain.VerificationChallengeStatus.EXPIRED);
        assertThat(second.challengeId()).isEqualTo(3002L);
        assertThat(notificationPort.commands).hasSize(2);
    }

    @Test
    void rejectsCreatingAnotherChallengeWhileActiveChallengeExists() {
        VerificationApplicationService service = service(new RecordingNotificationPort(true));
        SecurityContext context = sessionContext();
        service.createSmsChallenge(new CreateSmsChallengeCommand(
                context,
                SERVICE_REQUEST,
                "15755362637",
                "channel_onboarding_application",
                null,
                "203.0.113.10",
                "device-1"
        ));

        assertThatThrownBy(() -> service.createSmsChallenge(new CreateSmsChallengeCommand(
                context,
                SERVICE_REQUEST,
                "15755362637",
                "channel_onboarding_application",
                null,
                "203.0.113.10",
                "device-1"
        ))).isInstanceOf(VerificationException.class)
                .hasMessageContaining("sms send limit exceeded");
    }

    @Test
    void consumesVerifiedChallengeAfterExpiryWhenCodeWasVerifiedBeforeExpiry() {
        InMemoryVerificationRepository repository = new InMemoryVerificationRepository();
        AtomicLong ids = new AtomicLong(3000L);
        SecurityContext context = sessionContext();
        VerificationApplicationService service = service(
                repository,
                new RecordingNotificationPort(true),
                Clock.fixed(NOW, ZoneOffset.UTC),
                ids
        );
        var created = service.createSmsChallenge(new CreateSmsChallengeCommand(
                context,
                SERVICE_REQUEST,
                "15755362637",
                "channel_onboarding_application",
                "draft-1",
                "203.0.113.10",
                "device-1"
        ));
        service.verifyChallenge(new VerifyChallengeCommand(
                context,
                created.challengeId(),
                "123456",
                SERVICE_REQUEST,
                "channel_onboarding_application",
                "draft-1"
        , false));
        repository.saveChallenge(repository.findChallengeById(1L, created.challengeId())
                .orElseThrow()
                .markExpired(NOW.plusSeconds(301)));
        VerificationApplicationService laterService = service(
                repository,
                new RecordingNotificationPort(true),
                Clock.fixed(NOW.plusSeconds(301), ZoneOffset.UTC),
                ids
        );

        VerificationConsumptionResult consumed = laterService.consumeVerifiedChallenge(new ConsumeVerifiedChallengeCommand(
                context,
                SERVICE_REQUEST,
                "channel_onboarding_application",
                "draft-1",
                created.challengeId()
        ));

        assertThat(consumed.challengeId()).isEqualTo(created.challengeId());
        assertThat(consumed.purpose()).isEqualTo(SERVICE_REQUEST);
        assertThat(consumed.bizType()).isEqualTo("channel_onboarding_application");
        assertThat(consumed.bizId()).isEqualTo("draft-1");
    }

    @Test
    void createsSmsChallengeForHongKongPhone() {
        InMemoryVerificationRepository repository = new InMemoryVerificationRepository();
        VerificationApplicationService service = service(
                repository,
                new RecordingNotificationPort(true),
                Clock.fixed(NOW, ZoneOffset.UTC),
                new AtomicLong(3000L)
        );

        var result = service.createSmsChallenge(new CreateSmsChallengeCommand(
                sessionContext(),
                SERVICE_REQUEST,
                "9123 4567",
                "channel_onboarding_application",
                null,
                "203.0.113.10",
                "device-1"
        ));

        assertThat(result.recipientMask()).isEqualTo("+85****4567");
        VerificationChallenge challenge = repository.findChallengeById(1L, result.challengeId()).orElseThrow();
        assertThat(challenge.recipientNormalized()).isEqualTo("+85291234567");
    }

    @Test
    void rejectsEntryGrantForSmsCreation() {
        InMemoryVerificationRepository repository = new InMemoryVerificationRepository();
        repository.saveGrant(entryGrant(1001L, SERVICE_REQUEST));
        VerificationApplicationService service = service(
                repository,
                new RecordingNotificationPort(true),
                Clock.fixed(NOW, ZoneOffset.UTC),
                new AtomicLong(3000L)
        );

        assertThatThrownBy(() -> service.createSmsChallenge(new CreateSmsChallengeCommand(
                entryContext(),
                SERVICE_REQUEST,
                "+85291234567",
                "channel_onboarding_application",
                null,
                "203.0.113.10",
                "device-1"
        ))).isInstanceOf(VerificationException.class)
                .hasMessageContaining("forbidden");
    }

    @Test
    void rejectsPhoneDailyLimit() {
        InMemoryVerificationRepository repository = new InMemoryVerificationRepository();
        RecordingNotificationPort notificationPort = new RecordingNotificationPort(true);
        AtomicLong ids = new AtomicLong(3000L);
        VerificationApplicationService service = service(repository, notificationPort, Clock.fixed(NOW, ZoneOffset.UTC), ids);
        for (int i = 0; i < 5; i++) {
            long grantId = 2000L + i;
            repository.saveGrant(sessionGrant(grantId, SERVICE_REQUEST));
            service.createSmsChallenge(new CreateSmsChallengeCommand(
                    sessionContext(grantId, SERVICE_REQUEST),
                    SERVICE_REQUEST,
                    "+85291234567",
                    "channel_onboarding_application",
                    null,
                    "203.0.113.10",
                    "device-" + i
            ));
        }

        repository.saveGrant(sessionGrant(3000L, SERVICE_REQUEST));
        assertThatThrownBy(() -> service.createSmsChallenge(new CreateSmsChallengeCommand(
                sessionContext(3000L, SERVICE_REQUEST),
                SERVICE_REQUEST,
                "+85291234567",
                "channel_onboarding_application",
                null,
                "203.0.113.11",
                "device-9"
        ))).isInstanceOf(VerificationException.class)
                .hasMessageContaining("sms send limit exceeded");
    }

    @Test
    void resendsPendingChallengeAfterIntervalInsteadOfCreatingNewActiveChallenge() {
        InMemoryVerificationRepository repository = new InMemoryVerificationRepository();
        RecordingNotificationPort notificationPort = new RecordingNotificationPort(true);
        AtomicLong ids = new AtomicLong(3000L);
        VerificationApplicationService service = service(repository, notificationPort, Clock.fixed(NOW, ZoneOffset.UTC), ids);
        var first = service.createSmsChallenge(new CreateSmsChallengeCommand(
                sessionContext(),
                SERVICE_REQUEST,
                "+85291234567",
                "channel_onboarding_application",
                null,
                "203.0.113.10",
                "device-1"
        ));
        VerificationApplicationService serviceAfterInterval = service(
                repository,
                notificationPort,
                Clock.fixed(Instant.parse("2026-07-27T10:02:00Z"), ZoneOffset.UTC),
                ids
        );

        var second = serviceAfterInterval.createSmsChallenge(new CreateSmsChallengeCommand(
                sessionContext(),
                SERVICE_REQUEST,
                "+85291234567",
                "channel_onboarding_application",
                null,
                "203.0.113.10",
                "device-1"
        ));

        assertThat(second.challengeId()).isEqualTo(first.challengeId());
        VerificationChallenge challenge = repository.findChallengeById(1L, first.challengeId()).orElseThrow();
        assertThat(challenge.sendCount()).isEqualTo(2);
    }

    @Test
    void serializesConcurrentSmsChallengeCreationAcrossServiceInstances() throws Exception {
        RacingActiveChallengeRepository repository = new RacingActiveChallengeRepository();
        RecordingNotificationPort notificationPort = new RecordingNotificationPort(true);
        AtomicLong ids = new AtomicLong(3000L);
        VerificationApplicationService firstService = service(
                repository,
                notificationPort,
                Clock.fixed(NOW, ZoneOffset.UTC),
                ids
        );
        VerificationApplicationService secondService = service(
                repository,
                notificationPort,
                Clock.fixed(NOW, ZoneOffset.UTC),
                ids
        );
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<?> first = executor.submit(() -> firstService.createSmsChallenge(createChallengeCommand()));
            Future<?> second = executor.submit(() -> secondService.createSmsChallenge(createChallengeCommand()));

            int successes = 0;
            int rejected = 0;
            for (Future<?> future : List.of(first, second)) {
                try {
                    future.get(2, TimeUnit.SECONDS);
                    successes++;
                } catch (ExecutionException exception) {
                    assertThat(exception.getCause()).isInstanceOf(VerificationException.class)
                            .hasMessageContaining("sms send limit exceeded");
                    rejected++;
                }
            }

            assertThat(successes).isEqualTo(1);
            assertThat(rejected).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void serializesConcurrentSmsChallengeCreationAcrossGrantsSharingRecipient() throws Exception {
        RacingActiveChallengeRepository repository = new RacingActiveChallengeRepository();
        repository.saveGrant(sessionGrant(1002L, SERVICE_REQUEST));
        RecordingNotificationPort notificationPort = new RecordingNotificationPort(true);
        AtomicLong ids = new AtomicLong(3000L);
        VerificationProperties.Policy policy = new VerificationProperties.Policy();
        policy.setPhoneDailyLimit(1);
        VerificationApplicationService firstService = service(
                repository, notificationPort, Clock.fixed(NOW, ZoneOffset.UTC), ids, policy
        );
        VerificationApplicationService secondService = service(
                repository, notificationPort, Clock.fixed(NOW, ZoneOffset.UTC), ids, policy
        );
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<?> first = executor.submit(() -> firstService.createSmsChallenge(createChallengeCommand(1001L)));
            Future<?> second = executor.submit(() -> secondService.createSmsChallenge(createChallengeCommand(1002L)));

            int successes = 0;
            int rejected = 0;
            for (Future<?> future : List.of(first, second)) {
                try {
                    future.get(2, TimeUnit.SECONDS);
                    successes++;
                } catch (ExecutionException exception) {
                    assertThat(exception.getCause()).isInstanceOf(VerificationException.class)
                            .hasMessageContaining("sms send limit exceeded");
                    rejected++;
                }
            }

            assertThat(successes).isEqualTo(1);
            assertThat(rejected).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
    }

    private static VerificationApplicationService service(VerificationNotificationPort notificationPort) {
        return service(
                new InMemoryVerificationRepository(),
                notificationPort,
                Clock.fixed(NOW, ZoneOffset.UTC),
                new AtomicLong(3000L)
        );
    }

    private static VerificationApplicationService service(
            InMemoryVerificationRepository repository,
            VerificationNotificationPort notificationPort,
            Clock clock,
            AtomicLong ids
    ) {
        return service(repository, notificationPort, clock, ids, new VerificationProperties.Policy());
    }

    private static VerificationApplicationService service(
            InMemoryVerificationRepository repository,
            VerificationNotificationPort notificationPort,
            Clock clock,
            AtomicLong ids,
            VerificationProperties.Policy policy
    ) {
        if (repository.findGrantById(1L, 1001L).isEmpty()) {
            repository.saveGrant(sessionGrant(1001L, SERVICE_REQUEST));
        }
        return new VerificationApplicationService(
                repository,
                new VerificationFailureRecorder(repository),
                notificationPort,
                ids::incrementAndGet,
                () -> "123456",
                value -> "hash:" + value,
                new VerificationProperties()::normalizePhone,
                phone -> phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4),
                value -> value == null ? null : value.trim().toLowerCase(java.util.Locale.ROOT),
                value -> value == null || value.isBlank() ? "" : value.charAt(0) + "***" + value.substring(value.indexOf('@')),
                clock,
                policy
        );
    }

    private static SecurityContext sessionContext() {
        return sessionContext(1001L, SERVICE_REQUEST);
    }

    private static CreateSmsChallengeCommand createChallengeCommand() {
        return createChallengeCommand(1001L);
    }

    private static CreateSmsChallengeCommand createChallengeCommand(Long grantId) {
        return new CreateSmsChallengeCommand(
                sessionContext(grantId, SERVICE_REQUEST),
                SERVICE_REQUEST,
                "+85291234567",
                "channel_onboarding_application",
                null,
                "203.0.113.10",
                "device-1"
        );
    }

    private static SecurityContext sessionContext(Long grantId, VerificationPurpose purpose) {
        Set<String> scopes = Set.of("verification:sms:create", "verification:sms:verify");
        Set<String> permissions = new LinkedHashSet<>(scopes);
        permissions.add(GrantAuthenticationService.purposeScope(purpose));
        return new SecurityContext(
                new TenantContext(1L, "grant", "GRANT", "Grant", 0L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.GRANT, grantId, "Grant", null),
                scopes,
                Set.copyOf(permissions),
                List.of(),
                null,
                Set.of(),
                Set.of(),
                "trace-1",
                AuthenticationMethod.BEARER
        );
    }

    private static SecurityContext newTenantSessionContext() {
        Set<String> scopes = Set.of("verification:sms:create", "verification:sms:verify");
        Set<String> permissions = new LinkedHashSet<>(scopes);
        permissions.add(GrantAuthenticationService.purposeScope(SERVICE_REQUEST));
        return new SecurityContext(
                new TenantContext(NEW_TENANT_ID, "new-tenant", "GRANT", "New Tenant", 0L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.GRANT, 1002L, "New Tenant Grant", null),
                scopes,
                Set.copyOf(permissions),
                List.of(),
                null,
                Set.of(),
                Set.of(),
                "trace-new-tenant",
                AuthenticationMethod.BEARER
        );
    }

    private static SecurityContext entryContext() {
        return sessionContext();
    }

    private static SecurityContext customerContext(Set<String> permissions) {
        return authenticatedContext(PrincipalType.CUSTOMER, 3001L, "Customer", permissions);
    }

    private static SecurityContext sysUserContext(Set<String> permissions) {
        return authenticatedContext(PrincipalType.SYS_USER, 2001L, "Sys User", permissions);
    }

    private static SecurityContext anonymousPreAuthContext(Set<String> permissions) {
        return SecurityContext.anonymousRequest(
                new TenantContext(1L, "tenant-1", "TENANT", "Tenant", 0L),
                new AppContext(1L, "app-one", "App One", 0L), "trace-1", "pre-auth:test", permissions);
    }

    private static SecurityContext authenticatedContext(
            PrincipalType principalType,
            Long principalId,
            String displayName,
            Set<String> permissions
    ) {
        return new SecurityContext(
                new TenantContext(1L, "tenant-1", "TENANT", "Tenant", 0L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(principalType, principalId, displayName, principalType == io.saasforge.security.PrincipalType.SYS_USER ? "INTERNAL" : null),
                Set.of(),
                permissions,
                List.of(),
                "trace-1"
        );
    }

    private static SecurityContext withApp(SecurityContext context, Long appId, String appCode) {
        return new SecurityContext(
                context.tenantContext(),
                new AppContext(appId, appCode, appCode, 0L),
                context.actor(),
                context.roleCodes(),
                context.permissionCodes(),
                context.dataScopes(),
                context.traceId()
        );
    }

    private static VerificationChallengeResult createAndVerifyEmailChallenge(
            VerificationApplicationService service,
            SecurityContext context,
            String emailAddress,
            String bizId
    ) {
        VerificationChallengeResult created = service.createEmailChallenge(new CreateEmailChallengeCommand(
                context,
                CONTACT_VERIFY,
                emailAddress,
                "CUSTOMER_DOCUMENT",
                bizId,
                "127.0.0.1",
                "device-1"
        ));
        service.verifyChallenge(new VerifyChallengeCommand(
                context,
                created.challengeId(),
                "123456",
                CONTACT_VERIFY,
                "CUSTOMER_DOCUMENT",
                bizId
        , false));
        return created;
    }

    private static VerificationGrant sessionGrant(Long grantId, VerificationPurpose purpose) {
        return sessionGrant(1L, grantId, purpose);
    }

    private static VerificationGrant sessionGrant(Long tenantId, Long grantId, VerificationPurpose purpose) {
        return VerificationGrant.session(
                grantId,
                tenantId,
                1L,
                9001L,
                purpose,
                "grant-hash-" + grantId,
                Set.of("verification:sms:create", "verification:sms:verify"),
                NOW.plusSeconds(600),
                "GRANT",
                "9001",
                NOW
        );
    }

    private static VerificationGrant entryGrant(Long grantId, VerificationPurpose purpose) {
        return VerificationGrant.entry(
                grantId,
                1L,
                1L,
                purpose,
                "grant-hash-" + grantId,
                Set.of("verification:grant:derive"),
                NOW.plusSeconds(600),
                "SYS_USER",
                "2001",
                NOW
        );
    }

    private static final class RecordingNotificationPort implements VerificationNotificationPort {

        private final List<SendVerificationCodeCommand> commands = new ArrayList<>();
        private final boolean accepted;

        private RecordingNotificationPort(boolean accepted) {
            this.accepted = accepted;
        }

        @Override
        public boolean send(SendVerificationCodeCommand command) {
            commands.add(command);
            return accepted;
        }
    }

    private static final class RacingActiveChallengeRepository extends InMemoryVerificationRepository {

        private final CountDownLatch activeChallengeLookups = new CountDownLatch(2);

        @Override
        public Optional<VerificationChallenge> findActiveChallengeByGrantAndPurpose(
                Long tenantId,
                Long grantId,
                VerificationPurpose purpose
        ) {
            activeChallengeLookups.countDown();
            try {
                activeChallengeLookups.await(250, TimeUnit.MILLISECONDS);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new AssertionError(exception);
            }
            return super.findActiveChallengeByGrantAndPurpose(tenantId, grantId, purpose);
        }
    }

}
