package io.saasforge.workflow.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.expression.error.ExpressionErrorCode;
import io.saasforge.expression.error.ExpressionException;
import io.saasforge.expression.model.ExpressionCompileRequest;
import io.saasforge.expression.model.PublishedExpressionPlan;
import io.saasforge.expression.port.ExpressionCompiler;
import io.saasforge.expression.port.ExpressionEvaluator;
import io.saasforge.workflow.core.runtime.WorkflowNativeConditionEvaluator;
import io.saasforge.expression.port.ExpressionProviderDescriptorResolver;
import io.saasforge.workflow.adapter.registry.DefaultWorkflowFormHandlerRegistry;
import io.saasforge.workflow.adapter.json.JacksonWorkflowCompiledPayloadCodec;
import io.saasforge.workflow.adapter.transaction.SpringWorkflowTemplateCompilationGuard;
import io.saasforge.workflow.adapter.transaction.SpringWorkflowRuntimeTransactions;
import io.saasforge.workflow.port.WorkflowRuntimeTransactions;
import io.saasforge.workflow.core.runtime.WorkflowPublishedReleaseLoader;
import io.saasforge.workflow.adapter.transaction.SpringWorkflowTemplateLifecycleTransactionGuard;
import io.saasforge.workflow.adapter.transaction.SpringTransactionalWorkflowTemplateReleaseFinalizer;
import io.saasforge.workflow.adapter.transaction.SpringTransactionalWorkflowTemplateManagementUseCase;
import io.saasforge.workflow.core.condition.WorkflowConditionBuilderCompiler;
import io.saasforge.workflow.core.condition.WorkflowConditionCompiler;
import io.saasforge.workflow.core.condition.WorkflowConditionConfigCodec;
import io.saasforge.workflow.core.form.WorkflowFormDataValidator;
import io.saasforge.workflow.core.form.WorkflowFormSchemaValidator;
import io.saasforge.workflow.core.graph.WorkflowGraphDataContractResolver;
import io.saasforge.workflow.core.graph.WorkflowStartInputContractAttestor;
import io.saasforge.workflow.port.graph.WorkflowNodeOutputContractProvider;
import io.saasforge.workflow.core.graph.WorkflowGraphCompiler;
import io.saasforge.workflow.core.graph.WorkflowCompiledPayloadCodec;
import io.saasforge.workflow.core.graph.WorkflowGraphReleaseCompiler;
import io.saasforge.workflow.core.graph.WorkflowEdgeInputMappingCompiler;
import io.saasforge.workflow.core.graph.WorkflowNodeDataContractResolver;
import io.saasforge.workflow.core.runtime.GraphWorkflowEngine;
import io.saasforge.workflow.core.runtime.WorkflowApprovalNodeExecutorResolver;
import io.saasforge.workflow.core.runtime.WorkflowLoopReducerRegistry;
import io.saasforge.workflow.core.runtime.WorkflowSignalService;
import io.saasforge.workflow.core.template.WorkflowTemplateManagementService;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import io.saasforge.workflow.core.template.WorkflowTemplateTransitionValidator;
import io.saasforge.workflow.port.WorkflowTemplateManagementUseCase;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import io.saasforge.workflow.port.WorkflowTemplateCompilationGuard;
import io.saasforge.workflow.port.WorkflowTemplateLifecycleTransactionGuard;
import io.saasforge.workflow.port.WorkflowTemplateReleaseFinalizer;
import io.saasforge.workflow.port.form.WorkflowFormHandler;
import io.saasforge.workflow.port.form.WorkflowFormHandlerRegistry;
import io.saasforge.workflow.port.approval.WorkflowApprovalCandidateResolver;
import io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotifier;
import io.saasforge.workflow.port.graph.WorkflowOwnedSignalWait;
import io.saasforge.workflow.port.graph.WorkflowGraphRunRepository;
import io.saasforge.workflow.port.graph.WorkflowNodeExecutorResolver;
import io.saasforge.workflow.port.graph.WorkflowNodeDataContractProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.util.List;

@AutoConfiguration(
        after = WorkflowPersistenceAutoConfiguration.class,
        afterName = "org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration"
)
@ConditionalOnClass(GraphWorkflowEngine.class)
@ConditionalOnBean({WorkflowTemplateRepository.class, WorkflowInstanceRepository.class})
public class WorkflowRuntimeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(Clock.class)
    public Clock clock() {
        return Clock.systemUTC();
    }



    @Bean
    @ConditionalOnMissingBean(WorkflowFormHandlerRegistry.class)
    public WorkflowFormHandlerRegistry workflowFormHandlerRegistry(List<WorkflowFormHandler> handlers) {
        return new DefaultWorkflowFormHandlerRegistry(handlers);
    }

    @Bean
    @ConditionalOnMissingBean(WorkflowFormSchemaValidator.class)
    public WorkflowFormSchemaValidator workflowFormSchemaValidator() {
        return new WorkflowFormSchemaValidator();
    }

    @Bean
    @ConditionalOnMissingBean(WorkflowFormDataValidator.class)
    public WorkflowFormDataValidator workflowFormDataValidator() {
        return new WorkflowFormDataValidator();
    }

    @Bean
    @ConditionalOnMissingBean(WorkflowGraphCompiler.class)
    public WorkflowGraphCompiler workflowGraphCompiler(WorkflowLoopReducerRegistry loopReducerRegistry) {
        return new WorkflowGraphCompiler(loopReducerRegistry);
    }

    @Bean
    @ConditionalOnMissingBean
    public WorkflowTemplateContentHasher workflowTemplateContentHasher() { return new WorkflowTemplateContentHasher(); }

    @Bean
    @ConditionalOnMissingBean
    public WorkflowConditionConfigCodec workflowConditionConfigCodec() { return new WorkflowConditionConfigCodec(); }

    @Bean
    @ConditionalOnMissingBean
    public WorkflowConditionBuilderCompiler workflowConditionBuilderCompiler() { return new WorkflowConditionBuilderCompiler(); }

    @Bean
    @ConditionalOnMissingBean
    public WorkflowNodeDataContractResolver workflowNodeDataContractResolver(List<WorkflowNodeDataContractProvider> providers) {
        return new WorkflowNodeDataContractResolver(providers);
    }

    @Bean
    @ConditionalOnMissingBean
    public WorkflowEdgeInputMappingCompiler workflowEdgeInputMappingCompiler(WorkflowNodeDataContractResolver contracts) {
        return new WorkflowEdgeInputMappingCompiler(contracts);
    }

    @Bean
    @ConditionalOnMissingBean
    public WorkflowConditionCompiler workflowConditionCompiler(WorkflowConditionConfigCodec codec,
            WorkflowConditionBuilderCompiler builder, ObjectProvider<ExpressionProviderDescriptorResolver> descriptors,
            ObjectProvider<ExpressionCompiler> expressions, WorkflowTemplateContentHasher hasher) {
        return new WorkflowConditionCompiler(codec, builder,
                descriptors.getIfAvailable(() -> coordinates -> { throw unavailableExpression(); }),
                expressions.getIfAvailable(() -> new ExpressionCompiler() {
                    @Override public PublishedExpressionPlan compile(ExpressionCompileRequest request) { throw unavailableExpression(); }
                    @Override public PublishedExpressionPlan compileForValidation(ExpressionCompileRequest request) { throw unavailableExpression(); }
                }), hasher);
    }

    @Bean
    @ConditionalOnMissingBean
    public WorkflowGraphReleaseCompiler workflowGraphReleaseCompiler(WorkflowGraphCompiler topology,
            WorkflowConditionConfigCodec codec, WorkflowConditionCompiler conditions, WorkflowEdgeInputMappingCompiler mappings,
            WorkflowNodeDataContractResolver contracts, WorkflowTemplateContentHasher hasher,
            List<WorkflowNodeOutputContractProvider> outputProviders, WorkflowLoopReducerRegistry reducers) {
        var dataContracts = new WorkflowGraphDataContractResolver(topology, new WorkflowStartInputContractAttestor(hasher),
                outputProviders, reducers, hasher);
        return new WorkflowGraphReleaseCompiler(topology, codec, conditions, mappings, contracts, hasher, dataContracts);
    }

    private static ExpressionException unavailableExpression() {
        return new ExpressionException(ExpressionErrorCode.EXPRESSION_PROVIDER_UNAVAILABLE, "Expression provider is unavailable");
    }

    @Bean
    @ConditionalOnMissingBean(WorkflowLoopReducerRegistry.class)
    public WorkflowLoopReducerRegistry workflowLoopReducerRegistry() {
        return WorkflowLoopReducerRegistry.empty();
    }

    @Bean
    @ConditionalOnMissingBean(WorkflowNativeConditionEvaluator.class)
    public WorkflowNativeConditionEvaluator workflowNativeConditionEvaluator(ObjectProvider<ExpressionEvaluator> expressions) {
        return expressions.getIfAvailable() == null ? WorkflowNativeConditionEvaluator.unavailable()
                : new WorkflowNativeConditionEvaluator(expressions.getObject());
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.workflow.core.runtime.WorkflowWaitNodeExecutorResolver.class)
    public io.saasforge.workflow.core.runtime.WorkflowWaitNodeExecutorResolver workflowWaitNodeExecutorResolver(Clock clock) {
        return new io.saasforge.workflow.core.runtime.WorkflowWaitNodeExecutorResolver(clock);
    }

    @Bean
    @ConditionalOnMissingBean(WorkflowApprovalNodeExecutorResolver.class)
    public WorkflowApprovalNodeExecutorResolver workflowApprovalNodeExecutorResolver(Clock clock) {
        return new WorkflowApprovalNodeExecutorResolver(clock);
    }

    @Bean
    @ConditionalOnMissingBean(WorkflowApprovalCandidateResolver.class)
    public WorkflowApprovalCandidateResolver workflowApprovalCandidateResolver() {
        return WorkflowApprovalCandidateResolver.staticSnapshot();
    }

    @Bean
    @ConditionalOnMissingBean(WorkflowApprovalTaskNotifier.class)
    public WorkflowApprovalTaskNotifier workflowApprovalTaskNotifier() {
        return WorkflowApprovalTaskNotifier.noop();
    }

    @Bean
    @ConditionalOnMissingBean(WorkflowPublishedReleaseLoader.class)
    public WorkflowPublishedReleaseLoader workflowPublishedReleaseLoader(WorkflowTemplateRepository templates,
            WorkflowCompiledPayloadCodec codec, WorkflowTemplateContentHasher hasher) {
        return new WorkflowPublishedReleaseLoader(templates, codec, hasher);
    }

    @Bean
    @ConditionalOnMissingBean(WorkflowRuntimeTransactions.class)
    public WorkflowRuntimeTransactions workflowRuntimeTransactions(ObjectProvider<PlatformTransactionManager> manager) {
        PlatformTransactionManager available = manager.getIfAvailable();
        if (available != null) { return new SpringWorkflowRuntimeTransactions(available); }
        return new WorkflowRuntimeTransactions() {
            @Override public <T> T required(java.util.function.Supplier<T> work) {
                throw new IllegalStateException("Workflow runtime requires a transaction manager");
            }
            @Override public void requireNoTransaction() {
                throw new IllegalStateException("Workflow runtime requires a transaction manager");
            }
        };
    }

    @Bean
    @ConditionalOnMissingBean(GraphWorkflowEngine.class)
    @ConditionalOnBean(WorkflowGraphRunRepository.class)
    public GraphWorkflowEngine graphWorkflowEngine(
            WorkflowTemplateRepository templateRepository,
            WorkflowInstanceRepository instanceRepository,
            WorkflowGraphRunRepository graphRunRepository,
            List<WorkflowNodeExecutorResolver> executorResolvers,
            WorkflowApprovalCandidateResolver approvalCandidateResolver,
            WorkflowApprovalTaskNotifier approvalTaskNotifier,
            WorkflowLoopReducerRegistry loopReducerRegistry,
            Clock clock,
            WorkflowPublishedReleaseLoader releaseLoader,
            WorkflowRuntimeTransactions transactions,
            WorkflowNativeConditionEvaluator nativeConditionEvaluator,
            List<WorkflowOwnedSignalWait> ownedWaits
    ) {
        return new GraphWorkflowEngine(
                templateRepository,
                instanceRepository,
                graphRunRepository,
                WorkflowNodeExecutorResolver.composite(executorResolvers),
                approvalCandidateResolver,
                approvalTaskNotifier,
                loopReducerRegistry,
                MybatisPlusIdGenerator::nextId,
                clock,
                releaseLoader,
                transactions,
                nativeConditionEvaluator,
                ownedWaits
        );
    }

    @Bean
    @ConditionalOnMissingBean(WorkflowSignalService.class)
    @ConditionalOnBean(WorkflowGraphRunRepository.class)
    public WorkflowSignalService workflowSignalService(
            WorkflowInstanceRepository instanceRepository,
            WorkflowGraphRunRepository graphRunRepository,
            GraphWorkflowEngine graphWorkflowEngine,
            Clock clock,
            WorkflowRuntimeTransactions transactions
    ) {
        return new WorkflowSignalService(instanceRepository, graphRunRepository, graphWorkflowEngine, clock, transactions);
    }



    @Bean
    @ConditionalOnMissingBean(WorkflowTemplateManagementService.class)
    public WorkflowTemplateManagementService workflowTemplateManagementService(
            WorkflowTemplateRepository repository,
            WorkflowInstanceRepository instanceRepository,
            WorkflowFormHandlerRegistry registry,
            WorkflowFormSchemaValidator schemaValidator,
            WorkflowGraphCompiler graphCompiler,
            WorkflowGraphReleaseCompiler releaseCompiler,
            WorkflowTemplateContentHasher hasher,
            Clock clock,
            WorkflowTemplateCompilationGuard compilationGuard,
            ObjectProvider<WorkflowTemplateReleaseFinalizer> releaseFinalizer,
            List<io.saasforge.workflow.port.graph.WorkflowGraphCapabilityValidator> capabilityValidators
    ) {
        return new WorkflowTemplateManagementService(
                repository,
                instanceRepository,
                registry,
                schemaValidator,
                graphCompiler,
                releaseCompiler,
                hasher,
                clock,
                compilationGuard,
                releaseFinalizer.getIfAvailable(WorkflowTemplateReleaseFinalizer::unavailable),
                capabilityValidators
        );
    }

    @Bean
    @ConditionalOnMissingBean(WorkflowTemplateCompilationGuard.class)
    public WorkflowTemplateCompilationGuard workflowTemplateCompilationGuard() {
        return new SpringWorkflowTemplateCompilationGuard();
    }

    @Bean
    @ConditionalOnMissingBean(WorkflowTemplateLifecycleTransactionGuard.class)
    public WorkflowTemplateLifecycleTransactionGuard workflowTemplateLifecycleTransactionGuard() {
        return new SpringWorkflowTemplateLifecycleTransactionGuard();
    }

    @Bean
    @ConditionalOnMissingBean(WorkflowCompiledPayloadCodec.class)
    public WorkflowCompiledPayloadCodec workflowCompiledPayloadCodec(ObjectProvider<ObjectMapper> mapper, WorkflowTemplateContentHasher hasher) {
        return new JacksonWorkflowCompiledPayloadCodec(mapper.getIfAvailable(ObjectMapper::new), hasher);
    }

    @Bean
    @ConditionalOnMissingBean(WorkflowTemplateReleaseFinalizer.class)
    @ConditionalOnBean({PlatformTransactionManager.class, WorkflowTemplateTransitionValidator.class})
    public WorkflowTemplateReleaseFinalizer workflowTemplateReleaseFinalizer(WorkflowTemplateRepository repository,
            WorkflowTemplateContentHasher hasher, WorkflowCompiledPayloadCodec codec, Clock clock,
            WorkflowTemplateTransitionValidator recorder, WorkflowInstanceRepository instances, WorkflowTemplateLifecycleTransactionGuard lifecycleGuard) {
        return new SpringTransactionalWorkflowTemplateReleaseFinalizer(repository, hasher, codec, clock, recorder, instances, lifecycleGuard);
    }

    @Bean
    @ConditionalOnMissingBean(WorkflowTemplateManagementUseCase.class)
    @ConditionalOnBean({PlatformTransactionManager.class, WorkflowTemplateTransitionValidator.class})
    public WorkflowTemplateManagementUseCase workflowTemplateManagementUseCase(
            WorkflowTemplateManagementService service,
            WorkflowTemplateTransitionValidator changeRecorder
    ) {
        return new SpringTransactionalWorkflowTemplateManagementUseCase(service, changeRecorder);
    }
}
