package io.saasforge.verification.application;

import io.saasforge.security.SecurityContext;
import io.saasforge.verification.application.command.ConsumeVerifiedChallengeCommand;
import io.saasforge.verification.application.command.CreateEmailChallengeCommand;
import io.saasforge.verification.application.command.CreateSmsChallengeCommand;
import io.saasforge.verification.application.command.CreateVerificationChallengeCommand;
import io.saasforge.verification.application.command.VerifyChallengeCommand;
import io.saasforge.verification.application.result.SmsChallengeResult;
import io.saasforge.verification.application.result.VerificationChallengeResult;
import io.saasforge.verification.application.result.VerificationConsumptionResult;
import io.saasforge.verification.application.result.VerifyChallengeResult;
import io.saasforge.verification.domain.VerificationAttemptResult;
import io.saasforge.verification.domain.VerificationChallenge;
import io.saasforge.verification.domain.VerificationChallengeStatus;
import io.saasforge.verification.domain.VerificationChannel;
import io.saasforge.verification.domain.VerificationGrantType;
import io.saasforge.verification.domain.VerificationPurpose;
import io.saasforge.verification.domain.VerificationSubjectType;
import io.saasforge.verification.port.SendVerificationCodeCommand;
import io.saasforge.verification.port.VerificationCodeGenerator;
import io.saasforge.verification.port.VerificationCodeHasher;
import io.saasforge.verification.port.VerificationEmailMasker;
import io.saasforge.verification.port.VerificationEmailNormalizer;
import io.saasforge.verification.port.VerificationNotificationPort;
import io.saasforge.verification.port.VerificationPhoneNormalizer;
import io.saasforge.verification.port.VerificationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;

public class VerificationApplicationService {

    private static final Logger log = LoggerFactory.getLogger(VerificationApplicationService.class);
    private static final String CODE_HASH_PREFIX = "verification-code:";
    private static final String RECIPIENT_HASH_PREFIX = "verification-recipient:";
    private static final String CLIENT_IP_HASH_PREFIX = "verification-client-ip:";
    private static final String DEVICE_HASH_PREFIX = "verification-device:";

    private final VerificationRepository repository;
    private final VerificationFailureRecorder failureRecorder;
    private final VerificationNotificationPort notificationPort;
    private final Supplier<Long> idSupplier;
    private final VerificationCodeGenerator codeGenerator;
    private final VerificationCodeHasher codeHasher;
    private final VerificationPhoneNormalizer phoneNormalizer;
    private final Function<String, String> phoneMasker;
    private final VerificationEmailNormalizer emailNormalizer;
    private final VerificationEmailMasker emailMasker;
    private final Clock clock;
    private final VerificationProperties.Policy policy;

    public VerificationApplicationService(
            VerificationRepository repository,
            VerificationFailureRecorder failureRecorder,
            VerificationNotificationPort notificationPort,
            Supplier<Long> idSupplier,
            VerificationCodeGenerator codeGenerator,
            VerificationCodeHasher codeHasher,
            VerificationPhoneNormalizer phoneNormalizer,
            Function<String, String> phoneMasker,
            VerificationEmailNormalizer emailNormalizer,
            VerificationEmailMasker emailMasker,
            Clock clock,
            VerificationProperties.Policy policy
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.failureRecorder = Objects.requireNonNull(failureRecorder, "failureRecorder must not be null");
        this.notificationPort = Objects.requireNonNull(notificationPort, "notificationPort must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.codeGenerator = Objects.requireNonNull(codeGenerator, "codeGenerator must not be null");
        this.codeHasher = Objects.requireNonNull(codeHasher, "codeHasher must not be null");
        this.phoneNormalizer = Objects.requireNonNull(phoneNormalizer, "phoneNormalizer must not be null");
        this.phoneMasker = Objects.requireNonNull(phoneMasker, "phoneMasker must not be null");
        this.emailNormalizer = Objects.requireNonNull(emailNormalizer, "emailNormalizer must not be null");
        this.emailMasker = Objects.requireNonNull(emailMasker, "emailMasker must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.policy = policy == null ? new VerificationProperties.Policy() : policy;
    }

    @Transactional
    public SmsChallengeResult createSmsChallenge(CreateSmsChallengeCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        VerificationChallengeResult result = createChallenge(new CreateVerificationChallengeCommand(
                command.context(),
                VerificationChannel.SMS,
                command.purpose(),
                command.phoneNumber(),
                command.bizType(),
                command.bizId(),
                command.clientIp(),
                command.deviceId(),
                false
        ));
        return new SmsChallengeResult(result.challengeId(), result.recipientMask(), result.expiresAt());
    }

    @Transactional
    public VerificationChallengeResult createEmailChallenge(CreateEmailChallengeCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        return createChallenge(new CreateVerificationChallengeCommand(
                command.context(),
                VerificationChannel.EMAIL,
                command.purpose(),
                command.emailAddress(),
                command.bizType(),
                command.bizId(),
                command.clientIp(),
                command.deviceId(),
                false
        ));
    }

    @Transactional
    public VerificationChallengeResult createChallenge(CreateVerificationChallengeCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        SecurityContext context = Objects.requireNonNull(command.context(), "context must not be null");
        VerificationPurpose purpose = Objects.requireNonNull(command.purpose(), "purpose must not be null");
        VerificationChannel channel = Objects.requireNonNull(command.channel(), "channel must not be null");
        VerificationSubjectBinding binding = subjectBinding(context, purpose, channel, command.preAuth());
        requireScope(context, binding.createScope());
        VerificationRecipientAddress recipient = recipientAddress(channel, command.recipientAddress());
        String clientIpHash = hashOptional(CLIENT_IP_HASH_PREFIX, command.clientIp());
        String deviceHash = hashOptional(DEVICE_HASH_PREFIX, command.deviceId());
        return repository.withSmsChallengeDecisionLocks(
                context.tenantId(), lockOwnerId(context, binding), purpose,
                recipient.hash(), clientIpHash, deviceHash, () -> {
            requireSessionGrant(binding, context);
            return createChallengeLocked(
                    command, context, binding, recipient, clientIpHash, deviceHash
            );
        });
    }

    private VerificationChallengeResult createChallengeLocked(
            CreateVerificationChallengeCommand command,
            SecurityContext context,
            VerificationSubjectBinding binding,
            VerificationRecipientAddress recipient,
            String clientIpHash,
            String deviceHash
    ) {
        Instant now = clock.instant();
        VerificationChallenge activeChallenge = repository.findActiveChallengeBySubjectAction(
                context.tenantId(), context.appId(), binding.purpose(), command.channel(), binding.subjectType(), binding.subjectId(),
                trimToNull(command.bizType()), trimToNull(command.bizId())
        ).orElse(null);
        if (activeChallenge != null) {
            if (activeChallenge.expiredAt(now)) {
                repository.saveChallenge(activeChallenge.markExpired(now));
                activeChallenge = null;
            } else if (activeChallenge.status() == VerificationChallengeStatus.VERIFIED) {
                throw VerificationException.activeChallengeExists();
            } else if (activeChallenge.lastSentAt().plusSeconds(policy.getSendIntervalSeconds()).isAfter(now)) {
                throw VerificationException.sendLimitExceeded(command.channel());
            }
        }
        enforceSendLimits(
                context.tenantId(), lockOwnerId(context, binding), binding.purpose(), command.channel(), recipient.hash(),
                clientIpHash, deviceHash, now
        );
        if (activeChallenge != null) {
            String code = requireGeneratedCode(codeGenerator.generate());
            VerificationChallenge resent = activeChallenge.resent(
                    codeHasher.hash(CODE_HASH_PREFIX + code), now.plus(policy.getCodeTtl()), now
            );
            sendChallenge(context, resent, code, now);
            return new VerificationChallengeResult(
                    resent.id(), command.channel(), resent.recipientMask(), resent.expiresAt()
            );
        }

        String code = requireGeneratedCode(codeGenerator.generate());
        VerificationChallenge challenge = VerificationChallenge.pending(
                idSupplier.get(),
                context.tenantId(),
                context.appId(),
                binding.grantId(),
                command.channel(),
                binding.purpose(),
                binding.subjectType(),
                binding.subjectId(),
                trimToNull(command.bizType()),
                trimToNull(command.bizId()),
                recipient.address(),
                recipient.normalized(),
                recipient.hash(),
                clientIpHash,
                deviceHash,
                recipient.mask(),
                codeHasher.hash(CODE_HASH_PREFIX + code),
                now.plus(policy.getCodeTtl()),
                context.traceId(),
                now
        );
        sendChallenge(context, challenge, code, now);
        return new VerificationChallengeResult(
                challenge.id(), command.channel(), challenge.recipientMask(), challenge.expiresAt()
        );
    }

    private void sendChallenge(SecurityContext context, VerificationChallenge challenge, String code, Instant now) {
        repository.saveChallenge(challenge);
        boolean accepted = notificationPort.send(new SendVerificationCodeCommand(
                context,
                challenge.id(),
                challenge.channel(),
                challenge.purpose(),
                challenge.recipientAddress(),
                challenge.recipientNormalized(),
                challenge.recipientHash(),
                challenge.recipientMask(),
                code,
                challenge.sendCount(),
                Map.of("code", code),
                challenge.bizType(),
                challenge.bizId(),
                challenge.expiresAt()
        ));
        if (!accepted) {
            VerificationChallenge cancelled = challenge.markCancelled(clock.instant());
            repository.saveChallenge(cancelled);
            log.warn(
                    "verificationChallengeSendFailed tenantId={} sourceAppId={} challengeId={} purpose={} channel={} bizType={} bizId={} traceId={}",
                    challenge.tenantId(),
                    challenge.sourceAppId(),
                    challenge.id(),
                    challenge.purpose(),
                    challenge.channel(),
                    challenge.bizType(),
                    challenge.bizId(),
                    context.traceId()
            );
            throw VerificationException.sendFailed(challenge.channel());
        }
        logAttempt(context, challenge, VerificationAttemptResult.SENT);
    }

    @Transactional
    public VerifyChallengeResult verifyChallenge(VerifyChallengeCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        SecurityContext context = Objects.requireNonNull(command.context(), "context must not be null");
        VerificationChallenge candidate = findChallengeForContext(context, command.challengeId());
        VerificationPurpose purpose = command.purpose();
        VerificationSubjectBinding binding = subjectBinding(context, purpose, candidate.channel(), command.preAuth());
        requireScope(context, binding.verifyScope());
        VerificationChallenge challenge = challengeForSubjectAction(
                candidate, binding, purpose, command.bizType(), command.bizId()
        );
        Instant now = clock.instant();
        if (challenge.status() == VerificationChallengeStatus.CONSUMED) {
            throw VerificationException.alreadyConsumed();
        }
        if (challenge.status() == VerificationChallengeStatus.LOCKED) {
            throw verificationFailure(failureRecorder.recordRejectedCode(
                    context, challenge.id(), policy.getMaxAttempts(), now
            ));
        }
        if (challenge.status() == VerificationChallengeStatus.EXPIRED || challenge.expiredAt(now)) {
            throw verificationFailure(failureRecorder.recordRejectedCode(
                    context, challenge.id(), policy.getMaxAttempts(), now
            ));
        }
        if (challenge.status() == VerificationChallengeStatus.VERIFIED) {
            return new VerifyChallengeResult(challenge.id(), true, challenge.recipientMask());
        }
        if (challenge.status() != VerificationChallengeStatus.PENDING) {
            throw VerificationException.notFound();
        }
        String code = normalizeCode(command.code());
        if (codeHasher.hash(CODE_HASH_PREFIX + code).equals(challenge.codeHash())) {
            VerificationChallenge verified = challenge.markVerified(now);
            repository.saveChallenge(verified);
            logAttempt(context, verified, VerificationAttemptResult.VERIFIED);
            return new VerifyChallengeResult(verified.id(), true, verified.recipientMask());
        }
        throw verificationFailure(failureRecorder.recordRejectedCode(
                context, challenge.id(), policy.getMaxAttempts(), now
        ));
    }

    @Transactional
    public VerificationConsumptionResult consumeVerifiedChallenge(ConsumeVerifiedChallengeCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        VerificationPurpose purpose = Objects.requireNonNull(command.purpose(), "purpose must not be null");
        SecurityContext context = Objects.requireNonNull(command.context(), "context must not be null");
        VerificationChallenge candidate = findChallengeForContext(context, command.challengeId());
        VerificationSubjectBinding binding = subjectBinding(context, purpose, candidate.channel(), command.preAuth());
        requireScope(context, binding.consumeScope());
        VerificationChallenge challenge = challengeForSubjectAction(
                candidate, binding, purpose, command.bizType(), command.bizId()
        );
        requireExpectedConsumptionBinding(command, challenge);
        Instant now = clock.instant();
        if (challenge.status() == VerificationChallengeStatus.CONSUMED) {
            throw VerificationException.alreadyConsumed();
        }
        boolean verifiedChallenge = challenge.status() == VerificationChallengeStatus.VERIFIED
                || (challenge.status() == VerificationChallengeStatus.EXPIRED && challenge.verifiedAt() != null);
        if (!verifiedChallenge && (challenge.status() == VerificationChallengeStatus.EXPIRED || challenge.expiredAt(now))) {
            failureRecorder.recordExpiredChallenge(context, challenge.id(), now);
            throw VerificationException.challengeExpired();
        }
        if (!verifiedChallenge) {
            throw VerificationException.notFound();
        }
        VerificationChallenge consumed = challenge.markConsumed(now);
        repository.saveChallenge(consumed);
        logAttempt(context, consumed, VerificationAttemptResult.CONSUMED);
        return new VerificationConsumptionResult(
                consumed.id(),
                consumed.recipientAddress(),
                consumed.recipientMask(),
                consumed.purpose(),
                consumed.bizType(),
                consumed.bizId()
        );
    }

    private void enforceSendLimits(
            Long tenantId,
            Long grantId,
            VerificationPurpose purpose,
            VerificationChannel channel,
            String recipientHash,
            String clientIpHash,
            String deviceHash,
            Instant now
    ) {
        List<VerificationChallenge> recipientChallenges = repository.findRecentChallengesByRecipientHash(
                tenantId, purpose, recipientHash, now.minus(Duration.ofDays(1))
        );
        boolean grantIntervalExceeded = grantId != null && recipientChallenges.stream()
                .filter(challenge -> grantId.equals(challenge.grantId()))
                .anyMatch(challenge -> !challenge.lastSentAt()
                        .isBefore(now.minusSeconds(policy.getSendIntervalSeconds())));
        if (grantIntervalExceeded || sendCount(recipientChallenges) >= policy.getPhoneDailyLimit()) {
            throw VerificationException.sendLimitExceeded(channel);
        }
        if (clientIpHash != null && sendCount(repository.findRecentChallengesByClientIpHash(
                tenantId, purpose, clientIpHash, now.minus(Duration.ofHours(1))
        )) >= policy.getIpHourlyLimit()) {
            throw VerificationException.sendLimitExceeded(channel);
        }
        if (deviceHash != null && sendCount(repository.findRecentChallengesByDeviceHash(
                tenantId, purpose, deviceHash, now.minus(Duration.ofHours(1))
        )) >= policy.getDeviceHourlyLimit()) {
            throw VerificationException.sendLimitExceeded(channel);
        }
    }

    private void requireSessionGrant(VerificationSubjectBinding binding, SecurityContext context) {
        if (binding.grantId() == null) {
            return;
        }
        if (repository.findGrantById(context.tenantId(), binding.grantId())
                .filter(grant -> grant.sourceAppId().equals(context.appId()))
                .filter(grant -> grant.grantType() == VerificationGrantType.SESSION)
                .isEmpty()) {
            throw VerificationException.forbidden();
        }
    }

    private String hashOptional(String prefix, String value) {
        String normalized = trimToNull(value);
        return normalized == null ? null : codeHasher.hash(prefix + normalized);
    }

    private static int sendCount(List<VerificationChallenge> challenges) {
        return challenges.stream().mapToInt(VerificationChallenge::sendCount).sum();
    }

    private void logAttempt(
            SecurityContext context,
            VerificationChallenge challenge,
            VerificationAttemptResult result
    ) {
        log.info(
                "verificationAttemptObserved tenantId={} sourceAppId={} challengeId={} purpose={} channel={} result={} bizType={} bizId={} actorType={} actorId={} traceId={}",
                context.tenantId(),
                challenge.sourceAppId(),
                challenge.id(),
                challenge.purpose(),
                challenge.channel(),
                result,
                challenge.bizType(),
                challenge.bizId(),
                context.actor().actorType(),
                actorId(context),
                context.traceId()
        );
    }

    private VerificationSubjectBinding subjectBinding(
            SecurityContext context,
            VerificationPurpose purpose,
            VerificationChannel channel,
            boolean preAuth
    ) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(purpose, "purpose must not be null");
        Objects.requireNonNull(channel, "channel must not be null");
        if (preAuth) {
            return new VerificationSubjectBinding(
                    VerificationSubjectType.PRE_AUTH,
                    "pre-auth",
                    null,
                    purpose,
                    createScope(channel),
                    verifyScope(channel),
                    consumeScope(channel)
            );
        }
        return switch (context.actor().actorType()) {
            case GRANT -> grantBinding(context, purpose, channel);
            case CUSTOMER -> authenticatedBinding(context, VerificationSubjectType.CUSTOMER, purpose, channel);
            case SYS_USER -> authenticatedBinding(context, VerificationSubjectType.SYS_USER, purpose, channel);
            default -> throw VerificationException.forbidden();
        };
    }

    private VerificationSubjectBinding grantBinding(
            SecurityContext context,
            VerificationPurpose purpose,
            VerificationChannel channel
    ) {
        requireGrantPurpose(context, purpose);
        String subjectId = actorId(context);
        return new VerificationSubjectBinding(
                VerificationSubjectType.GRANT,
                subjectId,
                context.actor().actorId(),
                purpose,
                createScope(channel),
                verifyScope(channel),
                verifyScope(channel)
        );
    }

    private VerificationSubjectBinding authenticatedBinding(
            SecurityContext context,
            VerificationSubjectType subjectType,
            VerificationPurpose purpose,
            VerificationChannel channel
    ) {
        return new VerificationSubjectBinding(
                subjectType,
                actorId(context),
                null,
                purpose,
                createScope(channel),
                verifyScope(channel),
                consumeScope(channel)
        );
    }

    private static String createScope(VerificationChannel channel) {
        return "verification:" + channel.name().toLowerCase(Locale.ROOT) + ":create";
    }

    private static String verifyScope(VerificationChannel channel) {
        return "verification:" + channel.name().toLowerCase(Locale.ROOT) + ":verify";
    }

    private static String consumeScope(VerificationChannel channel) {
        return "verification:" + channel.name().toLowerCase(Locale.ROOT) + ":consume";
    }

    private static void requireScope(SecurityContext context, String scope) {
        if (!context.hasPermission(scope)) {
            throw VerificationException.forbidden();
        }
    }

    private void requireGrantPurpose(SecurityContext context, VerificationPurpose purpose) {
        if (!context.hasPermission(GrantAuthenticationService.purposeScope(purpose))) {
            throw VerificationException.forbidden();
        }
    }

    private VerificationRecipientAddress recipientAddress(VerificationChannel channel, String rawAddress) {
        return switch (channel) {
            case SMS -> {
                String normalized = normalizePhone(rawAddress);
                yield new VerificationRecipientAddress(
                        VerificationChannel.SMS,
                        normalized,
                        normalized,
                        codeHasher.hash(RECIPIENT_HASH_PREFIX + normalized),
                        maskPhone(normalized)
                );
            }
            case EMAIL -> VerificationRecipientAddress.email(rawAddress, emailNormalizer, emailMasker::mask, codeHasher);
        };
    }

    private static Long lockOwnerId(SecurityContext context, VerificationSubjectBinding binding) {
        return binding.grantId() == null ? context.actor().actorId() : binding.grantId();
    }

    private static VerificationChallenge challengeForSubjectAction(
            VerificationChallenge candidate,
            VerificationSubjectBinding binding,
            VerificationPurpose purpose,
            String bizType,
            String bizId
    ) {
        if (!candidate.purpose().equals(purpose)
                || candidate.subjectType() != binding.subjectType()
                || !Objects.equals(candidate.subjectId(), binding.subjectId())
                || !Objects.equals(candidate.bizType(), trimToNull(bizType))
                || !Objects.equals(candidate.bizId(), trimToNull(bizId))) {
            throw VerificationException.notFound();
        }
        return candidate;
    }

    private VerificationChallenge findChallengeForContext(SecurityContext context, Long challengeId) {
        return repository.findChallengeById(context.tenantId(), challengeId)
                .filter(challenge -> challenge.sourceAppId().equals(context.appId()))
                .orElseThrow(VerificationException::notFound);
    }

    private void requireExpectedConsumptionBinding(
            ConsumeVerifiedChallengeCommand command,
            VerificationChallenge challenge
    ) {
        VerificationChannel expectedChannel = command.expectedChannel();
        if (expectedChannel != null && challenge.channel() != expectedChannel) {
            throw VerificationException.notFound();
        }
        if (command.expectedRecipientAddress() == null || command.expectedRecipientAddress().isBlank()) {
            return;
        }
        VerificationRecipientAddress expectedRecipient = recipientAddress(
                expectedChannel == null ? challenge.channel() : expectedChannel,
                command.expectedRecipientAddress()
        );
        if (!Objects.equals(challenge.recipientNormalized(), expectedRecipient.normalized())) {
            throw VerificationException.notFound();
        }
    }

    private String normalizePhone(String phoneNumber) {
        String normalized = phoneNormalizer.normalize(phoneNumber);
        if (normalized == null || normalized.isBlank()) {
            throw VerificationException.phoneInvalid();
        }
        return normalized.trim();
    }

    private String maskPhone(String normalizedPhone) {
        String masked = phoneMasker.apply(normalizedPhone);
        if (masked == null || masked.isBlank()) {
            throw VerificationException.phoneInvalid();
        }
        return masked.trim();
    }

    private static String requireGeneratedCode(String code) {
        if (code == null || code.isBlank()) {
            throw VerificationException.codeInvalid();
        }
        return code.trim();
    }

    private static String normalizeCode(String code) {
        if (code == null || code.isBlank()) {
            throw VerificationException.codeInvalid();
        }
        String normalized = code.trim();
        if (!normalized.matches("[0-9]{6}")) {
            throw VerificationException.codeInvalid();
        }
        return normalized;
    }

    private static String actorId(SecurityContext context) {
        Long principalId = context.actor().actorId();
        if (principalId != null) {
            return principalId.toString();
        }
        return null;
    }

    private static VerificationException verificationFailure(VerificationFailureResult result) {
        return switch (result) {
            case CODE_INVALID -> VerificationException.codeInvalid();
            case LOCKED -> VerificationException.challengeLocked();
            case EXPIRED -> VerificationException.challengeExpired();
        };
    }

    private static String trimToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }
}
