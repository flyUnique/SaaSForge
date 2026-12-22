package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxProviderRouteEntity;
import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProcess;
import io.saasforge.sandbox.core.runtime.SandboxProcessStatus;
import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxProviderEventAcceptance;
import io.saasforge.sandbox.port.SandboxProviderEventAcceptance.Status;
import org.apache.ibatis.annotations.Insert;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SandboxRuntimePersistenceContractTest {

    private static final Instant NOW = Instant.parse("2026-08-25T10:00:00Z");
    private static final Instant EXPIRES_AT = NOW.plusSeconds(3600);
    private static final SandboxRuntimeScope SCOPE = new SandboxRuntimeScope(101L, 202L);

    @Test
    void instanceConverterPopulatesSchemaRequiredExpiryAndSessionVersion() {
        SandboxInstance instance = requestedInstance();

        SandboxInstanceEntity entity = new SandboxInstanceEntityConverter().toEntity(instance);

        assertThat(entity.expiresAt).isEqualTo(EXPIRES_AT);
        assertThat(entity.providerBindingDigest).isNull();
        assertThat(entity.providerSessionVersion).isZero();
        assertThat(entity.providerSessionFencingToken).isNull();
    }

    @Test
    void instanceRoundTripPreservesExpiry() {
        SandboxInstanceEntity entity = new SandboxInstanceEntityConverter().toEntity(requestedInstance());

        SandboxInstance restored = new SandboxInstanceEntityConverter().toAggregate(entity);

        assertThat(restored.expiresAt()).isEqualTo(EXPIRES_AT);
    }

    @Test
    void instanceRoundTripPreservesSessionRotationReturnStatus() {
        SandboxInstance instance = requestedInstance();
        instance.transitionTo(SandboxInstanceStatus.PROVISIONING, NOW.plusSeconds(1), instance.fencingToken());
        instance.transitionTo(SandboxInstanceStatus.RUNNING, NOW.plusSeconds(2), instance.fencingToken());
        instance.beginSessionRotation(NOW.plusSeconds(3), instance.fencingToken());

        SandboxInstanceEntity entity = new SandboxInstanceEntityConverter().toEntity(instance);
        SandboxInstance restored = new SandboxInstanceEntityConverter().toAggregate(entity);

        assertThat(entity.rotationReturnStatus).isEqualTo(SandboxInstanceStatus.RUNNING.name());
        assertThat(restored.status()).isEqualTo(SandboxInstanceStatus.ROTATING);
        assertThat(restored.rotationReturnStatus()).hasValue(SandboxInstanceStatus.RUNNING);
    }

    @Test
    void operationRoundTripPreservesProviderEffectProgress() {
        SandboxOperation operation = SandboxOperation.reconstitute(
                9001L,
                SCOPE,
                7001L,
                SandboxOperationType.SANDBOX_CREATE,
                digest('d'),
                "idem-9001",
                io.saasforge.sandbox.core.runtime.SandboxOperationStatus.IN_FLIGHT,
                null,
                new io.saasforge.sandbox.provider.SandboxProviderEffectState(
                        SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED,
                        digest('e'),
                        3L
                ),
                1L,
                2L,
                NOW,
                NOW.plusSeconds(1)
        );

        SandboxOperationEntity entity = new SandboxOperationEntityConverter().toEntity(operation);
        SandboxOperation restored = new SandboxOperationEntityConverter().toAggregate(entity);

        assertThat(entity.providerEffectPhase).isEqualTo(SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED.name());
        assertThat(entity.providerEffectReferenceDigest).isEqualTo(digest('e'));
        assertThat(entity.providerEffectVersion).isEqualTo(3L);
        assertThat(restored.providerEffect()).isEqualTo(operation.providerEffect());
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void unknownReconciliationFiltersUnobservableManagedInlineWritesBeforeLimit() {
        var mapper = mock(SandboxOperationMapper.class);
        var repository = new MybatisSandboxOperationRepository(mapper, new SandboxOperationEntityConverter());

        repository.findUnknown(1);

        var captor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(mapper).selectList(captor.capture());
        var query = captor.getValue();
        String sql = query.getSqlSegment().replaceAll("#\\{ew\\.paramNameValuePairs\\.MPGENVAL[0-9]+}", "?");
        assertThat(sql).isEqualTo("(status = ? AND NOT (operation_type = ? AND provider_effect_phase = ?"
                + " AND ((request_reason IS NOT NULL AND request_reason = ?)"
                + " OR (request_execution_reference IS NOT NULL AND request_execution_reference LIKE ?))))"
                + " ORDER BY updated_at ASC limit 1");
        assertThat(query.getParamNameValuePairs().values()).containsExactlyInAnyOrder(
                "UNKNOWN", "FILE_WRITE", "DATA_PLANE_PENDING", "MANAGED_INLINE_INPUT", "sandbox-inline-input:%");
    }

    @Test
    void providerEffectAdvanceUsesIndependentCasVersion() {
        SandboxOperationMapper mapper = mock(SandboxOperationMapper.class);
        when(mapper.update(any(), any())).thenReturn(1);
        MybatisSandboxOperationRepository repository = new MybatisSandboxOperationRepository(
                mapper,
                new SandboxOperationEntityConverter()
        );

        boolean advanced = repository.advanceProviderEffect(
                SCOPE,
                9001L,
                0L,
                SandboxProviderEffectPhase.NOT_STARTED,
                SandboxProviderEffectPhase.CONTROL_PLANE_PENDING,
                digest('f'),
                NOW
        );

        assertThat(advanced).isTrue();
        @SuppressWarnings("rawtypes")
        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper> wrapperCaptor =
                ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper.class);
        verify(mapper).update(org.mockito.ArgumentMatchers.isNull(), wrapperCaptor.capture());
        assertThat(wrapperCaptor.getValue().getSqlSet())
                .contains(
                        "provider_effect_phase",
                        "provider_effect_reference_digest",
                        "provider_effect_version",
                        "updated_at"
                );
        assertThat(wrapperCaptor.getValue().getSqlSegment())
                .contains("tenant_id", "source_app_id", "id", "provider_effect_version", "provider_effect_phase");
    }

    @Test
    void providerSessionMutationUsesVersionFenceSessionVersionAndDigestCas() {
        SandboxInstanceMapper mapper = mock(SandboxInstanceMapper.class);
        when(mapper.update(any(), any())).thenReturn(1);
        SandboxInstance instance = requestedInstance();
        instance.replaceProtectedProviderSession(
                "application/json",
                "next-session-cipher",
                digest('f'),
                0L,
                NOW.plusSeconds(1)
        );
        instance.recordProviderSessionExpiresAt(NOW.plusSeconds(3600), 0L, NOW.plusSeconds(1));
        MybatisSandboxInstanceRepository repository = new MybatisSandboxInstanceRepository(
                mapper,
                new SandboxInstanceEntityConverter()
        );

        assertThat(repository.updateProviderSessionIfMatches(instance, 0L, 0L, 0L, null)).isTrue();

        @SuppressWarnings("rawtypes")
        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper> wrapperCaptor =
                ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper.class);
        ArgumentCaptor<SandboxInstanceEntity> entityCaptor = ArgumentCaptor.forClass(SandboxInstanceEntity.class);
        verify(mapper).update(entityCaptor.capture(), wrapperCaptor.capture());
        assertThat(wrapperCaptor.getValue().getSqlSet()).contains(
                "provider_session_format",
                "provider_session_digest",
                "provider_session_payload",
                "provider_session_version",
                "provider_session_fencing_token"
        );
        assertThat(wrapperCaptor.getValue().getSqlSet()).doesNotContain("provider_session_expires_at");
        assertThat(entityCaptor.getValue().providerSessionExpiresAt).isEqualTo(NOW.plusSeconds(3600));
        assertThat(wrapperCaptor.getValue().getSqlSegment()).contains(
                "tenant_id",
                "source_app_id",
                "id",
                "version_no",
                "fencing_token",
                "provider_session_version",
                "provider_session_digest"
        );
        assertThat(instance.versionNo()).isEqualTo(1L);
    }

    @Test
    void instanceRoundTripPreservesProviderSessionEncryptionFenceSeparatelyFromCurrentFence() {
        SandboxInstance instance = SandboxInstance.reconstitute(
                7001L,
                SCOPE,
                "SANDBOX",
                "7001",
                "template-code",
                1,
                digest('a'),
                "profile-code",
                1,
                digest('b'),
                "fake-sandbox",
                "v1",
                digest('c'),
                "{\"safe\":\"route\"}",
                "json",
                "binding-cipher",
                digest('d'),
                NOW,
                "scope-tag-1",
                "provider-sandbox-1",
                digest('e'),
                "json",
                digest('f'),
                "session-cipher",
                2L,
                3L,
                SandboxInstanceStatus.RUNNING,
                5L,
                9L,
                EXPIRES_AT,
                NOW,
                NOW
        );
        instance.recordProviderSessionExpiresAt(NOW.plusSeconds(1800), instance.fencingToken(), NOW.plusSeconds(1));

        SandboxInstanceEntity entity = new SandboxInstanceEntityConverter().toEntity(instance);
        SandboxInstance restored = new SandboxInstanceEntityConverter().toAggregate(entity);

        assertThat(entity.providerSessionFencingToken).isEqualTo(3L);
        assertThat(restored.providerSessionFencingToken()).hasValue(3L);
        assertThat(restored.providerSessionExpiresAt()).contains(NOW.plusSeconds(1800));
        assertThat(restored.fencingToken()).isEqualTo(5L);
        assertThat(restored.versionNo()).isEqualTo(9L);
    }

    @Test
    void processRoundTripPreservesProviderProcessState() {
        SandboxProcess process = SandboxProcess.reconstitute(
                8001L,
                SCOPE,
                7001L,
                9001L,
                digest('a'),
                "provider-process-1",
                SandboxProcessStatus.EXITED,
                0,
                NOW,
                NOW.plusSeconds(2),
                5L
        );

        SandboxProcessEntity entity = new SandboxProcessEntityConverter().toEntity(process);
        SandboxProcess restored = new SandboxProcessEntityConverter().toAggregate(entity);

        assertThat(entity.providerProcessId).isEqualTo("provider-process-1");
        assertThat(entity.exitCode).isZero();
        assertThat(restored.providerProcessId()).hasValue("provider-process-1");
        assertThat(restored.exitCode()).hasValue(0);
        assertThat(restored.versionNo()).isEqualTo(5L);
    }

    @Test
    void aggregateUpdateRepositoriesAdvanceStoredVersion() {
        SandboxInstanceMapper instanceMapper = mock(SandboxInstanceMapper.class);
        SandboxProcessMapper processMapper = mock(SandboxProcessMapper.class);
        SandboxOperationMapper operationMapper = mock(SandboxOperationMapper.class);

        new MybatisSandboxInstanceRepository(instanceMapper, new SandboxInstanceEntityConverter())
                .updateIfVersionMatches(requestedInstance(), 5L);
        new MybatisSandboxProcessRepository(processMapper, new SandboxProcessEntityConverter())
                .updateIfVersionMatches(process(), 6L);
        new MybatisSandboxOperationRepository(operationMapper, new SandboxOperationEntityConverter())
                .updateIfVersionMatches(operation(), 7L);

        assertThat(capturedInstanceUpdate(instanceMapper).versionNo).isEqualTo(6L);
        assertThat(capturedProcessUpdate(processMapper).versionNo).isEqualTo(7L);
        assertThat(capturedOperationUpdate(operationMapper).versionNo).isEqualTo(8L);
    }

    @Test
    void jsonbColumnsUseProjectJsonbTypeHandler() throws Exception {
        assertJsonbField(SandboxProviderRouteEntity.class, "routeSnapshot");
        assertJsonbField(SandboxInstanceEntity.class, "providerRouteSnapshot");
        assertJsonbField(SandboxOperationEntity.class, "requestJson");
        assertJsonbField(SandboxOperationResultEntity.class, "payloadJson");
        assertJsonbField(SandboxEventEntity.class, "payloadJson");
    }

    @Test
    void aggregateUpdatesCannotOverwriteProviderSessionOutsideDedicatedCas() throws Exception {
        assertNeverUpdatedField(SandboxInstanceEntity.class, "providerSessionFormat");
        assertNeverUpdatedField(SandboxInstanceEntity.class, "providerSessionDigest");
        assertNeverUpdatedField(SandboxInstanceEntity.class, "providerSessionPayload");
        assertNeverUpdatedField(SandboxInstanceEntity.class, "providerSessionVersion");
        assertNeverUpdatedField(SandboxInstanceEntity.class, "providerSessionFencingToken");
    }

    @Test
    void aggregateUpdatesCannotOverwriteIndependentlyAdvancedProviderEffect() throws Exception {
        assertNeverUpdatedField(SandboxOperationEntity.class, "providerEffectPhase");
        assertNeverUpdatedField(SandboxOperationEntity.class, "providerEffectReferenceDigest");
        assertNeverUpdatedField(SandboxOperationEntity.class, "providerEffectVersion");
    }

    @Test
    void operationResultInsertIsIdempotentByOperation() throws Exception {
        Method insertIfAbsent = SandboxOperationResultMapper.class.getMethod(
                "insertIfAbsent",
                SandboxOperationResultEntity.class);
        Insert insert = insertIfAbsent.getAnnotation(Insert.class);

        assertThat(insert).isNotNull();
        assertThat(String.join("\n", insert.value()))
                .contains("on conflict (tenant_id, source_app_id, operation_id) do nothing");
    }

    @Test
    void inboxAttemptsAtomicInsertBeforeDuplicateLookup() {
        SandboxProviderInboxMapper mapper = mock(SandboxProviderInboxMapper.class);
        when(mapper.insertIgnore(any(SandboxProviderInboxEntity.class))).thenReturn(1);
        MybatisSandboxProviderInboxRepository repository = new MybatisSandboxProviderInboxRepository(mapper);

        SandboxProviderEventAcceptance acceptance = repository.bindOrLoad(
                SCOPE,
                "fake-sandbox",
                digest('a'),
                7001L,
                digest('b'),
                1L,
                "provider-event-1",
                digest('c'),
                9001L,
                3L,
                NOW
        );

        assertThat(acceptance.status()).isEqualTo(Status.ACCEPTED);
        InOrder inOrder = inOrder(mapper);
        inOrder.verify(mapper).insertIgnore(any(SandboxProviderInboxEntity.class));
        inOrder.verifyNoMoreInteractions();
    }

    @Test
    void inboxDuplicateInsertLoadsExistingSlotForReplayDecision() {
        SandboxProviderInboxMapper mapper = mock(SandboxProviderInboxMapper.class);
        when(mapper.insertIgnore(any(SandboxProviderInboxEntity.class))).thenReturn(0);
        SandboxProviderInboxEntity existing = new SandboxProviderInboxEntity();
        existing.capabilityNonceDigest = digest('b');
        existing.sequenceNo = 1L;
        existing.providerEventId = "provider-event-1";
        existing.canonicalEventDigest = digest('c');
        existing.operationId = 9001L;
        existing.fencingToken = 3L;
        when(mapper.selectOne(any())).thenReturn(existing);
        MybatisSandboxProviderInboxRepository repository = new MybatisSandboxProviderInboxRepository(mapper);

        SandboxProviderEventAcceptance acceptance = repository.bindOrLoad(
                SCOPE,
                "fake-sandbox",
                digest('a'),
                7001L,
                digest('b'),
                1L,
                "provider-event-1",
                digest('c'),
                9001L,
                3L,
                NOW
        );

        assertThat(acceptance.status()).isEqualTo(Status.DUPLICATE);
        verify(mapper).insertIgnore(any(SandboxProviderInboxEntity.class));
        verify(mapper).selectOne(any());
    }

    @Test
    void inboxInsertIgnoresUniqueConflictsWithoutAbortingPostgresTransactions() throws Exception {
        Method insertIgnore = SandboxProviderInboxMapper.class.getMethod("insertIgnore", SandboxProviderInboxEntity.class);
        Insert insert = insertIgnore.getAnnotation(Insert.class);

        assertThat(insert).isNotNull();
        assertThat(String.join("\n", insert.value())).contains("on conflict do nothing");
    }

    private static SandboxInstance requestedInstance() {
        return SandboxInstance.requested(
                7001L,
                SCOPE,
                "template-code",
                1,
                digest('a'),
                "profile-code",
                1,
                digest('b'),
                "fake-sandbox",
                "v1",
                digest('c'),
                EXPIRES_AT,
                NOW
        );
    }

    private static SandboxProcess process() {
        return new SandboxProcess(
                8001L,
                SCOPE,
                7001L,
                9001L,
                digest('a'),
                SandboxProcessStatus.RUNNING,
                NOW
        );
    }

    private static SandboxOperation operation() {
        SandboxOperation operation = SandboxOperation.pending(
                9001L,
                SCOPE,
                7001L,
                SandboxOperationType.PROCESS_START,
                digest('d'),
                "idem-9001",
                NOW
        );
        operation.markInFlight(NOW.plusSeconds(1), operation.fencingToken());
        return operation;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static SandboxInstanceEntity capturedInstanceUpdate(SandboxInstanceMapper mapper) {
        ArgumentCaptor<SandboxInstanceEntity> entityCaptor = ArgumentCaptor.forClass(SandboxInstanceEntity.class);
        verify(mapper).update(entityCaptor.capture(), any());
        return entityCaptor.getValue();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static SandboxProcessEntity capturedProcessUpdate(SandboxProcessMapper mapper) {
        ArgumentCaptor<SandboxProcessEntity> entityCaptor = ArgumentCaptor.forClass(SandboxProcessEntity.class);
        verify(mapper).update(entityCaptor.capture(), any());
        return entityCaptor.getValue();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static SandboxOperationEntity capturedOperationUpdate(SandboxOperationMapper mapper) {
        ArgumentCaptor<SandboxOperationEntity> entityCaptor = ArgumentCaptor.forClass(SandboxOperationEntity.class);
        verify(mapper).update(entityCaptor.capture(), any());
        return entityCaptor.getValue();
    }

    private static void assertJsonbField(Class<?> entityType, String fieldName) throws Exception {
        TableName tableName = entityType.getAnnotation(TableName.class);
        assertThat(tableName)
                .as("%s must declare @TableName", entityType.getSimpleName())
                .isNotNull();
        assertThat(tableName.autoResultMap())
                .as("%s must enable auto result mapping for JSONB handlers", entityType.getSimpleName())
                .isTrue();
        Field field = entityType.getDeclaredField(fieldName);
        TableField tableField = field.getAnnotation(TableField.class);
        assertThat(tableField)
                .as("%s.%s must declare @TableField", entityType.getSimpleName(), fieldName)
                .isNotNull();
        assertThat(tableField.typeHandler()).isEqualTo(JsonbStringTypeHandler.class);
    }

    private static void assertNeverUpdatedField(Class<?> entityType, String fieldName) throws Exception {
        Field field = entityType.getDeclaredField(fieldName);
        TableField tableField = field.getAnnotation(TableField.class);
        assertThat(tableField)
                .as("%s.%s must declare @TableField", entityType.getSimpleName(), fieldName)
                .isNotNull();
        assertThat(tableField.updateStrategy()).isEqualTo(FieldStrategy.NEVER);
    }

    private static String digest(char character) {
        return "sha256:" + String.valueOf(character).repeat(64);
    }
}
