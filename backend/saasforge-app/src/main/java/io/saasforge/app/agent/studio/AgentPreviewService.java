package io.saasforge.app.agent.studio;


import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.application.AgentRunSubmissionService;
import io.saasforge.agent.application.SubmitAgentRunCommand;
import io.saasforge.agent.application.SubmitAgentRunResult;
import io.saasforge.agent.application.security.AgentRunIdentitySnapshotFactory;
import io.saasforge.agent.application.studio.AgentDraftMaterializationService;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.run.AgentExecutionPurpose;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.metadata.AgentModelProfileCompatibilityPort;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionOperations;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class AgentPreviewService {

    private static final Duration MAX_PREVIEW_RETENTION = Duration.ofHours(24);
    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    private final AgentDraftMaterializationService materialization;
    private final AgentRunSubmissionService submissions;
    private final AgentReleaseRepository releases;
    private final AgentRunIdentitySnapshotFactory identitySnapshots;
    private final Clock clock;
    private final AgentModelProfileCompatibilityPort models;
    private final TransactionOperations transactions;

    public AgentPreviewService(
            AgentDraftMaterializationService materialization,
            AgentRunSubmissionService submissions,
            AgentReleaseRepository releases,
            Clock clock,
            AgentModelProfileCompatibilityPort models,
            TransactionOperations transactions
    ) {
        this.materialization = Objects.requireNonNull(materialization, "materialization must not be null");
        this.submissions = Objects.requireNonNull(submissions, "submissions must not be null");
        this.releases = Objects.requireNonNull(releases, "releases must not be null");
        this.identitySnapshots = new AgentRunIdentitySnapshotFactory();
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.models = Objects.requireNonNull(models);
        this.transactions = Objects.requireNonNull(transactions);
    }

    public Optional<SubmitAgentRunResult> findReceipt(
            SecurityContext context, Long definitionId, Long threadId, String idempotencyKey) {
        return submissions.findPreviewReceipt(context, definitionId, threadId, idempotencyKey);
    }

    public SubmitAgentRunResult preview(
            SecurityContext context,
            Long definitionId,
            long expectedDraftVersionNo,
            Long threadId,
            String idempotencyKey,
            JsonNode content
    ) {
        // Hold materialization's draft lock until the Run receipt is committed.
        return transactions.execute(status ->
                previewInTransaction(context, definitionId, expectedDraftVersionNo, threadId, idempotencyKey, content));
    }

    private SubmitAgentRunResult previewInTransaction(
            SecurityContext context, Long definitionId, long expectedDraftVersionNo,
            Long threadId, String idempotencyKey, JsonNode content) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(content, "content must not be null");
        AgentDraftMaterializationService.MaterializedRelease materialized = materialization.materialize(
                context, definitionId, expectedDraftVersionNo
        );
        AgentRelease release = releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(context.appId(), context.tenantId())),
                materialized.releaseId()
        ).orElseThrow(() -> new IllegalStateException("preview release is missing"));
        models.requireCompatible(context, release.content());
        Instant now = clock.instant();
        AgentRunIdentitySnapshot identity = identitySnapshots.snapshot(context);
        Duration configuredRetention = release.content().retentionPolicy().messageContent();
        Duration retention = configuredRetention.compareTo(MAX_PREVIEW_RETENTION) > 0
                ? MAX_PREVIEW_RETENTION
                : configuredRetention;
        return submissions.submitInteractive(new SubmitAgentRunCommand(
                new AgentRuntimeScope(context.tenantId(), context.appId()),
                threadId,
                definitionId,
                release.id(),
                context.actor().actorType(),
                context.actor().actorId(),
                context.authMethod(),
                context.sessionId(),
                context.appCode(),
                context.appContext().appName(),
                context.appContext().appVersion(),
                context.traceId(),
                Map.of("source", "AGENT_STUDIO_PREVIEW", "draftVersion", expectedDraftVersionNo),
                identity.roleDigest(),
                identity.permissionDigest(),
                identity.dataScopeDigest(),
                identity.orgContextDigest(),
                Objects.requireNonNull(idempotencyKey, "idempotencyKey must not be null"),
                requestHash(definitionId, release.id(), threadId, content),
                content,
                release.content().inputMessageClassification(),
                "Agent Studio preview",
                now.plus(retention),
                now.plusMillis(release.content().maxWallClockMillis()),
                AgentExecutionPurpose.PREVIEW
        ));
    }

    private static String requestHash(Long definitionId, Long releaseId, Long threadId, JsonNode content) {
        ObjectNode root = OBJECT_MAPPER.createObjectNode();
        root.put("purpose", AgentExecutionPurpose.PREVIEW.name());
        root.put("definitionId", definitionId);
        root.put("releaseId", releaseId);
        if (threadId != null) {
            root.put("threadId", threadId);
        }
        root.set("content", content);
        return AgentCanonicalJson.sha256Hex(root);
    }
}
