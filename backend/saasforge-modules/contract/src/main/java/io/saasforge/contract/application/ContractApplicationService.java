package io.saasforge.contract.application;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.contract.application.command.ContractSignerInput;
import io.saasforge.contract.application.command.CreateContractCommand;
import io.saasforge.contract.application.command.ResolveContractSigningSelectionCommand;
import io.saasforge.contract.domain.ContractInstance;
import io.saasforge.contract.domain.ContractInstanceStatus;
import io.saasforge.contract.domain.ContractSignFieldDefinition;
import io.saasforge.contract.domain.ContractSignerDefinition;
import io.saasforge.contract.domain.ContractSigningSelection;
import io.saasforge.contract.domain.ContractTemplate;
import io.saasforge.contract.domain.ContractTemplateStatus;
import io.saasforge.contract.domain.ContractTemplateVersion;
import io.saasforge.contract.domain.ContractTemplateVersionStatus;
import io.saasforge.contract.port.ContractInstanceRepository;
import io.saasforge.contract.port.ContractTemplateRepository;
import io.saasforge.contract.port.ContractTemplateVersionRepository;
import io.saasforge.esign.domain.EsignSignerType;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.Collectors;

public class ContractApplicationService {

    public static final String GENERATE_JOB_TYPE = "contract_generate";
    public static final String INSTANCE_BIZ_TYPE = "CONTRACT_INSTANCE";

    private final ContractInstanceRepository instanceRepository;
    private final ContractTemplateRepository templateRepository;
    private final ContractTemplateVersionRepository versionRepository;
    private final ContractSigningSelectionResolver selectionResolver;
    private final AsyncJobService jobService;
    private final AsyncJobControlService jobControlService;
    private final Supplier<Long> idGenerator;
    private final Clock clock;

    public ContractApplicationService(
            ContractInstanceRepository instanceRepository,
            ContractTemplateRepository templateRepository,
            ContractTemplateVersionRepository versionRepository,
            ContractSigningSelectionResolver selectionResolver,
            AsyncJobService jobService,
            AsyncJobControlService jobControlService,
            Supplier<Long> idGenerator,
            Clock clock
    ) {
        this.instanceRepository = Objects.requireNonNull(instanceRepository, "instanceRepository");
        this.templateRepository = Objects.requireNonNull(templateRepository, "templateRepository");
        this.versionRepository = Objects.requireNonNull(versionRepository, "versionRepository");
        this.selectionResolver = Objects.requireNonNull(selectionResolver, "selectionResolver");
        this.jobService = Objects.requireNonNull(jobService, "jobService");
        this.jobControlService = Objects.requireNonNull(jobControlService, "jobControlService");
        this.idGenerator = Objects.requireNonNull(idGenerator, "idGenerator");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Transactional
    public ContractCreateResult create(CreateContractCommand command) {
        return create(command, false);
    }

    @Transactional
    public ContractCreateResult createAndStartSigning(CreateContractCommand command) {
        return create(command, true);
    }

    public ContractInstanceView get(SecurityContext context, Long contractInstanceId) {
        return ContractInstanceView.from(requireInstance(context.tenantId(), contractInstanceId));
    }

    public List<ContractInstanceView> findByBizIds(
            SecurityContext context,
            String bizType,
            Collection<String> bizIds
    ) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(bizType, "bizType must not be null");
        Collection<String> ids = List.copyOf(Objects.requireNonNull(bizIds, "bizIds must not be null"));
        return instanceRepository.findByBizIds(context.tenantId(), bizType, ids).stream()
                .map(ContractInstanceView::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public ContractInstancePage page(
            SecurityContext context,
            String contractNo,
            String bizType,
            String bizId,
            ContractInstanceStatus status,
            int pageNo,
            int pageSize
    ) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        if (pageNo < 1 || pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("invalid contract page request");
        }
        String normalizedContractNo = optionalText(contractNo);
        String normalizedBizType = optionalText(bizType);
        String normalizedBizId = optionalText(bizId);
        long offset = (long) (pageNo - 1) * pageSize;
        return new ContractInstancePage(
                instanceRepository.findPage(
                        requiredContext.tenantId(), normalizedContractNo, normalizedBizType, normalizedBizId,
                        status, offset, pageSize
                ).stream().map(ContractInstanceView::from).toList(),
                instanceRepository.count(
                        requiredContext.tenantId(), normalizedContractNo, normalizedBizType, normalizedBizId, status
                )
        );
    }

    @Transactional
    public ContractInstanceView retryGeneration(SecurityContext context, Long instanceId, Long versionNo) {
        ContractInstance current = requireInstance(context.tenantId(), instanceId);
        if (current.versionNo() != Objects.requireNonNull(versionNo, "versionNo must not be null")) {
            throw ContractException.instanceConflict("contract instance version conflict");
        }
        ContractInstance retried = current.retryGeneration(clock.instant());
        updateOrThrow(retried, current.versionNo());
        AsyncJob job = jobService.findByIdempotencyKey(io.saasforge.security.ExecutionScope.APP, context.tenantId(), context.appId(), generateJobKey(instanceId))
                .orElseThrow(() -> ContractException.instanceConflict("contract generation job not found"));
        jobControlService.retry(context.tenantId(), context.appId(), job.jobId());
        return ContractInstanceView.from(retried);
    }

    private ContractCreateResult create(CreateContractCommand command, boolean startSigning) {
        CreateContractCommand required = Objects.requireNonNull(command, "command must not be null");
        SecurityContext context = required.context();
        Optional<ContractInstance> existing = instanceRepository.findByIdempotencyKey(
                context.tenantId(), required.idempotencyKey()
        );
        if (existing.isPresent()) {
            return existingResult(existing.orElseThrow());
        }

        ContractTemplate template = templateRepository.findByCode(context.appId(), required.contractTemplateCode())
                .filter(candidate -> candidate.status() == ContractTemplateStatus.ACTIVE)
                .orElseThrow(ContractException::templateNotFound);
        ContractTemplateVersion version = versionRepository.findCurrentPublished(context.appId(), template.id())
                .filter(candidate -> candidate.status() == ContractTemplateVersionStatus.PUBLISHED)
                .orElseThrow(ContractException::templateNotFound);
        ContractSigningSelection selection = selectionResolver.resolve(new ResolveContractSigningSelectionCommand(
                context,
                version.id(),
                required.signingEntityId(),
                required.signingAuthorizationId(),
                required.sealProfileId()
        ));
        SnapshotBundle snapshots = snapshots(version, selection, required.businessSigners());
        Long instanceId = nextId();
        Instant now = clock.instant();
        ContractInstance created = ContractInstance.preparing(
                instanceId,
                context.tenantId(),
                context.appId(),
                required.bizType(),
                required.bizId(),
                "CT-" + instanceId,
                template.id(),
                version.id(),
                required.idempotencyKey(),
                selection.signingEntityId(),
                selection.signerProfileId(),
                selection.sealProfileId(),
                required.variables(),
                selection.entitySnapshot(),
                snapshots.signers(),
                snapshots.policy(),
                snapshots.fields(),
                now
        );
        if (!instanceRepository.insertIfAbsent(created)) {
            return existingResult(instanceRepository.findByIdempotencyKey(
                    context.tenantId(), required.idempotencyKey()
            ).orElseThrow(() -> ContractException.instanceConflict("contract instance insert conflicted")));
        }
        AsyncJob job = submitGenerationJob(created, startSigning);
        return result(created, job.jobId());
    }

    private static String optionalText(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private AsyncJob submitGenerationJob(ContractInstance instance, boolean startSigning) {
        return jobService.submit(new SubmitAsyncJobCommand(
                instance.tenantId(),
                instance.sourceAppId(),
                GENERATE_JOB_TYPE,
                INSTANCE_BIZ_TYPE,
                instance.id().toString(),
                Map.of("contractInstanceId", instance.id().toString(), "startSigning", startSigning),
                3,
                generateJobKey(instance.id()),
                AsyncJobTriggerMode.SCHEDULED,
                0,
                null
        ));
    }

    private ContractCreateResult existingResult(ContractInstance instance) {
        Long jobId = jobService.findByIdempotencyKey(io.saasforge.security.ExecutionScope.APP, instance.tenantId(), instance.sourceAppId(), generateJobKey(instance.id()))
                .map(AsyncJob::jobId)
                .orElse(null);
        return result(instance, jobId);
    }

    private static ContractCreateResult result(ContractInstance instance, Long jobId) {
        return new ContractCreateResult(instance.id(), instance.contractNo(), instance.status(), jobId);
    }

    private static SnapshotBundle snapshots(
            ContractTemplateVersion version,
            ContractSigningSelection selection,
            List<ContractSignerInput> businessSigners
    ) {
        Map<String, ContractSignerInput> inputs = businessSigners.stream().collect(Collectors.toMap(
                ContractSignerInput::signerKey,
                input -> input,
                (left, right) -> { throw ContractException.instanceInvalid("duplicate business signer key"); },
                LinkedHashMap::new
        ));
        List<Map<String, Object>> signerSnapshots = new ArrayList<>();
        Map<String, EsignSignerType> signerTypes = new HashMap<>();
        for (ContractSignerDefinition definition : version.signerSchema().stream()
                .sorted(Comparator.comparingInt(ContractSignerDefinition::signOrder)).toList()) {
            Map<String, Object> snapshot;
            EsignSignerType signerType;
            if ("OUR_SIDE".equals(definition.source())) {
                signerType = resolveOurSideType(definition, selection);
                snapshot = ourSideSnapshot(definition, signerType, selection);
            } else {
                ContractSignerInput input = inputs.remove(definition.signerKey());
                if (input == null) {
                    if (definition.required()) {
                        throw ContractException.instanceInvalid(
                                "required business signer is missing: " + definition.signerKey()
                        );
                    }
                    continue;
                }
                signerType = input.signerType();
                if (!definition.allowedSignerTypes().contains(signerType)) {
                    throw ContractException.instanceInvalid(
                            "business signer type is not allowed: " + definition.signerKey()
                    );
                }
                snapshot = businessSignerSnapshot(definition, input);
            }
            signerTypes.put(definition.signerKey(), signerType);
            signerSnapshots.add(snapshot);
        }
        if (!inputs.isEmpty()) {
            throw ContractException.instanceInvalid("unknown business signer keys: " + inputs.keySet());
        }
        List<Map<String, Object>> fields = version.signFieldSchema().stream()
                .map(field -> fieldSnapshot(field, signerTypes))
                .toList();
        Map<String, Object> policy = new LinkedHashMap<>();
        policy.put("signMode", version.signingPolicy().signMode().name());
        policy.put("signDeadlineDays", version.signingPolicy().signDeadlineDays());
        policy.put("allowRuntimeSelection", version.signingPolicy().allowRuntimeSelection());
        return new SnapshotBundle(signerSnapshots, policy, fields);
    }

    private static EsignSignerType resolveOurSideType(
            ContractSignerDefinition definition,
            ContractSigningSelection selection
    ) {
        if (selection.sealProfileId() != null && definition.allowedSignerTypes().contains(EsignSignerType.ORGANIZATION)) {
            return EsignSignerType.ORGANIZATION;
        }
        return definition.allowedSignerTypes().stream().sorted(Comparator.comparing(Enum::name)).findFirst()
                .orElseThrow();
    }

    private static Map<String, Object> ourSideSnapshot(
            ContractSignerDefinition definition,
            EsignSignerType signerType,
            ContractSigningSelection selection
    ) {
        Map<String, Object> snapshot = baseSignerSnapshot(definition, signerType);
        snapshot.put("signingEntityId", selection.signingEntityId());
        snapshot.put("signerProfileId", selection.signerProfileId());
        snapshot.put("signingAuthorizationId", selection.authorizationId());
        put(snapshot, "sealProfileId", selection.sealProfileId());
        snapshot.putAll(selection.entitySnapshot());
        snapshot.putAll(selection.signerSnapshot());
        snapshot.putAll(selection.sealSnapshot());
        return snapshot;
    }

    private static Map<String, Object> businessSignerSnapshot(
            ContractSignerDefinition definition,
            ContractSignerInput input
    ) {
        Map<String, Object> snapshot = baseSignerSnapshot(definition, input.signerType());
        put(snapshot, "name", input.name());
        put(snapshot, "mobile", input.mobile());
        put(snapshot, "email", input.email());
        put(snapshot, "organizationName", input.organizationName());
        put(snapshot, "organizationRegistrationNo", input.organizationRegistrationNo());
        put(snapshot, "legalRepresentativeName", input.legalRepresentativeName());
        put(snapshot, "operatorName", input.operatorName());
        put(snapshot, "refType", input.refType());
        put(snapshot, "refId", input.refId());
        return snapshot;
    }

    private static Map<String, Object> baseSignerSnapshot(
            ContractSignerDefinition definition,
            EsignSignerType signerType
    ) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("signerKey", definition.signerKey());
        snapshot.put("signerType", signerType.name());
        snapshot.put("signerRole", definition.signerRole());
        snapshot.put("source", definition.source());
        snapshot.put("signOrder", definition.signOrder());
        snapshot.put("required", definition.required());
        return snapshot;
    }

    private static Map<String, Object> fieldSnapshot(
            ContractSignFieldDefinition field,
            Map<String, EsignSignerType> signerTypes
    ) {
        EsignSignerType signerType = signerTypes.get(field.signerKey());
        if (signerType == null) {
            throw ContractException.instanceInvalid("sign field references an unresolved signer: " + field.signerKey());
        }
        var action = field.actionsBySignerType().get(signerType);
        if (action == null) {
            throw ContractException.instanceInvalid("sign field has no action for signer type: " + field.fieldKey());
        }
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("fieldKey", field.fieldKey());
        snapshot.put("signerKey", field.signerKey());
        snapshot.put("action", action.name());
        snapshot.put("positionType", field.positionType().name());
        put(snapshot, "pageNo", field.pageNo());
        put(snapshot, "x", field.x());
        put(snapshot, "y", field.y());
        snapshot.put("width", field.width());
        snapshot.put("height", field.height());
        put(snapshot, "keyword", field.keyword());
        put(snapshot, "keywordOffsetX", field.keywordOffsetX());
        put(snapshot, "keywordOffsetY", field.keywordOffsetY());
        put(snapshot, "keywordOccurrence", field.keywordOccurrence());
        put(snapshot, "coordinateOrigin", field.coordinateOrigin() == null ? null : field.coordinateOrigin().name());
        put(snapshot, "sealPurpose", field.sealPurpose());
        return snapshot;
    }

    private ContractInstance requireInstance(Long tenantId, Long instanceId) {
        return instanceRepository.findById(tenantId, instanceId).orElseThrow(ContractException::instanceNotFound);
    }

    private void updateOrThrow(ContractInstance instance, long expectedVersionNo) {
        if (!instanceRepository.update(instance, expectedVersionNo)) {
            throw ContractException.instanceConflict("contract instance version conflict");
        }
    }

    private Long nextId() {
        Long id = idGenerator.get();
        if (id == null || id <= 0) {
            throw new IllegalStateException("idGenerator must return a positive id");
        }
        return id;
    }

    public static String generateJobKey(Long instanceId) {
        return "contract-generate:" + instanceId;
    }

    private static void put(Map<String, Object> values, String key, Object value) {
        if (value != null) {
            values.put(key, value);
        }
    }

    private record SnapshotBundle(
            List<Map<String, Object>> signers,
            Map<String, Object> policy,
            List<Map<String, Object>> fields
    ) {
    }
}
