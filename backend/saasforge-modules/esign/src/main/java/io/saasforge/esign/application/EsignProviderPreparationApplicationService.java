package io.saasforge.esign.application;

import io.saasforge.esign.domain.EsignFlow;
import io.saasforge.esign.domain.EsignFlowStatus;
import io.saasforge.esign.domain.EsignSigner;
import io.saasforge.esign.domain.EsignSignerSignUrlReady;
import io.saasforge.esign.port.EsignFlowRepository;
import io.saasforge.esign.port.EsignProviderCreatedFlow;
import io.saasforge.esign.port.EsignProviderPreparedSigner;
import io.saasforge.esign.port.EsignSignerRepository;
import io.saasforge.event.model.EventContext;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class EsignProviderPreparationApplicationService {

    private static final Logger log = LoggerFactory.getLogger(EsignProviderPreparationApplicationService.class);

    private final EsignFlowRepository flowRepository;
    private final EsignSignerRepository signerRepository;
    private final EventPublisher eventPublisher;
    private final Clock clock;

    public EsignProviderPreparationApplicationService(
            EsignFlowRepository flowRepository,
            EsignSignerRepository signerRepository,
            EventPublisher eventPublisher,
            Clock clock
    ) {
        this.flowRepository = Objects.requireNonNull(flowRepository, "flowRepository must not be null");
        this.signerRepository = Objects.requireNonNull(signerRepository, "signerRepository must not be null");
        this.eventPublisher = Objects.requireNonNull(eventPublisher, "eventPublisher must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional
    public EsignFlow markProviderFlowCreated(EsignFlow flow, EsignProviderCreatedFlow createdFlow) {
        Objects.requireNonNull(flow, "flow must not be null");
        Objects.requireNonNull(createdFlow, "createdFlow must not be null");
        Instant now = clock.instant();
        flowRepository.save(flow.markProviderFlowCreated(
                createdFlow.providerFlowId(), createdFlow.providerFileId(), now));
        if (createdFlow.providerSmsNoticeStatus() != null && !createdFlow.signers().isEmpty()) {
            signerRepository.saveAll(createdFlow.signers().stream()
                    .map(signer -> signer.markProviderSmsNotice(
                            createdFlow.providerSmsNoticeStatus(),
                            createdFlow.providerSmsNoticeFailureReason(),
                            now))
                    .toList());
        }
        EsignFlow updated = flowRepository.findById(flow.tenantId(), flow.id())
                .orElseThrow(() -> new IllegalStateException("esign flow disappeared after provider creation"));
        log.info(
                "esignProviderFlowCreated tenantId={} sourceAppId={} flowId={} flowNo={} provider={} providerFlowId={} status={}",
                updated.tenantId(),
                updated.sourceAppId(),
                updated.id(),
                updated.flowNo(),
                updated.provider(),
                updated.providerFlowId(),
                updated.status()
        );
        return updated;
    }

    @Transactional
    public EsignFlow markSignerPrepared(
            SecurityContext executor,
            EsignFlow flow,
            EsignSigner signer,
            EsignProviderPreparedSigner preparedSigner
    ) {
        Objects.requireNonNull(executor, "executor must not be null");
        Objects.requireNonNull(flow, "flow must not be null");
        Objects.requireNonNull(signer, "signer must not be null");
        if (executor.authMethod() != AuthenticationMethod.SYSTEM_EXECUTION || executor.actor().actorType() != PrincipalType.SYSTEM
                || !flow.tenantId().equals(executor.tenantId()) || !flow.sourceAppId().equals(executor.appId())) {
            throw EsignException.fileAccessDenied();
        }
        Objects.requireNonNull(preparedSigner, "preparedSigner must not be null");
        if (!signer.flowId().equals(flow.id())) {
            throw new IllegalArgumentException("esign signer does not belong to flow");
        }
        if (!signer.signerKey().equals(preparedSigner.signerKey())) {
            throw new IllegalArgumentException("provider prepared signer key does not match local signer");
        }
        requireProviderIdentifiers(flow);

        EsignFlow updatedFlow = flow;
        if (flow.status() == EsignFlowStatus.PREPARING) {
            updatedFlow = flowRepository.save(flow.markSignUrlReady(
                    flow.providerFlowId(), flow.providerFileId(), clock.instant()));
        } else if (flow.status() != EsignFlowStatus.SIGN_URL_READY && flow.status() != EsignFlowStatus.SIGNING) {
            throw new IllegalStateException("cannot prepare signer for flow in status " + flow.status());
        }
        EsignSigner readySigner = signer.markSignUrlReady(
                preparedSigner.providerSignerId(),
                preparedSigner.providerAccountId(),
                preparedSigner.providerOrganizationId(),
                preparedSigner.signUrl().toString(),
                preparedSigner.signUrlExpiresAt(),
                clock.instant()
        );
        signerRepository.saveAll(List.of(readySigner));
        publish(EsignSignerSignUrlReady.from(updatedFlow, readySigner), updatedFlow, executor);
        log.info(
                "esignSignerPrepared tenantId={} sourceAppId={} flowId={} flowNo={} signerId={} provider={} providerFlowId={} status={} signUrlExpiresAt={}",
                updatedFlow.tenantId(),
                updatedFlow.sourceAppId(),
                updatedFlow.id(),
                updatedFlow.flowNo(),
                readySigner.id(),
                updatedFlow.provider(),
                updatedFlow.providerFlowId(),
                updatedFlow.status(),
                readySigner.signUrlExpiresAt()
        );
        return updatedFlow;
    }

    private void publish(EsignSignerSignUrlReady event, EsignFlow flow, SecurityContext executor) {
        var attributes = new java.util.LinkedHashMap<>(executor.actorEventAttributes());
        attributes.put("flowId", flow.id().toString());
        eventPublisher.publish(event, new EventContext(attributes));
    }

    private static void requireProviderIdentifiers(EsignFlow flow) {
        if (flow.providerFlowId() == null || flow.providerFlowId().isBlank()
                || flow.providerFileId() == null || flow.providerFileId().isBlank()) {
            throw new IllegalArgumentException("provider flow identifiers must be persisted before signer preparation");
        }
    }
}
