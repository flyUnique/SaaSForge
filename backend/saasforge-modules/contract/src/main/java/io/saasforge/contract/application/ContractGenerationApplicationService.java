package io.saasforge.contract.application;

import io.saasforge.contract.domain.ContractGenerated;
import io.saasforge.contract.domain.ContractInstance;
import io.saasforge.contract.domain.ContractInstanceStatus;
import io.saasforge.contract.domain.ContractSignFieldDefinition;
import io.saasforge.contract.domain.ContractSignFieldDefinition.CoordinateOrigin;
import io.saasforge.contract.domain.ContractTemplateVersion;
import io.saasforge.contract.port.ContractDocumentRenderPort;
import io.saasforge.contract.port.FormalContractOutputProof;
import io.saasforge.contract.port.FormalContractSourceProof;
import io.saasforge.contract.port.ContractDocumentRenderPort.ContractRenderRequest;
import io.saasforge.contract.port.ContractDocumentRenderPort.RenderedContractDocument;
import io.saasforge.contract.port.ContractFilePort;
import io.saasforge.contract.port.ContractFilePort.StoredContractFile;
import io.saasforge.contract.port.ContractInstanceRepository;
import io.saasforge.contract.port.ContractPdfConversionPort;
import io.saasforge.contract.port.ContractPdfConversionPort.KeywordQuery;
import io.saasforge.contract.port.ContractPdfConversionPort.SourceDocument;
import io.saasforge.contract.port.ContractTemplateVersionRepository;
import io.saasforge.esign.domain.EsignSignAction;
import io.saasforge.esign.domain.EsignSignFieldPositionType;
import io.saasforge.esign.domain.EsignSignerType;
import io.saasforge.event.model.EventContext;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public class ContractGenerationApplicationService {

    private final ContractInstanceRepository instanceRepository;
    private final ContractTemplateVersionRepository versionRepository;
    private final ContractDocumentRenderPort renderPort;
    private final ContractPdfConversionPort conversionPort;
    private final ContractPdfLayoutValidator layoutValidator;
    private final ContractFilePort filePort;
    private final Clock clock;
    private final EventPublisher eventPublisher;
    private final ContractPdfWorkflowMetrics metrics;
    private final ContractGenerationAttemptFence attempts;

    public ContractGenerationApplicationService(
            ContractInstanceRepository instanceRepository,
            ContractTemplateVersionRepository versionRepository,
            ContractDocumentRenderPort renderPort,
            ContractPdfConversionPort conversionPort,
            ContractPdfLayoutValidator layoutValidator,
            ContractFilePort filePort,
            Clock clock,
            EventPublisher eventPublisher,
            ContractPdfWorkflowMetrics metrics,
            ContractGenerationAttemptFence attempts
    ) {
        this.instanceRepository = Objects.requireNonNull(instanceRepository, "instanceRepository");
        this.versionRepository = Objects.requireNonNull(versionRepository, "versionRepository");
        this.renderPort = Objects.requireNonNull(renderPort, "renderPort");
        this.conversionPort = Objects.requireNonNull(conversionPort, "conversionPort");
        this.layoutValidator = Objects.requireNonNull(layoutValidator, "layoutValidator");
        this.filePort = Objects.requireNonNull(filePort, "filePort");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.eventPublisher = Objects.requireNonNull(eventPublisher, "eventPublisher");
        this.metrics = Objects.requireNonNull(metrics, "metrics must not be null");
        this.attempts = Objects.requireNonNull(attempts, "attempts");
    }

    public PreparedGeneratedContract preparePdf(
            SecurityContext context,
            Long contractInstanceId,
            FormalContractSourceProof.Attempt attempt
    ) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        Long requiredInstanceId = positiveId(contractInstanceId, "contractInstanceId");
        Objects.requireNonNull(attempt, "attempt");
        ContractInstance instance = require(requiredContext.tenantId(), requiredInstanceId);
        requireSourceApp(requiredContext, instance);
        if (postGenerationState(instance.status())) {
            StoredContractFile stored = filePort.findAvailableGeneratedPdf(
                    requiredContext, instance.id(), instance.generatedFileCode()
            ).orElseThrow(() -> ContractException.instanceInvalid("generated contract PDF is unavailable"));
            return prepared(instance, stored, attempt);
        }
        if (instance.status() != ContractInstanceStatus.PREPARING) {
            throw ContractException.instanceConflict("contract is not preparing");
        }

        ContractTemplateVersion version = versionRepository.findById(
                        instance.sourceAppId(), instance.templateVersionId())
                .filter(candidate -> candidate.templateId().equals(instance.templateId()))
                .orElseThrow(() -> ContractException.instanceInvalid("contract template snapshot is unavailable"));
        if (!positive(version.documentTemplateId()) || !positive(version.documentRevisionId()) || !positive(version.documentMappingId())) {
            throw ContractException.instanceInvalid("contract document snapshot is unavailable");
        }
        List<ContractSignFieldDefinition> signFields = signFields(instance);
        var owner = new FormalContractSourceProof.Owner(requiredContext.appContext(), instance.tenantId(),
                instance.id(), instance.versionNo(), instance.templateId(), version.id(), attempt);
        var generation = new FormalContractOutputProof.Generation(owner, version.documentTemplateId(),
                version.documentRevisionId(), version.documentMappingId());
        var recovered = filePort.recoverGeneratedPdf(requiredContext, generation);
        if (recovered.isPresent()) {
            return prepared(instance, recovered.orElseThrow(), attempt);
        }
        RenderedContractDocument rendered = renderPort.render(new ContractRenderRequest(
                instance.sourceAppId(),
                version.documentTemplateId(),
                version.documentRevisionId(),
                version.documentMappingId(),
                instance.variableSnapshot(),
                owner
        ));
        ContractPdfDocument pdf = conversionPort.convert(
                requiredContext,
                attempt.jobId(),
                new SourceDocument(rendered.filename(), rendered.contentType(), rendered.content()),
                keywordQueries(signFields),
                observer(ContractPdfWorkflowMetrics.Flow.FORMAL)
        );
        try {
            observed(
                    ContractPdfWorkflowMetrics.Flow.FORMAL,
                    ContractPdfWorkflowMetrics.Phase.LAYOUT_VALIDATION,
                    () -> layoutValidator.validate(pdf, signFields)
            );
            recordSelectedKeywords(ContractPdfWorkflowMetrics.Flow.FORMAL, signFields);
        } catch (ContractException exception) {
            recordKeywordFailure(ContractPdfWorkflowMetrics.Flow.FORMAL, exception);
            throw exception;
        }
        StoredContractFile stored = observed(
                ContractPdfWorkflowMetrics.Flow.FORMAL,
                ContractPdfWorkflowMetrics.Phase.FILE_SAVE,
                () -> filePort.saveGeneratedPdf(
                        requiredContext, new FormalContractOutputProof(generation, pdf.content().length, pdf.checksumSha256()), pdf)
        );
        if (!stored.checksumSha256().equals(pdf.checksumSha256())) {
            throw ContractException.instanceInvalid("generated contract PDF descriptor does not match content");
        }
        return prepared(instance, stored, attempt);
    }

    @Transactional
    public ContractInstanceView markGenerated(
            SecurityContext context,
            PreparedGeneratedContract prepared
    ) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        PreparedGeneratedContract requiredPrepared = Objects.requireNonNull(
                prepared, "prepared must not be null");
        if (!requiredPrepared.tenantId().equals(requiredContext.tenantId())
                || !requiredPrepared.sourceAppId().equals(requiredContext.appId())) {
            throw ContractException.instanceNotFound();
        }
        ContractInstance current = instanceRepository.findByIdForUpdate(requiredContext.tenantId(),
                requiredContext.appId(), requiredPrepared.contractInstanceId()).orElseThrow(ContractException::instanceNotFound);
        var deadline = attempts.lockJob(requiredContext, current.id(), requiredPrepared.attempt(), false);
        StoredContractFile verified = filePort.findAvailableGeneratedPdf(
                requiredContext, current.id(), requiredPrepared.file().fileCode()
        ).orElseThrow(() -> ContractException.instanceInvalid("generated contract PDF is unavailable"));
        if (!verified.equals(requiredPrepared.file())) {
            throw ContractException.instanceInvalid("generated contract PDF descriptor changed");
        }
        attempts.requireLive(deadline);
        if (postGenerationState(current.status())
                && requiredPrepared.file().fileCode().equals(current.generatedFileCode())) {
            return ContractInstanceView.from(current);
        }
        if (current.status() != ContractInstanceStatus.PREPARING) {
            throw ContractException.instanceConflict("contract is not preparing");
        }
        if (current.versionNo() != requiredPrepared.expectedVersionNo()) {
            throw ContractException.instanceConflict("contract instance version conflict");
        }

        ContractInstance generated = current.markGenerated(
                requiredPrepared.file().fileCode(), clock.instant());
        if (instanceRepository.update(generated, current.versionNo())) {
            attempts.requireLive(deadline);
            publishGenerated(requiredContext, generated);
            return ContractInstanceView.from(generated);
        }
        ContractInstance reloaded = require(current.tenantId(), current.id());
        requireSourceApp(requiredContext, reloaded);
        attempts.requireLive(deadline);
        if (postGenerationState(reloaded.status())
                && requiredPrepared.file().fileCode().equals(reloaded.generatedFileCode())) {
            return ContractInstanceView.from(reloaded);
        }
        throw ContractException.instanceConflict("contract instance version conflict");
    }

    @Transactional
    public void markFailed(Long tenantId, Long sourceAppId, Long contractInstanceId) {
        if (!positive(tenantId) || !positive(sourceAppId) || !positive(contractInstanceId)) {
            return;
        }
        try {
            Optional<ContractInstance> found = instanceRepository.findById(tenantId, contractInstanceId);
            if (found.isEmpty()) {
                return;
            }
            ContractInstance current = found.orElseThrow();
            if (!current.sourceAppId().equals(sourceAppId)
                    || current.status() != ContractInstanceStatus.PREPARING) {
                return;
            }
            instanceRepository.update(current.markGenerationFailed(clock.instant()), current.versionNo());
        } catch (RuntimeException ignored) {
            // The async job is already terminal; generation cleanup is deliberately best-effort.
        }
    }

    private ContractInstance require(Long tenantId, Long instanceId) {
        return instanceRepository.findById(tenantId, instanceId)
                .orElseThrow(ContractException::instanceNotFound);
    }

    private static void requireSourceApp(SecurityContext context, ContractInstance instance) {
        if (!instance.sourceAppId().equals(context.appId())) {
            throw ContractException.instanceNotFound();
        }
    }

    private void publishGenerated(SecurityContext context, ContractInstance instance) {
        Map<String, String> attributes = new LinkedHashMap<>(context.actorEventAttributes());
        attributes.put("tenantId", instance.tenantId().toString());
        attributes.put("sourceAppId", instance.sourceAppId().toString());
        eventPublisher.publish(
                new ContractGenerated(instance, instance.updatedAt()),
                new EventContext(attributes)
        );
    }

    private static PreparedGeneratedContract prepared(
            ContractInstance instance,
            StoredContractFile stored,
            FormalContractSourceProof.Attempt attempt
    ) {
        return new PreparedGeneratedContract(
                instance.tenantId(),
                instance.sourceAppId(),
                instance.id(),
                instance.versionNo(),
                stored,
                attempt
        );
    }

    private static List<KeywordQuery> keywordQueries(List<ContractSignFieldDefinition> fields) {
        return fields.stream()
                .filter(field -> field.positionType() == EsignSignFieldPositionType.KEYWORD)
                .map(field -> new KeywordQuery(field.fieldKey(), field.keyword()))
                .toList();
    }

    private ContractPdfConversionPort.PhaseObserver observer(ContractPdfWorkflowMetrics.Flow flow) {
        return (phase, outcome, duration) -> metrics.recordDuration(flow, phase, outcome, duration);
    }

    private <T> T observed(
            ContractPdfWorkflowMetrics.Flow flow,
            ContractPdfWorkflowMetrics.Phase phase,
            ObservedOperation<T> operation
    ) {
        long startedAt = System.nanoTime();
        try {
            T result = operation.invoke();
            metrics.recordDuration(flow, phase, ContractPdfWorkflowMetrics.Outcome.SUCCESS,
                    elapsed(startedAt));
            return result;
        } catch (ContractException exception) {
            metrics.recordDuration(flow, phase, contractOutcome(exception), elapsed(startedAt));
            throw exception;
        } catch (RuntimeException exception) {
            metrics.recordDuration(flow, phase, ContractPdfWorkflowMetrics.Outcome.FAILURE,
                    elapsed(startedAt));
            throw exception;
        }
    }

    private static Duration elapsed(long startedAt) {
        long elapsed = System.nanoTime() - startedAt;
        return elapsed < 0 ? Duration.ZERO : Duration.ofNanos(elapsed);
    }

    private static ContractPdfWorkflowMetrics.Outcome contractOutcome(ContractException exception) {
        return "CONTRACT_PDF_CONVERSION_TIMEOUT".equals(exception.errorCode())
                ? ContractPdfWorkflowMetrics.Outcome.TIMEOUT
                : ContractPdfWorkflowMetrics.Outcome.FAILURE;
    }

    private void recordSelectedKeywords(
            ContractPdfWorkflowMetrics.Flow flow,
            List<ContractSignFieldDefinition> fields
    ) {
        for (ContractSignFieldDefinition field : fields) {
            if (field.positionType() == EsignSignFieldPositionType.KEYWORD) {
                metrics.recordKeywordOutcome(flow, ContractPdfWorkflowMetrics.KeywordOutcome.SELECTED);
            }
        }
    }

    private void recordKeywordFailure(ContractPdfWorkflowMetrics.Flow flow, ContractException exception) {
        if ("CONTRACT_SIGN_KEYWORD_NOT_FOUND".equals(exception.errorCode())) {
            metrics.recordKeywordOutcome(flow, ContractPdfWorkflowMetrics.KeywordOutcome.NOT_FOUND);
        } else if ("CONTRACT_SIGN_KEYWORD_AMBIGUOUS".equals(exception.errorCode())) {
            metrics.recordKeywordOutcome(flow, ContractPdfWorkflowMetrics.KeywordOutcome.AMBIGUOUS);
        }
    }

    private static List<ContractSignFieldDefinition> signFields(ContractInstance instance) {
        try {
            Map<String, EsignSignerType> signerTypes = new LinkedHashMap<>();
            for (Map<String, Object> signer : instance.signerSnapshot()) {
                String signerKey = text(signer, "signerKey");
                EsignSignerType signerType = EsignSignerType.valueOf(text(signer, "signerType"));
                if (signerTypes.put(signerKey, signerType) != null) {
                    throw ContractException.instanceInvalid("contract signer snapshot is invalid");
                }
            }
            List<ContractSignFieldDefinition> fields = new ArrayList<>();
            for (Map<String, Object> snapshot : instance.signFieldSnapshot()) {
                fields.add(signField(snapshot, signerTypes));
            }
            return List.copyOf(fields);
        } catch (ContractException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw ContractException.instanceInvalid("contract sign field snapshot is invalid");
        }
    }

    private static ContractSignFieldDefinition signField(
            Map<String, Object> snapshot,
            Map<String, EsignSignerType> signerTypes
    ) {
        String signerKey = text(snapshot, "signerKey");
        EsignSignerType signerType = signerTypes.get(signerKey);
        if (signerType == null) {
            throw ContractException.instanceInvalid("contract sign field snapshot is invalid");
        }
        EsignSignFieldPositionType positionType = EsignSignFieldPositionType.valueOf(
                text(snapshot, "positionType"));
        Integer keywordOccurrence = positionType == EsignSignFieldPositionType.KEYWORD
                ? nullableInteger(snapshot, "keywordOccurrence") : null;
        CoordinateOrigin coordinateOrigin = null;
        if (positionType == EsignSignFieldPositionType.COORDINATE) {
            coordinateOrigin = CoordinateOrigin.valueOf(text(snapshot, "coordinateOrigin"));
        }
        return new ContractSignFieldDefinition(
                text(snapshot, "fieldKey"),
                signerKey,
                Map.of(signerType, EsignSignAction.valueOf(text(snapshot, "action"))),
                positionType,
                nullableInteger(snapshot, "pageNo"),
                optionalText(snapshot, "x"),
                optionalText(snapshot, "y"),
                text(snapshot, "width"),
                text(snapshot, "height"),
                optionalText(snapshot, "keyword"),
                optionalText(snapshot, "keywordOffsetX"),
                optionalText(snapshot, "keywordOffsetY"),
                optionalText(snapshot, "sealPurpose"),
                keywordOccurrence,
                coordinateOrigin
        );
    }

    private static String text(Map<String, Object> values, String key) {
        String value = optionalText(values, key);
        if (value == null) {
            throw ContractException.instanceInvalid("contract sign field snapshot is invalid");
        }
        return value;
    }

    private static String optionalText(Map<String, Object> values, String key) {
        Object value = values.get(key);
        return value instanceof String text && !text.isBlank() ? text : null;
    }

    private static Integer nullableInteger(Map<String, Object> values, String key) {
        Object value = values.get(key);
        if (value == null) {
            return null;
        }
        String raw;
        if (value instanceof Number number) {
            raw = number.toString();
        } else if (value instanceof String text && !text.isBlank()) {
            raw = text;
        } else {
            throw ContractException.instanceInvalid("contract sign field snapshot is invalid");
        }
        if (raw.length() > 256) {
            throw ContractException.instanceInvalid("contract sign field snapshot is invalid");
        }
        try {
            return new BigDecimal(raw).intValueExact();
        } catch (NumberFormatException | ArithmeticException exception) {
            throw ContractException.instanceInvalid("contract sign field snapshot is invalid");
        }
    }

    private static boolean postGenerationState(ContractInstanceStatus status) {
        return switch (status) {
            case GENERATED, SIGNING, SIGNED, SIGN_REJECTED, SIGN_EXPIRED, CANCELLED -> true;
            case PREPARING, FAILED -> false;
        };
    }

    private static Long positiveId(Long value, String name) {
        if (!positive(value)) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    private static boolean positive(Long value) {
        return value != null && value > 0;
    }

    public record PreparedGeneratedContract(
            Long tenantId,
            Long sourceAppId,
            Long contractInstanceId,
            long expectedVersionNo,
            StoredContractFile file,
            FormalContractSourceProof.Attempt attempt
    ) {
        public PreparedGeneratedContract {
            tenantId = positiveId(tenantId, "tenantId");
            sourceAppId = positiveId(sourceAppId, "sourceAppId");
            contractInstanceId = positiveId(contractInstanceId, "contractInstanceId");
            if (expectedVersionNo < 0) {
                throw new IllegalArgumentException("expectedVersionNo must not be negative");
            }
            file = Objects.requireNonNull(file, "file must not be null");
            Objects.requireNonNull(attempt, "attempt");
        }
    }

    @FunctionalInterface
    private interface ObservedOperation<T> {
        T invoke();
    }
}
