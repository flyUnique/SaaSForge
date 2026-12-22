package io.saasforge.workflow.core.template;

import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.workflow.adapter.registry.DefaultWorkflowFormHandlerRegistry;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.form.WorkflowFormSchemaValidator;
import io.saasforge.workflow.core.graph.WorkflowGraphCompiler;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.graph.WorkflowGraphReleaseCompiler;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import io.saasforge.workflow.port.WorkflowTemplateCompilationGuard;
import io.saasforge.workflow.port.WorkflowTemplateReleaseFinalizer;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import io.saasforge.workflow.core.template.WorkflowTemplateTransitionValidator;
import io.saasforge.workflow.port.form.WorkflowFormHandlerRegistry;
import io.saasforge.workflow.adapter.transaction.SpringWorkflowTemplateCompilationGuard;
import io.saasforge.workflow.adapter.transaction.WorkflowReleaseTransactionFixtures;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class WorkflowReleaseFixtures {
    private WorkflowReleaseFixtures() { }
    public static final Clock CLOCK = Clock.fixed(Instant.parse("2026-08-31T01:00:00Z"), ZoneOffset.UTC);
    public static SecurityContext context(Long app, Long tenant, PrincipalType type, Long actor) {
        return new SecurityContext(new TenantContext(tenant, "tenant", "BUSINESS", "Tenant", 1), new AppContext(app, "app", "App", 1),
                new io.saasforge.security.SecurityActor(type, actor, "Actor", type == io.saasforge.security.PrincipalType.SYS_USER ? "INTERNAL" : null), Set.of(), Set.of(), List.of(), "trace-release");
    }
    public static SecurityContext context() { return context(22L, 31L, PrincipalType.SYS_USER, 77L); }
    public static WorkflowTemplate linearGraph(Long app, Long owner, Long id) {
        return WorkflowValidationFixtures.graph(app, owner, id, List.of(), Map.of());
    }
    public static WorkflowTemplateManagementService service(WorkflowTemplateRepository repository,
            WorkflowGraphReleaseCompiler release, WorkflowTemplateCompilationGuard guard, WorkflowTemplateReleaseFinalizer finalizer) {
        return new WorkflowTemplateManagementService(repository,
                new io.saasforge.workflow.adapter.memory.InMemoryWorkflowInstanceRepository(),
                new DefaultWorkflowFormHandlerRegistry(List.of()),
                new WorkflowFormSchemaValidator(),
                new WorkflowGraphCompiler(),
                release,
                new WorkflowTemplateContentHasher(),
                CLOCK,
                guard,
                finalizer,
                List.of());
    }
    public static WorkflowGraphReleaseCompiler compiler() {
        var hasher = new WorkflowTemplateContentHasher();
        var codec = new io.saasforge.workflow.core.condition.WorkflowConditionConfigCodec();
        var contracts = new io.saasforge.workflow.core.graph.WorkflowNodeDataContractResolver(List.of());
        var expressionCompiler = org.mockito.Mockito.mock(io.saasforge.expression.port.ExpressionCompiler.class,
                invocation -> { throw new io.saasforge.expression.error.ExpressionException(
                        io.saasforge.expression.error.ExpressionErrorCode.EXPRESSION_PROVIDER_UNAVAILABLE, "Expression provider is unavailable"); });
        var conditions = new io.saasforge.workflow.core.condition.WorkflowConditionCompiler(codec,
                new io.saasforge.workflow.core.condition.WorkflowConditionBuilderCompiler(),
                coordinates -> { throw new io.saasforge.expression.error.ExpressionException(
                        io.saasforge.expression.error.ExpressionErrorCode.EXPRESSION_PROVIDER_UNAVAILABLE, "Expression provider is unavailable"); },
                expressionCompiler, hasher);
        return new WorkflowGraphReleaseCompiler(new WorkflowGraphCompiler(), codec, conditions,
                new io.saasforge.workflow.core.graph.WorkflowEdgeInputMappingCompiler(contracts), contracts, hasher);
    }
    public static WorkflowTemplateManagementService configured(WorkflowTemplateRepository repository, WorkflowFormHandlerRegistry registry,
            WorkflowFormSchemaValidator validator, Clock clock) {
        return configured(repository, new io.saasforge.workflow.adapter.memory.InMemoryWorkflowInstanceRepository(), registry, validator, clock);
    }
    public static WorkflowTemplateManagementService configured(WorkflowTemplateRepository repository, WorkflowInstanceRepository instances,
            WorkflowFormHandlerRegistry registry, WorkflowFormSchemaValidator validator, Clock clock) {
        return configured(repository, instances, registry, validator, new WorkflowGraphCompiler(), compiler(), new WorkflowTemplateContentHasher(), clock);
    }
    public static WorkflowTemplateManagementService configured(WorkflowTemplateRepository repository, WorkflowInstanceRepository instances,
            WorkflowFormHandlerRegistry registry, WorkflowFormSchemaValidator validator, WorkflowGraphCompiler topology,
            WorkflowGraphReleaseCompiler release, WorkflowTemplateContentHasher hasher, Clock clock) {
        return configured(repository, instances, registry, validator, topology, release, hasher, clock,
                org.mockito.Mockito.mock(WorkflowTemplateTransitionValidator.class));
    }
    public static WorkflowTemplateManagementService configured(WorkflowTemplateRepository repository, WorkflowInstanceRepository instances,
            WorkflowFormHandlerRegistry registry, WorkflowFormSchemaValidator validator, WorkflowGraphCompiler topology,
            WorkflowGraphReleaseCompiler release, WorkflowTemplateContentHasher hasher, Clock clock, WorkflowTemplateTransitionValidator recorder) {
        return new WorkflowTemplateManagementService(repository,
                instances,
                registry,
                validator,
                topology,
                release,
                hasher,
                clock,
                new SpringWorkflowTemplateCompilationGuard(),
                WorkflowReleaseTransactionFixtures.finalizer(repository, instances, recorder, clock),
                List.of());
    }
}
