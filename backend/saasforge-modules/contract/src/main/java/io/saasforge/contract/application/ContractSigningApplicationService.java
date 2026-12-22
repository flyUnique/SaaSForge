package io.saasforge.contract.application;

import io.saasforge.contract.domain.ContractCancelled;
import io.saasforge.contract.port.ContractFileReferences;
import io.saasforge.contract.domain.ContractInstance;
import io.saasforge.contract.domain.ContractInstanceStatus;
import io.saasforge.contract.domain.ContractSignExpired;
import io.saasforge.contract.domain.ContractSignRejected;
import io.saasforge.contract.domain.ContractSigned;
import io.saasforge.contract.domain.ContractSignerSignUrlReady;
import io.saasforge.contract.domain.ContractSignerSigned;
import io.saasforge.contract.domain.ContractSigningAttemptFailed;
import io.saasforge.contract.port.ContractFilePort;
import io.saasforge.contract.port.ContractInstanceRepository;
import io.saasforge.contract.port.FormalContractSourceProof.Attempt;
import io.saasforge.esign.application.EsignApplicationService;
import io.saasforge.esign.domain.EsignFlow;
import io.saasforge.esign.port.EsignFlowRepository;
import io.saasforge.event.model.DomainEvent;
import io.saasforge.event.model.EventContext;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public class ContractSigningApplicationService {

    private final ContractInstanceRepository contractRepository;
    private final EsignFlowRepository flowRepository;
    private final EsignApplicationService esignApplicationService;
    private final ContractSigningInstructionFactory instructionFactory;
    private final ContractFilePort filePort;
    private final EventPublisher eventPublisher;
    private final Clock clock;
    private final ContractGenerationAttemptFence attempts;

    public ContractSigningApplicationService(
            ContractInstanceRepository contractRepository,
            EsignFlowRepository flowRepository,
            EsignApplicationService esignApplicationService,
            ContractSigningInstructionFactory instructionFactory,
            ContractFilePort filePort,
            EventPublisher eventPublisher,
            Clock clock,
            ContractGenerationAttemptFence attempts
    ) {
        this.contractRepository = Objects.requireNonNull(contractRepository, "contractRepository");
        this.flowRepository = Objects.requireNonNull(flowRepository, "flowRepository");
        this.esignApplicationService = Objects.requireNonNull(esignApplicationService, "esignApplicationService");
        this.instructionFactory = Objects.requireNonNull(instructionFactory, "instructionFactory");
        this.filePort = Objects.requireNonNull(filePort, "filePort");
        this.eventPublisher = Objects.requireNonNull(eventPublisher, "eventPublisher");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.attempts = Objects.requireNonNull(attempts, "attempts");
    }

    @Transactional
    public ContractInstanceView startSigning(SecurityContext context, Long contractInstanceId, long versionNo) {
        return startSigning(context, lockInstance(context, contractInstanceId), versionNo);
    }

    @Transactional
    public ContractInstanceView startSigningFromGeneration(SecurityContext context, Long contractInstanceId, long versionNo,
            Attempt attempt) {
        var current = lockInstance(context, contractInstanceId);
        var deadline = attempts.lockJob(context, current.id(), attempt, true);
        var result = startSigning(context, current, versionNo);
        attempts.requireLive(deadline);
        return result;
    }

    private ContractInstance lockInstance(SecurityContext context, Long contractInstanceId) {
        Objects.requireNonNull(context, "context must not be null");
        return contractRepository.findByIdForUpdate(context.tenantId(), context.appId(), contractInstanceId)
                .orElseThrow(ContractException::instanceNotFound);
    }

    private ContractInstanceView startSigning(SecurityContext context, ContractInstance current, long versionNo) {
        if (current.status() != ContractInstanceStatus.GENERATED
                && current.status() != ContractInstanceStatus.SIGNING) {
            throw ContractException.instanceConflict("only a generated contract can start signing");
        }
        if (current.status() == ContractInstanceStatus.GENERATED) {
            requireVersion(current, versionNo);
        }
        filePort.findAvailableGeneratedPdf(context, current.id(), current.generatedFileCode())
                .orElseThrow(() -> ContractException.instanceInvalid("generated contract PDF is unavailable"));
        if (current.status() == ContractInstanceStatus.SIGNING) {
            return ContractInstanceView.from(current);
        }
        String bizId = current.id().toString();
        List<EsignFlow> previousFlows = flowRepository.findByBizRef(
                current.tenantId(), current.sourceAppId(), ContractApplicationService.INSTANCE_BIZ_TYPE, bizId
        );
        if (flowRepository.existsActiveByBizRef(
                current.tenantId(), current.sourceAppId(), ContractApplicationService.INSTANCE_BIZ_TYPE, bizId
        )) {
            throw ContractException.instanceConflict("an active esign flow already exists for the contract");
        }
        int attemptNo = previousFlows.size() + 1;
        esignApplicationService.createFlowForBoundSource(
                instructionFactory.create(context, ContractInstanceView.from(current), attemptNo),
                ContractFileReferences.GENERATED_ROLE);
        ContractInstance signing = current.startSigning(clock.instant());
        updateOrThrow(signing, current.versionNo());
        return ContractInstanceView.from(signing);
    }

    @Transactional
    public ContractInstanceView markSignerSignUrlReady(
            SecurityContext context,
            Long contractInstanceId,
            Long esignFlowId,
            String signerKey,
            String signUrl,
            Instant signUrlExpiresAt
    ) {
        ContractInstance current = requireCurrentAttempt(context, contractInstanceId, esignFlowId);
        if (current.status() == ContractInstanceStatus.SIGNING) {
            publish(new ContractSignerSignUrlReady(
                    current, esignFlowId, signerKey, signUrl, signUrlExpiresAt
            ), context);
        }
        return ContractInstanceView.from(current);
    }

    @Transactional
    public ContractInstanceView markSignerSigned(
            SecurityContext context,
            Long contractInstanceId,
            Long esignFlowId,
            String signerKey,
            Instant signedAt
    ) {
        ContractInstance current = requireCurrentAttempt(context, contractInstanceId, esignFlowId);
        if (current.status() == ContractInstanceStatus.SIGNING) {
            publish(new ContractSignerSigned(current, esignFlowId, signerKey, signedAt), context);
        }
        return ContractInstanceView.from(current);
    }

    @Transactional
    public ContractInstanceView markSigned(
            SecurityContext context,
            Long contractInstanceId,
            Long esignFlowId,
            String signedFileCode,
            Instant signedAt
    ) {
        ContractInstance current = requireCurrentAttempt(context, contractInstanceId, esignFlowId);
        if (current.status() == ContractInstanceStatus.SIGNED) {
            if (signedFileCode != null && !signedFileCode.isBlank()) {
                ContractInstance archived = current.attachSignedFile(signedFileCode, transitionTime(signedAt));
                if (archived != current) {
                    updateOrThrow(archived, current.versionNo());
                    return ContractInstanceView.from(archived);
                }
            }
            return ContractInstanceView.from(current);
        }
        ContractInstance signed = current.markSigned(signedFileCode, transitionTime(signedAt));
        updateOrThrow(signed, current.versionNo());
        publish(new ContractSigned(signed, esignFlowId, transitionTime(signedAt)), context);
        return ContractInstanceView.from(signed);
    }

    @Transactional
    public ContractInstanceView attachSignedFile(
            SecurityContext context,
            Long contractInstanceId,
            Long esignFlowId,
            String signedFileCode,
            Instant archivedAt
    ) {
        ContractInstance current = requireCurrentAttempt(context, contractInstanceId, esignFlowId);
        if (current.status() != ContractInstanceStatus.SIGNED) {
            throw ContractException.instanceConflict("only a signed contract can attach a signed file");
        }
        ContractInstance archived = current.attachSignedFile(signedFileCode, transitionTime(archivedAt));
        if (archived != current) {
            updateOrThrow(archived, current.versionNo());
        }
        return ContractInstanceView.from(archived);
    }

    @Transactional
    public ContractInstanceView markSignRejected(
            SecurityContext context,
            Long contractInstanceId,
            Long esignFlowId,
            String rejectedSignerKey,
            String rejectReason,
            Instant rejectedAt
    ) {
        ContractInstance current = requireCurrentAttempt(context, contractInstanceId, esignFlowId);
        if (current.status() == ContractInstanceStatus.SIGN_REJECTED) {
            return ContractInstanceView.from(current);
        }
        Instant at = transitionTime(rejectedAt);
        ContractInstance rejected = current.markSignRejected(at);
        updateOrThrow(rejected, current.versionNo());
        publish(new ContractSignRejected(rejected, esignFlowId, rejectedSignerKey, rejectReason, at), context);
        return ContractInstanceView.from(rejected);
    }

    @Transactional
    public ContractInstanceView markSignExpired(
            SecurityContext context,
            Long contractInstanceId,
            Long esignFlowId,
            Instant expiredAt
    ) {
        ContractInstance current = requireCurrentAttempt(context, contractInstanceId, esignFlowId);
        if (current.status() == ContractInstanceStatus.SIGN_EXPIRED) {
            return ContractInstanceView.from(current);
        }
        Instant at = transitionTime(expiredAt);
        ContractInstance expired = current.markSignExpired(at);
        updateOrThrow(expired, current.versionNo());
        publish(new ContractSignExpired(expired, esignFlowId, at), context);
        return ContractInstanceView.from(expired);
    }

    @Transactional
    public ContractInstanceView markCancelled(
            SecurityContext context,
            Long contractInstanceId,
            Long esignFlowId,
            Instant cancelledAt
    ) {
        ContractInstance current = require(context, contractInstanceId);
        if (current.status() == ContractInstanceStatus.CANCELLED) {
            return ContractInstanceView.from(current);
        }
        requireLatestAttempt(current, esignFlowId);
        Instant at = transitionTime(cancelledAt);
        ContractInstance cancelled = current.cancel(at);
        updateOrThrow(cancelled, current.versionNo());
        publish(new ContractCancelled(cancelled, esignFlowId, at), context);
        return ContractInstanceView.from(cancelled);
    }

    @Transactional
    public ContractInstanceView markSigningAttemptFailed(
            SecurityContext context,
            Long contractInstanceId,
            Long esignFlowId,
            String lastError
    ) {
        ContractInstance current = require(context, contractInstanceId);
        if (current.status() == ContractInstanceStatus.GENERATED) {
            return ContractInstanceView.from(current);
        }
        requireLatestAttempt(current, esignFlowId);
        Instant failedAt = clock.instant();
        ContractInstance generated = current.markSigningAttemptFailed(failedAt);
        updateOrThrow(generated, current.versionNo());
        publish(new ContractSigningAttemptFailed(generated, esignFlowId, lastError, failedAt), context);
        return ContractInstanceView.from(generated);
    }

    @Transactional
    public ContractInstanceView cancel(SecurityContext context, Long contractInstanceId, long versionNo) {
        ContractInstance current = require(context, contractInstanceId);
        if (current.status() == ContractInstanceStatus.CANCELLED) {
            return ContractInstanceView.from(current);
        }
        requireVersion(current, versionNo);
        if (current.status() == ContractInstanceStatus.GENERATED) {
            Instant cancelledAt = clock.instant();
            ContractInstance cancelled = current.cancel(cancelledAt);
            updateOrThrow(cancelled, current.versionNo());
            publish(new ContractCancelled(cancelled, null, cancelledAt), context);
            return ContractInstanceView.from(cancelled);
        }
        if (current.status() != ContractInstanceStatus.SIGNING) {
            throw ContractException.instanceConflict("contract cannot be cancelled in current status");
        }
        EsignFlow latest = latestAttemptOrNull(current);
        if (latest == null) {
            cancelLocally(current, null, context);
            return ContractInstanceView.from(require(context, contractInstanceId));
        }
        switch (latest.status()) {
            case PREPARING, SIGN_URL_READY, SIGNING -> esignApplicationService.cancelFlow(context, latest.id());
            case FAILED, CANCELLED -> cancelLocally(current, latest.id(), context);
            case COMPLETED_PENDING_ARCHIVE, COMPLETED -> markSigned(
                    context,
                    current.id(),
                    latest.id(),
                    latest.signedFileCode(),
                    latest.archivedAt() != null ? latest.archivedAt() : latest.completedAt()
            );
            case REJECTED -> markSignRejected(context, current.id(), latest.id(), null,
                    latest.lastError(), latest.rejectedAt());
            case EXPIRED -> markSignExpired(context, current.id(), latest.id(), latest.expiresAt());
        }
        return ContractInstanceView.from(require(context, contractInstanceId));
    }

    private ContractInstance requireCurrentAttempt(SecurityContext context, Long instanceId, Long flowId) {
        ContractInstance current = require(context, instanceId);
        requireLatestAttempt(current, flowId);
        return current;
    }

    private void requireLatestAttempt(ContractInstance instance, Long flowId) {
        EsignFlow latest = latestAttempt(instance);
        if (!latest.id().equals(flowId)) {
            throw ContractException.instanceConflict("esign event does not belong to current contract attempt");
        }
    }

    private EsignFlow latestAttempt(ContractInstance instance) {
        EsignFlow latest = latestAttemptOrNull(instance);
        if (latest == null) {
            throw ContractException.instanceConflict("esign attempt not found for contract");
        }
        return latest;
    }

    private EsignFlow latestAttemptOrNull(ContractInstance instance) {
        return flowRepository.findByBizRef(
                instance.tenantId(), instance.sourceAppId(), ContractApplicationService.INSTANCE_BIZ_TYPE, instance.id().toString()
        ).stream().findFirst().orElse(null);
    }

    private void cancelLocally(ContractInstance current, Long esignFlowId, SecurityContext context) {
        Instant cancelledAt = clock.instant();
        ContractInstance cancelled = current.cancel(cancelledAt);
        updateOrThrow(cancelled, current.versionNo());
        publish(new ContractCancelled(cancelled, esignFlowId, cancelledAt), context);
    }

    private ContractInstance require(SecurityContext context, Long instanceId) {
        Objects.requireNonNull(context, "context must not be null");
        ContractInstance instance = contractRepository.findById(context.tenantId(), instanceId)
                .orElseThrow(ContractException::instanceNotFound);
        if (!instance.sourceAppId().equals(context.appId())) {
            throw ContractException.instanceNotFound();
        }
        return instance;
    }

    private static void requireVersion(ContractInstance instance, long expectedVersionNo) {
        if (instance.versionNo() != expectedVersionNo) {
            throw ContractException.instanceConflict("contract instance version conflict");
        }
    }

    private void updateOrThrow(ContractInstance instance, long expectedVersionNo) {
        if (!contractRepository.update(instance, expectedVersionNo)) {
            throw ContractException.instanceConflict("contract instance version conflict");
        }
    }

    private void publish(DomainEvent event, SecurityContext context) {
        eventPublisher.publish(event, new EventContext(new LinkedHashMap<>(context.actorEventAttributes())));
    }

    private Instant transitionTime(Instant value) {
        return value == null ? clock.instant() : value;
    }
}
