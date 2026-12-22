package io.saasforge.esign.application;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.esign.application.command.CreateEsignFlowCommand;
import io.saasforge.esign.application.command.EsignSignFieldCommand;
import io.saasforge.esign.application.command.EsignSignerCommand;
import io.saasforge.esign.domain.EsignFlow;
import io.saasforge.esign.domain.EsignFlowCancelled;
import io.saasforge.esign.domain.EsignFlowStatus;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignResolvedProviderBinding;
import io.saasforge.esign.domain.EsignSignAction;
import io.saasforge.esign.domain.EsignSignField;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.esign.domain.EsignSigner;
import io.saasforge.esign.domain.EsignSignerType;
import io.saasforge.esign.port.EsignFilePort;
import io.saasforge.esign.port.EsignFlowRepository;
import io.saasforge.esign.port.EsignProviderExecution;
import io.saasforge.esign.port.EsignProviderPort;
import io.saasforge.esign.port.EsignSignFieldRepository;
import io.saasforge.esign.port.EsignSignerRepository;
import io.saasforge.event.model.EventContext;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.security.SecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

public class EsignApplicationService {

    private static final Logger log = LoggerFactory.getLogger(EsignApplicationService.class);
    private static final String PDF_CONTENT_TYPE = "application/pdf";
    private static final String DOCX_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final String PREPARE_FLOW_JOB_TYPE = "esign_prepare_flow";
    private static final String ESIGN_FLOW_BIZ_TYPE = "esign_flow";

    private final EsignFlowRepository flowRepository;
    private final EsignSignerRepository signerRepository;
    private final EsignSignFieldRepository signFieldRepository;
    private final EsignFilePort filePort;
    private final AsyncJobService asyncJobService;
    private final EsignProviderBindingResolver bindingResolver;
    private final Supplier<Long> flowIdSupplier;
    private final Supplier<Long> signerIdSupplier;
    private final Supplier<Long> signFieldIdSupplier;
    private final Clock clock;
    private final AsyncJobControlService asyncJobControlService;
    private final Map<EsignProvider, EsignProviderPort> providerPorts;
    private final EventPublisher eventPublisher;

    public EsignApplicationService(
            EsignFlowRepository flowRepository,
            EsignSignerRepository signerRepository,
            EsignSignFieldRepository signFieldRepository,
            EsignFilePort filePort,
            AsyncJobService asyncJobService,
            EsignProviderBindingResolver bindingResolver,
            Supplier<Long> flowIdSupplier,
            Supplier<Long> signerIdSupplier,
            Supplier<Long> signFieldIdSupplier,
            Clock clock
    ) {
        this.flowRepository = Objects.requireNonNull(flowRepository, "flowRepository must not be null");
        this.signerRepository = Objects.requireNonNull(signerRepository, "signerRepository must not be null");
        this.signFieldRepository = Objects.requireNonNull(signFieldRepository, "signFieldRepository must not be null");
        this.filePort = Objects.requireNonNull(filePort, "filePort must not be null");
        this.asyncJobService = Objects.requireNonNull(asyncJobService, "asyncJobService must not be null");
        this.bindingResolver = Objects.requireNonNull(bindingResolver, "bindingResolver must not be null");
        this.flowIdSupplier = Objects.requireNonNull(flowIdSupplier, "flowIdSupplier must not be null");
        this.signerIdSupplier = Objects.requireNonNull(signerIdSupplier, "signerIdSupplier must not be null");
        this.signFieldIdSupplier = Objects.requireNonNull(signFieldIdSupplier, "signFieldIdSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.asyncJobControlService = null;
        this.providerPorts = Map.of();
        this.eventPublisher = null;
    }

    public EsignApplicationService(
            EsignFlowRepository flowRepository,
            EsignSignerRepository signerRepository,
            EsignSignFieldRepository signFieldRepository,
            EsignFilePort filePort,
            AsyncJobService asyncJobService,
            EsignProviderBindingResolver bindingResolver,
            Supplier<Long> flowIdSupplier,
            Supplier<Long> signerIdSupplier,
            Supplier<Long> signFieldIdSupplier,
            Clock clock,
            AsyncJobControlService asyncJobControlService,
            Collection<EsignProviderPort> providerPorts,
            EventPublisher eventPublisher
    ) {
        this.flowRepository = Objects.requireNonNull(flowRepository, "flowRepository must not be null");
        this.signerRepository = Objects.requireNonNull(signerRepository, "signerRepository must not be null");
        this.signFieldRepository = Objects.requireNonNull(signFieldRepository, "signFieldRepository must not be null");
        this.filePort = Objects.requireNonNull(filePort, "filePort must not be null");
        this.asyncJobService = Objects.requireNonNull(asyncJobService, "asyncJobService must not be null");
        this.bindingResolver = Objects.requireNonNull(bindingResolver, "bindingResolver must not be null");
        this.flowIdSupplier = Objects.requireNonNull(flowIdSupplier, "flowIdSupplier must not be null");
        this.signerIdSupplier = Objects.requireNonNull(signerIdSupplier, "signerIdSupplier must not be null");
        this.signFieldIdSupplier = Objects.requireNonNull(signFieldIdSupplier, "signFieldIdSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.asyncJobControlService = Objects.requireNonNull(asyncJobControlService, "asyncJobControlService");
        this.providerPorts = Objects.requireNonNull(providerPorts, "providerPorts").stream()
                .collect(java.util.stream.Collectors.toUnmodifiableMap(
                        EsignProviderPort::provider, Function.identity()
                ));
        this.eventPublisher = Objects.requireNonNull(eventPublisher, "eventPublisher");
    }

    @Transactional
    public EsignCreateFlowResult createFlow(CreateEsignFlowCommand command) {
        return createFlow(command, null);
    }

    /** A business owner can admit an exact bound source in its transaction before preparation reads it. */
    @Transactional
    public EsignCreateFlowResult createFlowForBoundSource(CreateEsignFlowCommand command, String sourceRole) {
        return createFlow(command, normalizedText(sourceRole, "sourceRole"));
    }

    private EsignCreateFlowResult createFlow(CreateEsignFlowCommand command, String sourceRole) {
        Objects.requireNonNull(command, "command must not be null");
        SecurityContext context = command.context();
        requireText(command.sourceFileCode());

        EsignFlow existing = flowRepository.findByIdempotencyKey(context.tenantId(), command.idempotencyKey()).orElse(null);
        if (existing != null) {
            requireSameBoundSource(command, sourceRole, existing);
            log.info(
                    "esignFlowDuplicate tenantId={} flowId={} flowNo={} provider={} bizType={} bizId={} status={} traceId={}",
                    existing.tenantId(),
                    existing.id(),
                    existing.flowNo(),
                    existing.provider(),
                    existing.bizType(),
                    existing.bizId(),
                    existing.status(),
                    context.traceId()
            );
            return resultFor(existing);
        }
        validateSignersAndFields(command);

        requireSupportedSourceContentType(sourceContentType(command, sourceRole));
        List<ResolvedSignerCommand> resolvedSignerCommands = command.signers().stream()
                .map(signer -> new ResolvedSignerCommand(
                        signer,
                        bindingResolver.resolve(
                                context.appId(),
                                EsignProvider.ESIGNBAO,
                                signer.accountSubjectRef(),
                                signer.organizationSubjectRef(),
                                signer.sealSubjectRef()
                        )
                ))
                .toList();
        Long flowId = flowIdSupplier.get();
        Instant now = clock.instant();
        EsignFlow flow = EsignFlow.create(
                flowId,
                "ES" + flowId,
                context.tenantId(),
                context.appId(),
                EsignProvider.ESIGNBAO,
                command.bizType(),
                command.bizId(),
                command.sourceFileCode(),
                command.signMode(),
                command.expiresAt(),
                command.idempotencyKey(),
                now
        );
        if (!flowRepository.insertIfAbsent(flow)) {
            var duplicate = flowRepository.findByIdempotencyKey(context.tenantId(), command.idempotencyKey())
                    .orElseThrow(EsignException::idempotencyConflict);
            requireSameBoundSource(command, sourceRole, duplicate);
            return resultFor(duplicate);
        }

        List<EsignSigner> signers = resolvedSignerCommands.stream()
                .map(resolved -> EsignSigner.create(
                        signerIdSupplier.get(), context.tenantId(), context.appId(), flowId,
                        resolved.command().signerKey(), resolved.command().signerType(),
                        resolved.command().signerRole(), resolved.command().name(), resolved.command().mobile(),
                        resolved.command().email(), resolved.command().organizationName(),
                        resolved.command().organizationCertNo(), resolved.command().legalRepresentativeName(),
                        resolved.command().operatorName(), resolved.command().operatorMobile(),
                        resolved.command().refType(), resolved.command().refId(),
                        normalizedSignOrder(command.signMode(), resolved.command()), resolved.command().required(),
                        resolved.command().accountSubjectRef(), resolved.command().organizationSubjectRef(),
                        resolved.command().sealSubjectRef(), resolved.binding().providerAccountId(),
                        resolved.binding().providerOrganizationId(), resolved.binding().providerSealId(), now
                ))
                .toList();
        signerRepository.saveAll(signers);

        Map<String, Long> signerIdsByKey = signers.stream()
                .collect(java.util.stream.Collectors.toMap(EsignSigner::signerKey, EsignSigner::id));
        List<EsignSignField> signFields = command.signFields().stream()
                .map(field -> EsignSignField.create(
                        signFieldIdSupplier.get(), context.tenantId(), context.appId(), flowId,
                        signerIdsByKey.get(field.signerKey()), field.fieldKey(), field.action(), field.positionType(),
                        field.pageNo(), field.x(), field.y(), field.width(), field.height(), field.keyword(),
                        field.keywordOffsetX(), field.keywordOffsetY(), field.keywordOccurrence(), now
                ))
                .toList();
        signFieldRepository.saveAll(signFields);

        AsyncJob job = asyncJobService.submit(new SubmitAsyncJobCommand(
                context.tenantId(),
                context.appId(),
                PREPARE_FLOW_JOB_TYPE,
                ESIGN_FLOW_BIZ_TYPE,
                String.valueOf(flowId),
                Map.of(
                        "flowId", String.valueOf(flowId),
                        "providerSmsNoticeEnabled", String.valueOf(command.providerSmsNoticeEnabled())
                ),
                3,
                PREPARE_FLOW_JOB_TYPE + ":" + flowId,
                AsyncJobTriggerMode.THREAD,
                0,
                null
        ));
        log.info(
                "esignFlowCreated tenantId={} flowId={} flowNo={} provider={} bizType={} bizId={} signMode={} signerCount={} signFieldCount={} prepareJobId={} status={} traceId={}",
                flow.tenantId(),
                flow.id(),
                flow.flowNo(),
                flow.provider(),
                flow.bizType(),
                flow.bizId(),
                flow.signMode(),
                signers.size(),
                signFields.size(),
                job.jobId(),
                flow.status(),
                context.traceId()
        );
        return new EsignCreateFlowResult(flow.id(), flow.flowNo(), flow.status(), job.jobId());
    }

    public EsignFlowView getFlow(SecurityContext context, long flowId) {
        Objects.requireNonNull(context, "context must not be null");
        return flowRepository.findById(context.tenantId(), flowId)
                .map(flow -> EsignFlowView.from(
                        flow,
                        signerRepository.findByFlowId(context.tenantId(), flow.id()),
                        signFieldRepository.findByFlowId(context.tenantId(), flow.id())
                ))
                .orElseThrow(EsignException::flowNotFound);
    }

    public Optional<EsignFlowView> findLatestFlow(
            SecurityContext context,
            String bizType,
            String bizId
    ) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        return flowRepository.findByBizRef(
                        requiredContext.tenantId(), requiredContext.appId(), normalizedText(bizType, "bizType"),
                        normalizedText(bizId, "bizId")
                ).stream()
                .filter(flow -> flow.sourceAppId().equals(requiredContext.appId()))
                .findFirst()
                .map(flow -> EsignFlowView.from(
                        flow,
                        signerRepository.findByFlowId(requiredContext.tenantId(), flow.id()),
                        signFieldRepository.findByFlowId(requiredContext.tenantId(), flow.id())
                ));
    }

    @Transactional
    public EsignFlowView cancelFlow(SecurityContext context, long flowId) {
        Objects.requireNonNull(context, "context must not be null");
        EsignFlow flow = flowRepository.findById(context.tenantId(), flowId)
                .orElseThrow(EsignException::flowNotFound);
        if (!flow.sourceAppId().equals(context.appId())) {
            throw EsignException.flowNotFound();
        }
        List<EsignSigner> signers = signerRepository.findByFlowId(flow.tenantId(), flow.id());
        if (flow.status() == EsignFlowStatus.CANCELLED) {
            return EsignFlowView.from(flow, signers, signFieldRepository.findByFlowId(flow.tenantId(), flow.id()));
        }
        if (flow.status() != EsignFlowStatus.PREPARING
                && flow.status() != EsignFlowStatus.SIGN_URL_READY
                && flow.status() != EsignFlowStatus.SIGNING) {
            throw EsignException.invalidState();
        }
        EsignFlow cancelled;
        if (flow.status() == EsignFlowStatus.PREPARING && flow.providerFlowId() == null) {
            requireCancellationRuntime();
            AsyncJob prepareJob = asyncJobService.findByIdempotencyKey(io.saasforge.security.ExecutionScope.APP, flow.tenantId(), flow.sourceAppId(), PREPARE_FLOW_JOB_TYPE + ":" + flow.id()).orElseThrow(EsignException::invalidState);
            var candidate = providerPorts.get(flow.provider());
            var scoped = candidate instanceof EsignProviderPort.ExecutionBound
                    ? EsignProviderPort.bind(candidate, new EsignProviderExecution.Cancellation(context, flow.id())) : null;
            var pending = scoped == null ? null : scoped.inspectPendingCreation(prepareJob.jobId());
            if (pending == null || pending.preparationActive()) {
                asyncJobControlService.cancel(flow.tenantId(), flow.sourceAppId(), prepareJob.jobId());
            }
            if (pending != null && pending.providerFlowId() != null) {
                scoped.cancelFlow(flow.tenantId(), pending.providerFlowId());
                var current = flowRepository.findById(flow.tenantId(), flow.id()).orElseThrow(EsignException::flowNotFound);
                if (current.providerFlowId() == null) {
                    current = current.markProviderFlowCreated(pending.providerFlowId(), pending.providerFileId(), clock.instant());
                }
                cancelled = current.cancelAfterProvider(clock.instant());
            } else {
                cancelled = flow.cancelBeforeProvider(clock.instant());
            }
        } else {
            EsignProviderPort.bind(provider(flow.provider()), new EsignProviderExecution.Cancellation(context, flow.id()))
                    .cancelFlow(flow.tenantId(), flow.providerFlowId());
            cancelled = flow.cancelAfterProvider(clock.instant());
        }
        EsignFlow saved = flowRepository.save(cancelled);
        List<EsignSigner> cancelledSigners = signers.stream()
                .filter(signer -> signer.status() == io.saasforge.esign.domain.EsignSignerStatus.PENDING
                        || signer.status() == io.saasforge.esign.domain.EsignSignerStatus.SIGN_URL_READY
                        || signer.status() == io.saasforge.esign.domain.EsignSignerStatus.SIGNING)
                .map(signer -> signer.reconcileCancelled(Map.of("cancelSource", "APPLICATION"), clock.instant()))
                .toList();
        if (!cancelledSigners.isEmpty()) {
            signerRepository.saveAll(cancelledSigners);
            Map<Long, EsignSigner> changed = cancelledSigners.stream()
                    .collect(java.util.stream.Collectors.toMap(EsignSigner::id, Function.identity()));
            signers = signers.stream().map(signer -> changed.getOrDefault(signer.id(), signer)).toList();
        }
        publishCancelled(saved, context);
        return EsignFlowView.from(saved, signers, signFieldRepository.findByFlowId(saved.tenantId(), saved.id()));
    }

    private EsignProviderPort provider(EsignProvider provider) {
        requireCancellationRuntime();
        EsignProviderPort port = providerPorts.get(provider);
        if (port == null) throw EsignException.providerUnavailable();
        return port;
    }

    private void requireCancellationRuntime() {
        if (asyncJobControlService == null || eventPublisher == null) {
            throw new IllegalStateException("esign cancellation runtime is not configured");
        }
    }

    private void publishCancelled(EsignFlow flow, SecurityContext context) {
        Map<String, String> attributes = new LinkedHashMap<>(context.actorEventAttributes());
        attributes.put("tenantId", flow.tenantId().toString());
        attributes.put("sourceAppId", flow.sourceAppId().toString());
        attributes.put("flowId", flow.id().toString());
        eventPublisher.publish(EsignFlowCancelled.from(flow), new EventContext(attributes));
    }

    private EsignCreateFlowResult resultFor(EsignFlow flow) {
        Long jobId = asyncJobService.findByIdempotencyKey(io.saasforge.security.ExecutionScope.APP, flow.tenantId(), flow.sourceAppId(), PREPARE_FLOW_JOB_TYPE + ":" + flow.id())
                .map(AsyncJob::jobId)
                .orElse(null);
        return new EsignCreateFlowResult(flow.id(), flow.flowNo(), flow.status(), jobId);
    }

    private static void validateSignersAndFields(CreateEsignFlowCommand command) {
        Set<String> signerKeys = new HashSet<>();
        for (EsignSignerCommand signer : command.signers()) {
            if (!signerKeys.add(signer.signerKey())) {
                throw new IllegalArgumentException("signerKey must be unique");
            }
            if (command.signMode() == EsignSignMode.SEQUENTIAL
                    && (signer.signOrder() == null || signer.signOrder() <= 0)) {
                throw new IllegalArgumentException("signOrder must be positive for sequential signing");
            }
        }

        Set<String> fieldKeys = new HashSet<>();
        Set<String> signerKeysWithFields = new HashSet<>();
        Map<String, EsignSignerCommand> signersByKey = command.signers().stream()
                .collect(java.util.stream.Collectors.toMap(EsignSignerCommand::signerKey, signer -> signer));
        for (EsignSignFieldCommand field : command.signFields()) {
            if (!fieldKeys.add(field.fieldKey())) {
                throw new IllegalArgumentException("fieldKey must be unique");
            }
            EsignSignerCommand signer = signersByKey.get(field.signerKey());
            if (signer == null) {
                throw new IllegalArgumentException("signerKey does not match any signer");
            }
            requireCompatibleAction(signer.signerType(), field.action());
            signerKeysWithFields.add(signer.signerKey());
        }
        for (EsignSignerCommand signer : command.signers()) {
            if (signer.required() && !signerKeysWithFields.contains(signer.signerKey())) {
                throw new IllegalArgumentException("required signer must have at least one sign field");
            }
        }
    }

    private static int normalizedSignOrder(EsignSignMode signMode, EsignSignerCommand signer) {
        return signMode == EsignSignMode.PARALLEL && signer.signOrder() == null ? 1 : signer.signOrder();
    }

    private static void requireCompatibleAction(EsignSignerType signerType, EsignSignAction action) {
        boolean compatible = switch (action) {
            case PERSON_SIGNATURE -> signerType == EsignSignerType.PERSON
                    || signerType == EsignSignerType.LEGAL_REPRESENTATIVE;
            case ORG_SEAL -> signerType == EsignSignerType.ORGANIZATION
                    || signerType == EsignSignerType.LEGAL_REPRESENTATIVE;
            case LEGAL_REP_SIGNATURE -> signerType == EsignSignerType.LEGAL_REPRESENTATIVE;
        };
        if (!compatible) {
            throw new IllegalArgumentException("sign action is not compatible with signer type");
        }
    }

    private static void requireText(String value) {
        if (value == null || value.isBlank()) {
            throw new EsignException(io.saasforge.error.ErrorType.BAD_REQUEST,
                    "ESIGN_SOURCE_FILE_CODE_INVALID", "source file code must not be blank");
        }
    }

    private static String normalizedText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }

    private String sourceContentType(CreateEsignFlowCommand command, String sourceRole) {
        if (sourceRole == null) {
            return Objects.requireNonNull(filePort.openSourceFile(command.context(), command.sourceFileCode(),
                    command.bizType(), command.bizId()), "source file must not be null").contentType();
        }
        if (!(filePort instanceof EsignFilePort.OwnedPreparation owned)) {
            throw new IllegalStateException("Owned eSign source admission is unavailable");
        }
        return owned.describeBoundSourceContentType(command.context(), new EsignFilePort.BoundSource(
                command.sourceFileCode(), command.bizType(), command.bizId(), sourceRole));
    }

    private static void requireSameBoundSource(CreateEsignFlowCommand command, String sourceRole, EsignFlow existing) {
        if (sourceRole != null && (!command.context().tenantId().equals(existing.tenantId())
                || !command.context().appId().equals(existing.sourceAppId())
                || !command.bizType().equals(existing.bizType()) || !command.bizId().equals(existing.bizId())
                || !command.sourceFileCode().equals(existing.sourceFileCode()))) {
            throw EsignException.idempotencyConflict();
        }
    }

    private static void requireSupportedSourceContentType(String contentType) {
        if (!PDF_CONTENT_TYPE.equalsIgnoreCase(contentType) && !DOCX_CONTENT_TYPE.equalsIgnoreCase(contentType)) {
            throw new EsignException(io.saasforge.error.ErrorType.BAD_REQUEST,
                    "ESIGN_SOURCE_FILE_UNSUPPORTED_TYPE", "source file content type is unsupported");
        }
    }

    private record ResolvedSignerCommand(
            EsignSignerCommand command,
            EsignResolvedProviderBinding binding
    ) {
    }
}
