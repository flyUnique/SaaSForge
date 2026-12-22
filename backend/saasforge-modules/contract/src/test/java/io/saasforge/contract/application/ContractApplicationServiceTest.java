package io.saasforge.contract.application;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.contract.application.command.ContractSignerInput;
import io.saasforge.contract.application.command.CreateContractCommand;
import io.saasforge.contract.domain.ContractInstance;
import io.saasforge.contract.domain.ContractInstanceStatus;
import io.saasforge.contract.domain.ContractSignFieldDefinition;
import io.saasforge.contract.domain.ContractSignFieldDefinition.CoordinateOrigin;
import io.saasforge.contract.domain.ContractSigningSelection;
import io.saasforge.contract.domain.ContractSignerDefinition;
import io.saasforge.contract.domain.ContractTemplate;
import io.saasforge.contract.domain.ContractTemplateVersion;
import io.saasforge.contract.port.ContractInstanceRepository;
import io.saasforge.contract.port.ContractTemplateRepository;
import io.saasforge.contract.port.ContractTemplateVersionRepository;
import io.saasforge.esign.domain.EsignSignAction;
import io.saasforge.esign.domain.EsignSignFieldPositionType;
import io.saasforge.esign.domain.EsignSignerType;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ContractApplicationServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-09T08:00:00Z");

    private final InMemoryContractInstanceRepository instances = new InMemoryContractInstanceRepository();
    private final ContractTemplateRepository templates = mock(ContractTemplateRepository.class);
    private final ContractTemplateVersionRepository versions = mock(ContractTemplateVersionRepository.class);
    private final ContractSigningSelectionResolver selectionResolver = mock(ContractSigningSelectionResolver.class);
    private final AsyncJobService jobService = mock(AsyncJobService.class);
    private final AsyncJobControlService jobControlService = mock(AsyncJobControlService.class);
    private ContractApplicationService service;

    @BeforeEach
    void setUp() {
        ContractTemplate template = ContractTemplate.create(
                2001L, 1L, "SERVICE_AGREEMENT", "Service Agreement", "ORDER", null, 7001L, NOW
        ).publish(2101L, 7001L, NOW);
        ContractTemplateVersion version = versionWithBusinessSigner();
        when(templates.findByCode(1L, "SERVICE_AGREEMENT")).thenReturn(Optional.of(template));
        when(versions.findCurrentPublished(1L, 2001L)).thenReturn(Optional.of(version));
        when(selectionResolver.resolve(any())).thenReturn(new ContractSigningSelection(
                1101L,
                1201L,
                1301L,
                1401L,
                Map.of("entityName", "Platform Console Limited", "registrationNo", "CR-1"),
                Map.of("signerName", "Alice", "mobile", "85290000000"),
                Map.of("sealName", "Company Seal", "sealPurpose", "COMPANY_SEAL")
        ));
        when(jobService.submit(any())).thenAnswer(invocation -> {
            SubmitAsyncJobCommand command = invocation.getArgument(0);
            return AsyncJob.create(
                    command, 9001L, io.saasforge.asynctask.core.AsyncJobRequester.system(), null, NOW
            );
        });
        when(jobService.findByIdempotencyKey(org.mockito.ArgumentMatchers.eq(io.saasforge.security.ExecutionScope.APP), any(), any(), any())).thenReturn(Optional.empty());
        service = new ContractApplicationService(
                instances,
                templates,
                versions,
                selectionResolver,
                jobService,
                jobControlService,
                sequence(5001L),
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
    }

    @Test
    void createFreezesSelectionAndSubmitsGenerationJobOnce() {
        ContractCreateResult first = service.create(command());
        when(jobService.findByIdempotencyKey(io.saasforge.security.ExecutionScope.APP, 101L, 1L, "contract-generate:" + first.contractInstanceId()))
                .thenReturn(Optional.of(AsyncJob.create(101L, 1L, 9001L, "contract_generate", "CONTRACT_INSTANCE", first.contractInstanceId().toString(), Map.of(), 3, NOW)));
        ContractCreateResult duplicate = service.create(command());

        assertThat(duplicate.contractInstanceId()).isEqualTo(first.contractInstanceId());
        assertThat(instances.values()).hasSize(1);
        assertThat(instances.require(first.contractInstanceId()).signingEntitySnapshot())
                .containsEntry("entityName", "Platform Console Limited");
        assertThat(instances.require(first.contractInstanceId()).signerSnapshot())
                .extracting(snapshot -> snapshot.get("signerKey"))
                .containsExactly("ourSide", "customer");
        assertThat(instances.require(first.contractInstanceId()).signFieldSnapshot())
                .filteredOn(snapshot -> snapshot.get("fieldKey").equals("customerSeal"))
                .singleElement()
                .satisfies(snapshot -> assertThat(snapshot).containsEntry("keywordOccurrence", java.math.BigInteger.valueOf(2)));
        assertThat(instances.require(first.contractInstanceId()).signFieldSnapshot())
                .filteredOn(snapshot -> snapshot.get("fieldKey").equals("customerSignature"))
                .singleElement()
                .satisfies(snapshot -> assertThat(snapshot)
                        .containsEntry("coordinateOrigin", "PDF_BOTTOM_LEFT"));
        verify(jobService, times(1)).submit(any());

        ArgumentCaptor<SubmitAsyncJobCommand> job = ArgumentCaptor.forClass(SubmitAsyncJobCommand.class);
        verify(jobService).submit(job.capture());
        assertThat(job.getValue().jobType()).isEqualTo("contract_generate");
        assertThat(job.getValue().payload()).containsEntry("startSigning", false);
    }

    @Test
    void createAndStartSigningOnlyRecordsIntentInImmutableJobPayload() {
        service.createAndStartSigning(command());

        ArgumentCaptor<SubmitAsyncJobCommand> job = ArgumentCaptor.forClass(SubmitAsyncJobCommand.class);
        verify(jobService).submit(job.capture());
        assertThat(job.getValue().payload()).containsEntry("startSigning", true);
        assertThat(instances.values().getFirst().status().name()).isEqualTo("PREPARING");
    }

    @Test
    void failedGenerationRetryReusesSnapshotsAndRetriesTheExactJob() {
        ContractCreateResult created = service.create(command());
        ContractInstance preparing = instances.require(created.contractInstanceId());
        ContractInstance failed = preparing.markGenerationFailed(NOW);
        assertThat(instances.update(failed, preparing.versionNo())).isTrue();
        AsyncJob job = AsyncJob.create(101L, 1L, 9001L, "contract_generate", "CONTRACT_INSTANCE", created.contractInstanceId().toString(), Map.of("contractInstanceId", created.contractInstanceId().toString()), 3, NOW);
        when(jobService.findByIdempotencyKey(io.saasforge.security.ExecutionScope.APP, 101L, 1L, "contract-generate:" + created.contractInstanceId()))
                .thenReturn(Optional.of(job));

        ContractInstanceView retried = service.retryGeneration(context(), failed.id(), failed.versionNo());

        assertThat(retried.status().name()).isEqualTo("PREPARING");
        assertThat(retried.variableSnapshot()).isEqualTo(failed.variableSnapshot());
        assertThat(retried.signerSnapshot()).isEqualTo(failed.signerSnapshot());
        assertThat(retried.signFieldSnapshot()).isEqualTo(failed.signFieldSnapshot());
        assertThat(instances.values()).hasSize(1);
        verify(jobControlService).retry(101L, 1L, 9001L);
    }

    @Test
    void pageUsesTenantScopeAndBoundedFilters() {
        ContractCreateResult created = service.create(command());

        ContractInstancePage page = service.page(context(), " CT- ", " ORDER ", " ORD-1001 ",
                ContractInstanceStatus.PREPARING, 1, 20);

        assertThat(page.total()).isEqualTo(1);
        assertThat(page.items()).singleElement()
                .extracting(ContractInstanceView::id)
                .isEqualTo(created.contractInstanceId());
    }

    private static CreateContractCommand command() {
        return new CreateContractCommand(
                context(),
                "ORDER",
                "ORD-1001",
                "SERVICE_AGREEMENT",
                Map.of("customerName", "Acme Limited"),
                List.of(new ContractSignerInput(
                        "customer",
                        EsignSignerType.ORGANIZATION,
                        "Bob",
                        "85291111111",
                        "bob@acme.test",
                        "Acme Limited",
                        "CR-2",
                        null,
                        null,
                        "CUSTOMER",
                        "C-1001"
                )),
                1101L,
                1301L,
                1401L,
                "create-contract:ORD-1001"
        );
    }

    private static ContractTemplateVersion versionWithBusinessSigner() {
        ContractTemplateVersion configured = ContractTemplateValidationServiceTest.configuredVersion();
        List<ContractSignerDefinition> signers = new ArrayList<>(configured.signerSchema());
        signers.add(new ContractSignerDefinition(
                "customer", Set.of(EsignSignerType.ORGANIZATION), "CUSTOMER_SIGNER", "BUSINESS_PARTY", 2, true
        ));
        List<ContractSignFieldDefinition> fields = new ArrayList<>(configured.signFieldSchema());
        fields.add(new ContractSignFieldDefinition(
                "customerSeal", "customer", Map.of(EsignSignerType.ORGANIZATION, EsignSignAction.ORG_SEAL),
                EsignSignFieldPositionType.KEYWORD, null, null, null, "120", "60", "Customer Seal",
                "0", "0", "COMPANY_SEAL", 2, null
        ));
        fields.add(new ContractSignFieldDefinition(
                "customerSignature", "customer", Map.of(EsignSignerType.ORGANIZATION, EsignSignAction.ORG_SEAL),
                EsignSignFieldPositionType.COORDINATE, 1, "100", "200", "120", "60", null,
                null, null, "COMPANY_SEAL", null, CoordinateOrigin.PDF_BOTTOM_LEFT
        ));
        return configured.saveConfiguration(
                configured.documentTemplateId(), 7101L, configured.documentMappingId(), configured.variableSchema(),
                signers, fields, configured.sampleData(), configured.signingPolicy(), configured.signingOptions(),
                configured.changeSummary(), 7001L, NOW
        ).markValidation(List.of(), 7001L, NOW).publish(7001L, NOW);
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(101L, "tenant-101", "ADMIN", "Tenant 101", 0),
                new AppContext(1L, "platform", "Platform Console", 0),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 7001L, "Admin", "INTERNAL"),
                Set.of("CONTRACT_ADMIN"),
                Set.of("contract:instance:create"),
                List.of(),
                "trace-contract"
        );
    }

    private static java.util.function.Supplier<Long> sequence(long first) {
        long[] next = {first};
        return () -> next[0]++;
    }

    private static final class InMemoryContractInstanceRepository implements ContractInstanceRepository {
        private final Map<Long, ContractInstance> values = new LinkedHashMap<>();

        @Override
        public Optional<ContractInstance> findById(Long tenantId, Long instanceId) {
            return Optional.ofNullable(values.get(instanceId)).filter(value -> value.tenantId().equals(tenantId));
        }

        @Override
        public Optional<ContractInstance> findByIdForUpdate(Long tenantId, Long sourceAppId, Long instanceId) {
            return findById(tenantId, instanceId).filter(value -> sourceAppId.equals(value.sourceAppId()));
        }

        @Override
        public Optional<ContractInstance> findByIdempotencyKey(Long tenantId, String idempotencyKey) {
            return values.values().stream()
                    .filter(value -> value.tenantId().equals(tenantId))
                    .filter(value -> value.idempotencyKey().equals(idempotencyKey))
                    .findFirst();
        }

        @Override
        public List<ContractInstance> findByBizIds(Long tenantId, String bizType, Collection<String> bizIds) {
            return values.values().stream()
                    .filter(value -> value.tenantId().equals(tenantId))
                    .filter(value -> value.bizType().equals(bizType) && bizIds.contains(value.bizId()))
                    .toList();
        }

        @Override
        public List<ContractInstance> findPage(
                Long tenantId,
                String contractNo,
                String bizType,
                String bizId,
                ContractInstanceStatus status,
                long offset,
                int limit
        ) {
            return filtered(tenantId, contractNo, bizType, bizId, status).stream().skip(offset).limit(limit).toList();
        }

        @Override
        public long count(
                Long tenantId,
                String contractNo,
                String bizType,
                String bizId,
                ContractInstanceStatus status
        ) {
            return filtered(tenantId, contractNo, bizType, bizId, status).size();
        }

        @Override
        public boolean insertIfAbsent(ContractInstance instance) {
            if (findByIdempotencyKey(instance.tenantId(), instance.idempotencyKey()).isPresent()) {
                return false;
            }
            values.put(instance.id(), instance);
            return true;
        }

        @Override
        public boolean update(ContractInstance instance, long expectedVersionNo) {
            ContractInstance current = values.get(instance.id());
            if (current == null || current.versionNo() != expectedVersionNo) {
                return false;
            }
            values.put(instance.id(), instance);
            return true;
        }

        ContractInstance require(Long id) {
            return values.get(id);
        }

        List<ContractInstance> values() {
            return new ArrayList<>(values.values());
        }

        private List<ContractInstance> filtered(
                Long tenantId,
                String contractNo,
                String bizType,
                String bizId,
                ContractInstanceStatus status
        ) {
            return values.values().stream()
                    .filter(value -> value.tenantId().equals(tenantId))
                    .filter(value -> contractNo == null || value.contractNo().contains(contractNo))
                    .filter(value -> bizType == null || value.bizType().equals(bizType))
                    .filter(value -> bizId == null || value.bizId().equals(bizId))
                    .filter(value -> status == null || value.status() == status)
                    .toList();
        }

        @Override
        public long countBySourceAppAndTemplate(Long sourceAppId, Long templateId) {
            throw new AssertionError("Unused repository capability: countBySourceAppAndTemplate");
        }
}
}
