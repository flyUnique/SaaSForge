package io.saasforge.fileparsing.application.toolflow.query;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.fileparsing.application.security.FileParseHttpUserContexts;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.AuthorizedFlowBody;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowAttemptView;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowDecisionView;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowDependencyView;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowItemView;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowNodeFilter;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowNodeView;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowOwnerQuery;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowPage;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowPageQuery;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowSummary;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.FlowRunSnapshot;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowReadAccess;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowReadRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import io.saasforge.security.SecurityContext;
import java.util.Objects;

/** Read authorization is independent of runtime authority. Summary access never implies permission to fetch a body. */
public final class FileParseFlowQueryService {
    private final FileParseFlowRunRepository runs;
    private final FileParseFlowReadRepository repository;
    private final FileParseFlowReadAccess access;
    private final java.util.function.Supplier<io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver> plans;

    public FileParseFlowQueryService(FileParseFlowRunRepository runs, FileParseFlowReadRepository repository,
            FileParseFlowReadAccess access) {
        this(runs, repository, access, () -> null);
    }
    public FileParseFlowQueryService(FileParseFlowRunRepository runs, FileParseFlowReadRepository repository,
            FileParseFlowReadAccess access, java.util.function.Supplier<io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver> plans) {
        this.plans = Objects.requireNonNull(plans);
        this.runs = Objects.requireNonNull(runs);
        this.repository = Objects.requireNonNull(repository);
        this.access = Objects.requireNonNull(access);
    }

    public FlowPage<FlowSummary> production(SecurityContext context, Long requestId, Long receiptId, FlowPageQuery page) {
        var scope = scope(context);
        FileParseFlowContracts.positiveId(requestId);
        FileParseFlowContracts.positiveId(receiptId);
        authorize(() -> access.production(context, requestId, false));
        return repository.production(scope, requestId, receiptId, Objects.requireNonNull(page));
    }

    public FlowPage<FlowSummary> debug(SecurityContext context, Long runId, Long runCaseId, FlowPageQuery page) {
        var scope = scope(context);
        FileParseFlowContracts.positiveId(runId);
        FileParseFlowContracts.positiveId(runCaseId);
        authorize(() -> access.debug(context, runId, runCaseId, false));
        return repository.debug(scope, runId, runCaseId, Objects.requireNonNull(page));
    }

    public FlowPage<FlowNodeView> pageNodes(SecurityContext context, FlowOwnerQuery owner, FlowPageQuery page) {
        return pageNodes(context, owner, FlowNodeFilter.all(), page);
    }

    public FlowPage<FlowNodeView> pageNodes(SecurityContext context, FlowOwnerQuery owner, FlowNodeFilter filter, FlowPageQuery page) {
        var reference = ref(current(context, owner));
        Objects.requireNonNull(filter);
        if (filter.parentNodeId() != null) {
            requireNode(reference, filter.parentNodeId());
        }
        return repository.pageNodes(reference, filter, Objects.requireNonNull(page));
    }

    public FlowPage<FlowAttemptView> pageAttempts(SecurityContext context, FlowOwnerQuery owner, Long nodeId, FlowPageQuery page) {
        var reference = node(context, owner, nodeId);
        return repository.pageAttempts(reference, nodeId, Objects.requireNonNull(page));
    }

    public FlowPage<FlowDecisionView> pageDecisions(SecurityContext context, FlowOwnerQuery owner, Long nodeId, FlowPageQuery page) {
        var reference = ref(current(context, owner));
        if (nodeId != null) {
            requireNode(reference, nodeId);
        }
        return repository.pageDecisions(reference, nodeId, Objects.requireNonNull(page));
    }

    public FlowPage<FlowItemView> pageItems(SecurityContext context, FlowOwnerQuery owner, Long nodeId, FlowPageQuery page) {
        var reference = node(context, owner, nodeId);
        return repository.pageItems(reference, nodeId, Objects.requireNonNull(page));
    }

    public FlowPage<FlowDependencyView> pageDependencies(SecurityContext context, FlowOwnerQuery owner, Long nodeId, FlowPageQuery page) {
        var reference = ref(current(context, owner));
        if (nodeId != null) {
            requireNode(reference, nodeId);
        }
        return repository.pageDependencies(reference, nodeId, Objects.requireNonNull(page));
    }

    public AuthorizedFlowBody readOutput(SecurityContext context, FlowOwnerQuery owner, Long nodeId) {
        var run = current(context, owner);
        var reference = ref(run);
        requireNode(reference, nodeId);
        authorize(() -> access.output(context, run, nodeId));
        return AuthorizedFlowBody.json(repository.output(reference, nodeId).orElseThrow(FileParseFlowQueryService::missing));
    }

    public FileParseFlowViews.FlowStructure structure(SecurityContext context, FlowOwnerQuery owner) {
        var run = current(context, owner);
        var resolver = plans.get();
        if (resolver == null) throw new ApplicationException(ErrorType.CONFLICT, "FILE_PARSE_FLOW_PLAN_UNAVAILABLE", "FILE_PARSE_FLOW_PLAN_UNAVAILABLE");
        var plan = resolver.resolve(run).plan();
        if (!run.planDigest().equals(plan.digest())) throw new ApplicationException(ErrorType.CONFLICT, "FILE_PARSE_FLOW_PLAN_DRIFT", "FILE_PARSE_FLOW_PLAN_DRIFT");
        return FileParseFlowStructureProjector.project(plan.definition(), plan.digest());
    }

    public AuthorizedFlowBody readDecisionEvidence(SecurityContext context, FlowOwnerQuery owner, Long decisionId) {
        FileParseFlowContracts.positiveId(decisionId);
        var run = current(context, owner);
        var reference = ref(run);
        var nodeId = repository.decisionNodeId(reference, decisionId).orElseThrow(FileParseFlowQueryService::missing);
        requireNode(reference, nodeId);
        authorize(() -> access.output(context, run, nodeId));
        return AuthorizedFlowBody.json(repository.decisionEvidence(reference, nodeId, decisionId).orElseThrow(FileParseFlowQueryService::missing));
    }

    private FileParseFlowRunRef node(SecurityContext context, FlowOwnerQuery owner, Long nodeId) {
        var reference = ref(current(context, owner));
        requireNode(reference, nodeId);
        return reference;
    }

    private FlowRunSnapshot current(SecurityContext context, FlowOwnerQuery query) {
        Objects.requireNonNull(query);
        var scope = scope(context);
        var run = runs.find(new FileParseFlowRunRef(scope, query.flowId())).orElseThrow(FileParseFlowQueryService::missing);
        if (!query.flowId().equals(run.id()) || !scope.equals(run.owner().scope())) {
            throw missing();
        }
        if (query.kind() == FlowOwnerQuery.Kind.PRODUCTION) {
            Long requestId = run.owner() instanceof FileParseFlowOwner.StageOwner stage ? stage.requestId()
                    : run.owner() instanceof FileParseFlowOwner.UnitOwner unit ? unit.requestId() : null;
            if (!query.requestId().equals(requestId)) {
                throw missing();
            }
            authorize(() -> access.production(context, requestId, false));
        } else {
            if (!(run.owner() instanceof FileParseFlowOwner.DebugOwner debug)
                    || !query.debugRunId().equals(debug.runId()) || !query.runCaseId().equals(debug.runCaseId())) {
                throw missing();
            }
            authorize(() -> access.debug(context, query.debugRunId(), query.runCaseId(), false));
        }
        return run;
    }

    private void requireNode(FileParseFlowRunRef run, Long nodeId) {
        FileParseFlowContracts.positiveId(nodeId);
        if (!repository.nodeExists(run, nodeId)) {
            throw missing();
        }
    }

    private static FileParseFlowScope scope(SecurityContext context) {
        authorize(() -> FileParseHttpUserContexts.requireSession(context, "FILE_PARSE_FLOW_FORBIDDEN"));
        return new FileParseFlowScope(context.tenantId(), context.appId());
    }

    private static FileParseFlowRunRef ref(FlowRunSnapshot run) {
        return new FileParseFlowRunRef(run.owner().scope(), run.id());
    }

    private static void authorize(Runnable authorization) {
        try {
            authorization.run();
        } catch (SecurityException denied) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "FILE_PARSE_FLOW_FORBIDDEN", "FILE_PARSE_FLOW_FORBIDDEN");
        }
    }

    private static ApplicationException missing() {
        return new ApplicationException(ErrorType.NOT_FOUND, "FILE_PARSE_FLOW_NOT_FOUND", "FILE_PARSE_FLOW_NOT_FOUND");
    }
}
