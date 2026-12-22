package io.saasforge.workflow.adapter.persistence.mybatis.graph;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.runtime.WorkflowApprovalDecision;
import io.saasforge.workflow.core.runtime.WorkflowApprovalPolicy;
import io.saasforge.workflow.core.runtime.WorkflowApprovalTask;
import io.saasforge.workflow.core.runtime.WorkflowApprovalTaskStatus;
import io.saasforge.workflow.core.runtime.WorkflowBranchSnapshot;
import io.saasforge.workflow.core.runtime.WorkflowJoinArrival;
import io.saasforge.workflow.core.runtime.WorkflowJoinSnapshot;
import io.saasforge.workflow.core.runtime.WorkflowNodeAttempt;
import io.saasforge.workflow.core.runtime.WorkflowNodeAttemptStatus;
import io.saasforge.workflow.core.runtime.WorkflowNodeRun;
import io.saasforge.workflow.core.runtime.WorkflowNodeRunStatus;
import io.saasforge.workflow.core.runtime.WorkflowToken;
import io.saasforge.workflow.core.signal.WorkflowSignalSubscription;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MybatisWorkflowGraphRunRepositoryTest {

    @Test
    void findsReadyNodeRunsByTenantAndInstance() {
        WorkflowNodeRunMapper nodeRunMapper = mock(WorkflowNodeRunMapper.class);
        WorkflowNodeAttemptMapper attemptMapper = mock(WorkflowNodeAttemptMapper.class);
        WorkflowTokenMapper tokenMapper = mock(WorkflowTokenMapper.class);
        WorkflowRunEventMapper eventMapper = mock(WorkflowRunEventMapper.class);
        WorkflowNodeRunEntity entity = nodeRunEntity(9001L, "profile", "READY");
        when(nodeRunMapper.selectList(any())).thenReturn(List.of(entity));
        MybatisWorkflowGraphRunRepository repository = repository(
                nodeRunMapper,
                attemptMapper,
                tokenMapper,
                eventMapper
        );

        List<WorkflowNodeRun> ready = repository.findReadyNodeRuns(2L, 8001L);

        assertThat(ready).extracting(WorkflowNodeRun::nodeKey).containsExactly("profile");
        verify(nodeRunMapper).selectList(any());
    }

    @Test
    void insertsRuntimeFactsThroughMappers() {
        WorkflowNodeRunMapper nodeRunMapper = mock(WorkflowNodeRunMapper.class);
        WorkflowNodeAttemptMapper attemptMapper = mock(WorkflowNodeAttemptMapper.class);
        WorkflowTokenMapper tokenMapper = mock(WorkflowTokenMapper.class);
        MybatisWorkflowGraphRunRepository repository = repository(
                nodeRunMapper,
                attemptMapper,
                tokenMapper,
                mock(WorkflowRunEventMapper.class)
        );

        repository.insertNodeRun(nodeRun());
        repository.insertAttempt(attempt());
        repository.insertToken(token());

        ArgumentCaptor<WorkflowNodeRunEntity> nodeRunCaptor = ArgumentCaptor.forClass(WorkflowNodeRunEntity.class);
        ArgumentCaptor<WorkflowNodeAttemptEntity> attemptCaptor = ArgumentCaptor.forClass(WorkflowNodeAttemptEntity.class);
        ArgumentCaptor<WorkflowTokenEntity> tokenCaptor = ArgumentCaptor.forClass(WorkflowTokenEntity.class);
        verify(nodeRunMapper).insert(nodeRunCaptor.capture());
        verify(attemptMapper).insert(attemptCaptor.capture());
        verify(tokenMapper).insert(tokenCaptor.capture());
        assertThat(nodeRunCaptor.getValue().getStatus()).isEqualTo("READY");
        assertThat(nodeRunCaptor.getValue().getIterationPath()).isEqualTo("outer_loop/1/inner_loop/2");
        assertThat(nodeRunCaptor.getValue().getInputRefsPayload()).contains("company:1001");
        assertThat(nodeRunCaptor.getValue().getDraftPayload()).contains("drafted");
        assertThat(attemptCaptor.getValue().getStatus()).isEqualTo("QUEUED");
        assertThat(tokenCaptor.getValue().getIterationPath()).isEqualTo("outer_loop/1");
        assertThat(tokenCaptor.getValue().getPayloadRefs()).contains("json:1");
    }

    @Test
    void finishesPendingTokenWithTenantAndInstanceCompareAndSet() {
        WorkflowTokenMapper tokenMapper = mock(WorkflowTokenMapper.class);
        MybatisWorkflowGraphRunRepository repository = repository(mock(WorkflowNodeRunMapper.class),
                mock(WorkflowNodeAttemptMapper.class), tokenMapper, mock(WorkflowRunEventMapper.class));
        WorkflowToken original = token();
        WorkflowToken token = new WorkflowToken(original.id(), original.tenantId(), original.workflowInstanceId(), original.tokenKey(),
                original.sourceNodeRunId(), original.sourceNodeKey(), original.sourcePort(), original.targetNodeKey(),
                original.branchGroupKey(), original.joinEpoch(), original.iterationNo(), original.iterationPath(), "CONSUMED",
                original.payloadRefs(), original.createdAt(), original.createdAt().plusSeconds(1));
        when(tokenMapper.finishPending(token.tenantId(), token.workflowInstanceId(), token.id(), token.status(), token.consumedAt()))
                .thenReturn(1, 0);

        repository.updateToken(token);
        assertThatThrownBy(() -> repository.updateToken(token)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Pending workflow token is no longer available");
    }

    @Test
    void appendsRunEventAfterComputingNextSequence() {
        WorkflowRunEventMapper eventMapper = mock(WorkflowRunEventMapper.class);
        when(eventMapper.selectMaxSequence(2L, 8001L)).thenReturn(4L);
        MybatisWorkflowGraphRunRepository repository = repository(
                mock(WorkflowNodeRunMapper.class),
                mock(WorkflowNodeAttemptMapper.class),
                mock(WorkflowTokenMapper.class),
                eventMapper
        );

        assertThat(repository.nextEventSequence(2L, 8001L)).isEqualTo(5L);
        repository.appendEvent(
                2L,
                8001L,
                5L,
                "NODE_READY",
                Map.of("nodeKey", "profile"),
                Instant.parse("2026-08-25T10:00:00Z")
        );

        ArgumentCaptor<WorkflowRunEventEntity> eventCaptor = ArgumentCaptor.forClass(WorkflowRunEventEntity.class);
        verify(eventMapper).insert(eventCaptor.capture());
        assertThat(eventCaptor.getValue().getSequence()).isEqualTo(5L);
        assertThat(eventCaptor.getValue().getEventPayload()).contains("profile");
    }

    @Test
    void recordsAndFindsJoinArrivals() {
        WorkflowJoinArrivalMapper joinArrivalMapper = mock(WorkflowJoinArrivalMapper.class);
        when(joinArrivalMapper.selectList(any())).thenReturn(List.of(joinArrivalEntity()));
        WorkflowJoinSnapshotMapper joinSnapshotMapper = mock(WorkflowJoinSnapshotMapper.class);
        when(joinSnapshotMapper.selectByActivationForUpdate(2L, 8001L, "join_reviews:0"))
                .thenReturn(joinSnapshotEntity());
        when(joinSnapshotMapper.selectList(any())).thenReturn(List.of(joinSnapshotEntity()));
        MybatisWorkflowGraphRunRepository repository = repository(
                mock(WorkflowNodeRunMapper.class),
                mock(WorkflowNodeAttemptMapper.class),
                mock(WorkflowTokenMapper.class),
                mock(WorkflowRunEventMapper.class),
                joinArrivalMapper,
                joinSnapshotMapper
        );

        repository.insertJoinSnapshot(joinSnapshot());
        repository.recordJoinArrival(joinArrival());
        List<WorkflowJoinSnapshot> snapshots = repository.findJoinSnapshots(2L, 8001L);
        List<WorkflowJoinArrival> arrivals = repository.findJoinArrivals(2L, 8001L, "join_reviews:0");

        ArgumentCaptor<WorkflowJoinSnapshotEntity> snapshotCaptor =
                ArgumentCaptor.forClass(WorkflowJoinSnapshotEntity.class);
        ArgumentCaptor<WorkflowJoinArrivalEntity> arrivalCaptor =
                ArgumentCaptor.forClass(WorkflowJoinArrivalEntity.class);
        verify(joinSnapshotMapper).insert(snapshotCaptor.capture());
        verify(joinArrivalMapper).insert(arrivalCaptor.capture());
        verify(joinSnapshotMapper).selectList(any());
        verify(joinArrivalMapper).selectList(any());
        assertThat(snapshotCaptor.getValue().getExpectedEdgeKeysPayload()).contains("legal_to_join");
        assertThat(repository.findJoinSnapshotForUpdate(2L, 8001L, "join_reviews:0")).contains(joinSnapshot());
        assertThat(snapshots).containsExactly(joinSnapshot());
        assertThat(arrivalCaptor.getValue().getEdgeKey()).isEqualTo("legal_to_join");
        assertThat(arrivalCaptor.getValue().getPayloadRefs()).contains("approved");
        assertThat(arrivals).extracting(WorkflowJoinArrival::edgeKey).containsExactly("legal_to_join");
    }

    @Test
    void recordsAndFindsBranchSnapshots() {
        WorkflowBranchSnapshotMapper branchSnapshotMapper = mock(WorkflowBranchSnapshotMapper.class);
        when(branchSnapshotMapper.selectList(any())).thenReturn(List.of(branchSnapshotEntity()));
        MybatisWorkflowGraphRunRepository repository = repository(
                mock(WorkflowNodeRunMapper.class),
                mock(WorkflowNodeAttemptMapper.class),
                mock(WorkflowTokenMapper.class),
                mock(WorkflowRunEventMapper.class),
                mock(WorkflowJoinArrivalMapper.class),
                mock(WorkflowJoinSnapshotMapper.class),
                mock(WorkflowSignalSubscriptionMapper.class),
                mock(WorkflowApprovalTaskMapper.class),
                mock(WorkflowApprovalDecisionMapper.class),
                branchSnapshotMapper
        );

        repository.insertBranchSnapshot(branchSnapshot());
        List<WorkflowBranchSnapshot> snapshots = repository.findBranchSnapshots(2L, 8001L);

        ArgumentCaptor<WorkflowBranchSnapshotEntity> snapshotCaptor =
                ArgumentCaptor.forClass(WorkflowBranchSnapshotEntity.class);
        verify(branchSnapshotMapper).insert(snapshotCaptor.capture());
        verify(branchSnapshotMapper).selectList(any());
        assertThat(snapshotCaptor.getValue().getBranchActivationKey()).isEqualTo("route_review:0");
        assertThat(snapshotCaptor.getValue().getSelectedEdgeKeysPayload()).contains("route_to_legal");
        assertThat(snapshotCaptor.getValue().getSelectedTargetNodeKeysPayload()).contains("legal_review");
        assertThat(snapshots).containsExactly(branchSnapshot());
    }

    @Test
    void recordsAndFindsApprovalTasksAndDecisions() {
        WorkflowApprovalTaskMapper approvalTaskMapper = mock(WorkflowApprovalTaskMapper.class);
        WorkflowApprovalDecisionMapper approvalDecisionMapper = mock(WorkflowApprovalDecisionMapper.class);
        when(approvalTaskMapper.selectByNodeRunForUpdate(2L, 9001L)).thenReturn(approvalTaskEntity());
        when(approvalTaskMapper.selectList(any())).thenReturn(List.of(approvalTaskEntity()));
        when(approvalDecisionMapper.selectByActor(2L, 5001L, "SYS_USER", "1001"))
                .thenReturn(approvalDecisionEntity());
        when(approvalDecisionMapper.selectList(any())).thenReturn(List.of(approvalDecisionEntity()));
        MybatisWorkflowGraphRunRepository repository = repository(
                mock(WorkflowNodeRunMapper.class),
                mock(WorkflowNodeAttemptMapper.class),
                mock(WorkflowTokenMapper.class),
                mock(WorkflowRunEventMapper.class),
                mock(WorkflowJoinArrivalMapper.class),
                mock(WorkflowJoinSnapshotMapper.class),
                mock(WorkflowSignalSubscriptionMapper.class),
                approvalTaskMapper,
                approvalDecisionMapper
        );

        repository.insertApprovalTask(approvalTask());
        repository.updateApprovalTask(approvalTask().complete(Instant.parse("2026-08-25T10:05:00Z")));
        repository.insertApprovalDecision(approvalDecision());
        List<WorkflowApprovalTask> tasks = repository.findApprovalTasks(2L, 8001L);
        List<WorkflowApprovalDecision> decisions = repository.findApprovalDecisions(2L, 5001L);

        ArgumentCaptor<WorkflowApprovalTaskEntity> taskCaptor =
                ArgumentCaptor.forClass(WorkflowApprovalTaskEntity.class);
        ArgumentCaptor<WorkflowApprovalTaskEntity> taskUpdateCaptor =
                ArgumentCaptor.forClass(WorkflowApprovalTaskEntity.class);
        ArgumentCaptor<WorkflowApprovalDecisionEntity> decisionCaptor =
                ArgumentCaptor.forClass(WorkflowApprovalDecisionEntity.class);
        verify(approvalTaskMapper).insert(taskCaptor.capture());
        verify(approvalTaskMapper).updateById(taskUpdateCaptor.capture());
        verify(approvalDecisionMapper).insert(decisionCaptor.capture());
        assertThat(repository.findApprovalTaskForUpdate(2L, 9001L)).contains(approvalTask());
        assertThat(repository.findApprovalDecisionByActor(2L, 5001L, "SYS_USER", "1001"))
                .contains(approvalDecision());
        assertThat(tasks).containsExactly(approvalTask());
        assertThat(decisions).containsExactly(approvalDecision());
        assertThat(taskCaptor.getValue().getPolicyMode()).isEqualTo("ALL_APPROVE");
        assertThat(taskCaptor.getValue().getCandidateKeysPayload()).contains("SYS_USER:1001");
        assertThat(taskUpdateCaptor.getValue().getStatus()).isEqualTo("COMPLETED");
        assertThat(decisionCaptor.getValue().getDeciderId()).isEqualTo("1001");
        assertThat(decisionCaptor.getValue().getOutputRefsPayload()).contains("APPROVE");
    }

    @Test
    void findsDueApprovalTasksByTenantRunDeadlineAndStatus() {
        WorkflowApprovalTaskMapper approvalTaskMapper = mock(WorkflowApprovalTaskMapper.class);
        Instant now = Instant.parse("2026-08-25T11:00:01Z");
        when(approvalTaskMapper.selectDueApprovalTasks(2L, 8001L, now, 10))
                .thenReturn(List.of(approvalTaskEntity()));
        MybatisWorkflowGraphRunRepository repository = repository(
                mock(WorkflowNodeRunMapper.class),
                mock(WorkflowNodeAttemptMapper.class),
                mock(WorkflowTokenMapper.class),
                mock(WorkflowRunEventMapper.class),
                mock(WorkflowJoinArrivalMapper.class),
                mock(WorkflowJoinSnapshotMapper.class),
                mock(WorkflowSignalSubscriptionMapper.class),
                approvalTaskMapper,
                mock(WorkflowApprovalDecisionMapper.class)
        );

        List<WorkflowApprovalTask> tasks = repository.findDueApprovalTasks(2L, 8001L, now, 10);

        verify(approvalTaskMapper).selectDueApprovalTasks(2L, 8001L, now, 10);
        assertThat(tasks).containsExactly(approvalTask());
    }

    @Test
    void findsAttemptsTokensAndSignalSubscriptionsByTenantAndInstance() {
        WorkflowNodeAttemptMapper attemptMapper = mock(WorkflowNodeAttemptMapper.class);
        WorkflowTokenMapper tokenMapper = mock(WorkflowTokenMapper.class);
        WorkflowSignalSubscriptionMapper signalSubscriptionMapper = mock(WorkflowSignalSubscriptionMapper.class);
        when(attemptMapper.selectList(any())).thenReturn(List.of(attemptEntity()));
        when(tokenMapper.selectList(any())).thenReturn(List.of(tokenEntity()));
        when(signalSubscriptionMapper.selectList(any())).thenReturn(List.of(signalSubscriptionEntity()));
        MybatisWorkflowGraphRunRepository repository = repository(
                mock(WorkflowNodeRunMapper.class),
                attemptMapper,
                tokenMapper,
                mock(WorkflowRunEventMapper.class),
                mock(WorkflowJoinArrivalMapper.class),
                mock(WorkflowJoinSnapshotMapper.class),
                signalSubscriptionMapper
        );

        List<WorkflowNodeAttempt> attempts = repository.findAttempts(2L, 8001L);
        List<WorkflowToken> tokens = repository.findTokens(2L, 8001L);
        List<WorkflowSignalSubscription> subscriptions = repository.findSignalSubscriptions(2L, 8001L);

        verify(attemptMapper).selectList(any());
        verify(tokenMapper).selectList(any());
        verify(signalSubscriptionMapper).selectList(any());
        assertThat(attempts).extracting(WorkflowNodeAttempt::id).containsExactly(7001L);
        assertThat(tokens).extracting(WorkflowToken::tokenKey).containsExactly("token:start:profile");
        assertThat(tokens).extracting(WorkflowToken::iterationPath).containsExactly("outer_loop/1");
        assertThat(subscriptions).extracting(WorkflowSignalSubscription::signalType).containsExactly("payment.confirmed");
    }

    private MybatisWorkflowGraphRunRepository repository(
            WorkflowNodeRunMapper nodeRunMapper,
            WorkflowNodeAttemptMapper attemptMapper,
            WorkflowTokenMapper tokenMapper,
            WorkflowRunEventMapper eventMapper
    ) {
        return repository(
                nodeRunMapper,
                attemptMapper,
                tokenMapper,
                eventMapper,
                mock(WorkflowJoinArrivalMapper.class)
        );
    }

    private MybatisWorkflowGraphRunRepository repository(
            WorkflowNodeRunMapper nodeRunMapper,
            WorkflowNodeAttemptMapper attemptMapper,
            WorkflowTokenMapper tokenMapper,
            WorkflowRunEventMapper eventMapper,
            WorkflowJoinArrivalMapper joinArrivalMapper
    ) {
        return repository(
                nodeRunMapper,
                attemptMapper,
                tokenMapper,
                eventMapper,
                joinArrivalMapper,
                mock(WorkflowJoinSnapshotMapper.class),
                mock(WorkflowSignalSubscriptionMapper.class)
        );
    }

    private MybatisWorkflowGraphRunRepository repository(
            WorkflowNodeRunMapper nodeRunMapper,
            WorkflowNodeAttemptMapper attemptMapper,
            WorkflowTokenMapper tokenMapper,
            WorkflowRunEventMapper eventMapper,
            WorkflowJoinArrivalMapper joinArrivalMapper,
            WorkflowJoinSnapshotMapper joinSnapshotMapper
    ) {
        return repository(
                nodeRunMapper,
                attemptMapper,
                tokenMapper,
                eventMapper,
                joinArrivalMapper,
                joinSnapshotMapper,
                mock(WorkflowSignalSubscriptionMapper.class)
        );
    }

    private MybatisWorkflowGraphRunRepository repository(
            WorkflowNodeRunMapper nodeRunMapper,
            WorkflowNodeAttemptMapper attemptMapper,
            WorkflowTokenMapper tokenMapper,
            WorkflowRunEventMapper eventMapper,
            WorkflowJoinArrivalMapper joinArrivalMapper,
            WorkflowJoinSnapshotMapper joinSnapshotMapper,
            WorkflowSignalSubscriptionMapper signalSubscriptionMapper
    ) {
        return repository(
                nodeRunMapper,
                attemptMapper,
                tokenMapper,
                eventMapper,
                joinArrivalMapper,
                joinSnapshotMapper,
                signalSubscriptionMapper,
                mock(WorkflowApprovalTaskMapper.class),
                mock(WorkflowApprovalDecisionMapper.class)
        );
    }

    private MybatisWorkflowGraphRunRepository repository(
            WorkflowNodeRunMapper nodeRunMapper,
            WorkflowNodeAttemptMapper attemptMapper,
            WorkflowTokenMapper tokenMapper,
            WorkflowRunEventMapper eventMapper,
            WorkflowJoinArrivalMapper joinArrivalMapper,
            WorkflowJoinSnapshotMapper joinSnapshotMapper,
            WorkflowSignalSubscriptionMapper signalSubscriptionMapper,
            WorkflowApprovalTaskMapper approvalTaskMapper,
            WorkflowApprovalDecisionMapper approvalDecisionMapper
    ) {
        return repository(
                nodeRunMapper,
                attemptMapper,
                tokenMapper,
                eventMapper,
                joinArrivalMapper,
                joinSnapshotMapper,
                signalSubscriptionMapper,
                approvalTaskMapper,
                approvalDecisionMapper,
                mock(WorkflowBranchSnapshotMapper.class)
        );
    }

    private MybatisWorkflowGraphRunRepository repository(
            WorkflowNodeRunMapper nodeRunMapper,
            WorkflowNodeAttemptMapper attemptMapper,
            WorkflowTokenMapper tokenMapper,
            WorkflowRunEventMapper eventMapper,
            WorkflowJoinArrivalMapper joinArrivalMapper,
            WorkflowJoinSnapshotMapper joinSnapshotMapper,
            WorkflowSignalSubscriptionMapper signalSubscriptionMapper,
            WorkflowApprovalTaskMapper approvalTaskMapper,
            WorkflowApprovalDecisionMapper approvalDecisionMapper,
            WorkflowBranchSnapshotMapper branchSnapshotMapper
    ) {
        return new MybatisWorkflowGraphRunRepository(
                nodeRunMapper,
                attemptMapper,
                tokenMapper,
                eventMapper,
                joinArrivalMapper,
                joinSnapshotMapper,
                mock(WorkflowSignalInboxMapper.class),
                signalSubscriptionMapper,
                approvalTaskMapper,
                approvalDecisionMapper,
                branchSnapshotMapper,
                new WorkflowGraphRunEntityConverter(new tools.jackson.databind.json.JsonMapper())
        );
    }

    private WorkflowNodeRunEntity nodeRunEntity(Long nodeRunId, String nodeKey, String status) {
        WorkflowNodeRunEntity entity = new WorkflowNodeRunEntity();
        entity.setId(nodeRunId);
        entity.setTenantId(2L);
        entity.setWorkflowInstanceId(8001L);
        entity.setNodeKey(nodeKey);
        entity.setNodeType("FORM");
        entity.setActivationKey("release:" + nodeKey + ":0");
        entity.setIterationNo(0);
        entity.setIterationPath("outer_loop/1/inner_loop/2");
        entity.setStatus(status);
        entity.setInputRefsPayload("{\"company\":\"company:1001\"}");
        entity.setOutputRefsPayload("{}");
        entity.setSelectedPortsPayload("[]");
        entity.setErrorPayload("{}");
        entity.setDraftPayload("{\"companyName\":\"drafted\"}");
        entity.setDraftClientRevision("12");
        entity.setDraftSavedByType("SYS_USER");
        entity.setDraftSavedById("1001");
        entity.setDraftSavedAt(Instant.parse("2026-08-25T10:00:01Z"));
        entity.setReadyAt(Instant.parse("2026-08-25T10:00:00Z"));
        entity.setCreatedAt(Instant.parse("2026-08-25T09:59:00Z"));
        entity.setUpdatedAt(Instant.parse("2026-08-25T09:59:00Z"));
        entity.setVersionNo(0);
        return entity;
    }

    private WorkflowNodeRun nodeRun() {
        return new WorkflowNodeRun(
                9001L,
                2L,
                8001L,
                "profile",
                WorkflowNodeType.FORM,
                "release:profile:0",
                0,
                "outer_loop/1/inner_loop/2",
                null,
                null,
                WorkflowNodeRunStatus.READY,
                Map.of("company", "company:1001"),
                Map.of(),
                List.of(),
                Map.of(),
                Map.of("companyName", "drafted"),
                "12",
                "SYS_USER",
                "1001",
                Instant.parse("2026-08-25T10:00:01Z"),
                null,
                Instant.parse("2026-08-25T10:00:00Z"),
                null,
                null,
                Instant.parse("2026-08-25T09:59:00Z"),
                Instant.parse("2026-08-25T09:59:00Z"),
                0
        );
    }

    private WorkflowNodeAttempt attempt() {
        return new WorkflowNodeAttempt(7001L,
                2L,
                8001L,
                9001L,
                1,
                WorkflowNodeAttemptStatus.QUEUED,
                "AGENT",
                "agent:1001",
                "digest",
                "attempt-key",
                null,
                null,
                null,
                null,
                null,
                null,
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                Instant.parse("2026-08-25T09:59:00Z"),
                Instant.parse("2026-08-25T09:59:00Z"),
                0);
    }

    private WorkflowNodeAttemptEntity attemptEntity() {
        WorkflowNodeAttemptEntity entity = new WorkflowNodeAttemptEntity();
        entity.setId(7001L);
        entity.setTenantId(2L);
        entity.setWorkflowInstanceId(8001L);
        entity.setNodeRunId(9001L);
        entity.setAttemptNo(1);
        entity.setStatus("QUEUED");
        entity.setExecutorType("AGENT");
        entity.setExecutorRef("agent:1001");
        entity.setInputDigest("digest");
        entity.setIdempotencyKey("attempt-key");
        entity.setReceiptPayload("{}");
        entity.setResultPayload("{}");
        entity.setUsagePayload("{}");
        entity.setErrorPayload("{}");
        entity.setCreatedAt(Instant.parse("2026-08-25T09:59:00Z"));
        entity.setUpdatedAt(Instant.parse("2026-08-25T09:59:00Z"));
        entity.setVersionNo(0);
        return entity;
    }

    private WorkflowApprovalTask approvalTask() {
        return new WorkflowApprovalTask(
                5001L,
                2L,
                8001L,
                9001L,
                7001L,
                WorkflowApprovalTaskStatus.ACTIVE,
                WorkflowApprovalPolicy.Mode.ALL_APPROVE,
                2,
                List.of("SYS_USER:1001", "SYS_USER:1002"),
                Map.of("mode", "ALL_APPROVE"),
                Map.of("candidates", List.of("SYS_USER:1001", "SYS_USER:1002")),
                Map.of("ports", List.of("approve", "reject")),
                Instant.parse("2026-08-25T11:00:00Z"),
                Instant.parse("2026-08-25T10:00:00Z"),
                null,
                Instant.parse("2026-08-25T10:00:00Z"),
                0
        );
    }

    private WorkflowApprovalTaskEntity approvalTaskEntity() {
        WorkflowApprovalTaskEntity entity = new WorkflowApprovalTaskEntity();
        entity.setId(5001L);
        entity.setTenantId(2L);
        entity.setWorkflowInstanceId(8001L);
        entity.setNodeRunId(9001L);
        entity.setAttemptId(7001L);
        entity.setStatus("ACTIVE");
        entity.setPolicyMode("ALL_APPROVE");
        entity.setRequiredApprovals(2);
        entity.setCandidateKeysPayload("[\"SYS_USER:1001\",\"SYS_USER:1002\"]");
        entity.setPolicyPayload("{\"mode\":\"ALL_APPROVE\"}");
        entity.setAssigneePolicyPayload("{\"candidates\":[\"SYS_USER:1001\",\"SYS_USER:1002\"]}");
        entity.setDecisionSchemaPayload("{\"ports\":[\"approve\",\"reject\"]}");
        entity.setDeadlineAt(Instant.parse("2026-08-25T11:00:00Z"));
        entity.setCreatedAt(Instant.parse("2026-08-25T10:00:00Z"));
        entity.setUpdatedAt(Instant.parse("2026-08-25T10:00:00Z"));
        entity.setVersionNo(0);
        return entity;
    }

    private WorkflowApprovalDecision approvalDecision() {
        return new WorkflowApprovalDecision(
                5101L,
                2L,
                8001L,
                5001L,
                9001L,
                7001L,
                "SYS_USER",
                "1001",
                "APPROVE",
                Map.of("decision", "APPROVE"),
                List.of("approve"),
                Instant.parse("2026-08-25T10:01:00Z"),
                Instant.parse("2026-08-25T10:01:00Z")
        );
    }

    private WorkflowApprovalDecisionEntity approvalDecisionEntity() {
        WorkflowApprovalDecisionEntity entity = new WorkflowApprovalDecisionEntity();
        entity.setId(5101L);
        entity.setTenantId(2L);
        entity.setWorkflowInstanceId(8001L);
        entity.setApprovalTaskId(5001L);
        entity.setNodeRunId(9001L);
        entity.setAttemptId(7001L);
        entity.setDeciderType("SYS_USER");
        entity.setDeciderId("1001");
        entity.setDecision("APPROVE");
        entity.setOutputRefsPayload("{\"decision\":\"APPROVE\"}");
        entity.setSelectedPortsPayload("[\"approve\"]");
        entity.setDecidedAt(Instant.parse("2026-08-25T10:01:00Z"));
        entity.setCreatedAt(Instant.parse("2026-08-25T10:01:00Z"));
        return entity;
    }

    private WorkflowToken token() {
        return new WorkflowToken(
                6001L,
                2L,
                8001L,
                "token:start:profile",
                9001L,
                "start",
                "ok",
                "profile",
                null,
                null,
                0,
                "outer_loop/1",
                "AVAILABLE",
                Map.of("payload", "json:1"),
                Instant.parse("2026-08-25T09:59:00Z"),
                null
        );
    }

    private WorkflowTokenEntity tokenEntity() {
        WorkflowTokenEntity entity = new WorkflowTokenEntity();
        entity.setId(6001L);
        entity.setTenantId(2L);
        entity.setWorkflowInstanceId(8001L);
        entity.setTokenKey("token:start:profile");
        entity.setSourceNodeRunId(9001L);
        entity.setSourceNodeKey("start");
        entity.setSourcePort("ok");
        entity.setTargetNodeKey("profile");
        entity.setIterationNo(0);
        entity.setIterationPath("outer_loop/1");
        entity.setStatus("AVAILABLE");
        entity.setPayloadRefs("{\"payload\":\"json:1\"}");
        entity.setCreatedAt(Instant.parse("2026-08-25T09:59:00Z"));
        return entity;
    }

    private WorkflowSignalSubscriptionEntity signalSubscriptionEntity() {
        WorkflowSignalSubscriptionEntity entity = new WorkflowSignalSubscriptionEntity();
        entity.setId(80001L);
        entity.setSourceAppId(1L);
        entity.setTenantId(2L);
        entity.setWorkflowInstanceId(8001L);
        entity.setNodeRunId(9001L);
        entity.setSignalType("payment.confirmed");
        entity.setCorrelationKey("PAY-1001");
        entity.setSuccessPort("ok");
        entity.setStatus("WAITING");
        entity.setCreatedAt(Instant.parse("2026-08-25T09:59:00Z"));
        entity.setUpdatedAt(Instant.parse("2026-08-25T09:59:00Z"));
        entity.setVersionNo(0);
        return entity;
    }

    private WorkflowJoinArrival joinArrival() {
        return new WorkflowJoinArrival(
                5001L,
                2L,
                8001L,
                "join_reviews",
                "join_reviews:0",
                "legal_to_join",
                9001L,
                "legal_review",
                "ok",
                "token:9001:legal_to_join:ok:join_reviews:0",
                Map.of("legal", "approved"),
                Instant.parse("2026-08-25T10:01:00Z")
        );
    }

    private WorkflowJoinSnapshot joinSnapshot() {
        return new WorkflowJoinSnapshot(
                5201L,
                2L,
                8001L,
                "join_reviews",
                "join_reviews:0",
                "ANY",
                1,
                List.of("finance_to_join", "legal_to_join"),
                Instant.parse("2026-08-25T10:00:00Z")
        );
    }

    private WorkflowJoinSnapshotEntity joinSnapshotEntity() {
        WorkflowJoinSnapshotEntity entity = new WorkflowJoinSnapshotEntity();
        entity.setId(5201L);
        entity.setTenantId(2L);
        entity.setWorkflowInstanceId(8001L);
        entity.setJoinNodeKey("join_reviews");
        entity.setJoinActivationKey("join_reviews:0");
        entity.setJoinMode("ANY");
        entity.setRequiredArrivals(1);
        entity.setExpectedEdgeKeysPayload("[\"finance_to_join\",\"legal_to_join\"]");
        entity.setFrozenAt(Instant.parse("2026-08-25T10:00:00Z"));
        return entity;
    }

    private WorkflowJoinArrivalEntity joinArrivalEntity() {
        WorkflowJoinArrivalEntity entity = new WorkflowJoinArrivalEntity();
        entity.setId(5001L);
        entity.setTenantId(2L);
        entity.setWorkflowInstanceId(8001L);
        entity.setJoinNodeKey("join_reviews");
        entity.setJoinActivationKey("join_reviews:0");
        entity.setEdgeKey("legal_to_join");
        entity.setSourceNodeRunId(9001L);
        entity.setSourceNodeKey("legal_review");
        entity.setSourcePort("ok");
        entity.setTokenKey("token:9001:legal_to_join:ok:join_reviews:0");
        entity.setPayloadRefs("{\"legal\":\"approved\"}");
        entity.setArrivedAt(Instant.parse("2026-08-25T10:01:00Z"));
        return entity;
    }

    private WorkflowBranchSnapshot branchSnapshot() {
        return new WorkflowBranchSnapshot(
                5401L,
                2L,
                8001L,
                "route_review:0",
                9101L,
                "route_review",
                List.of("route_to_legal"),
                List.of("legal_review"),
                Instant.parse("2026-08-25T10:00:00Z")
        );
    }

    private WorkflowBranchSnapshotEntity branchSnapshotEntity() {
        WorkflowBranchSnapshotEntity entity = new WorkflowBranchSnapshotEntity();
        entity.setId(5401L);
        entity.setTenantId(2L);
        entity.setWorkflowInstanceId(8001L);
        entity.setBranchActivationKey("route_review:0");
        entity.setSourceNodeRunId(9101L);
        entity.setSourceNodeKey("route_review");
        entity.setSelectedEdgeKeysPayload("[\"route_to_legal\"]");
        entity.setSelectedTargetNodeKeysPayload("[\"legal_review\"]");
        entity.setCreatedAt(Instant.parse("2026-08-25T10:00:00Z"));
        return entity;
    }
}
