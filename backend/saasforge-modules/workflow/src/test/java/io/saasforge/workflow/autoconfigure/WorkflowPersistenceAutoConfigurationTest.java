package io.saasforge.workflow.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.workflow.adapter.persistence.mybatis.graph.WorkflowApprovalDecisionMapper;
import io.saasforge.workflow.adapter.persistence.mybatis.graph.WorkflowApprovalTaskMapper;
import io.saasforge.workflow.adapter.persistence.mybatis.graph.WorkflowBranchSnapshotMapper;
import io.saasforge.workflow.adapter.persistence.mybatis.graph.WorkflowJoinArrivalMapper;
import io.saasforge.workflow.adapter.persistence.mybatis.graph.WorkflowJoinSnapshotMapper;
import io.saasforge.workflow.adapter.persistence.mybatis.graph.WorkflowNodeAttemptMapper;
import io.saasforge.workflow.adapter.persistence.mybatis.graph.WorkflowNodeRunMapper;
import io.saasforge.workflow.adapter.persistence.mybatis.graph.WorkflowRunEventMapper;
import io.saasforge.workflow.adapter.persistence.mybatis.graph.WorkflowSignalInboxMapper;
import io.saasforge.workflow.adapter.persistence.mybatis.graph.WorkflowSignalSubscriptionMapper;
import io.saasforge.workflow.adapter.persistence.mybatis.graph.WorkflowTokenMapper;
import io.saasforge.workflow.adapter.persistence.mybatis.instance.WorkflowInstanceMapper;
import io.saasforge.workflow.adapter.persistence.mybatis.template.WorkflowTemplateMapper;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import io.saasforge.workflow.core.template.WorkflowTemplateTransitionValidator;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import io.saasforge.workflow.port.WorkflowTemplateLifecycleTransactionGuard;
import io.saasforge.error.ApplicationException;
import io.saasforge.workflow.port.graph.WorkflowGraphRunRepository;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class WorkflowPersistenceAutoConfigurationTest {

    private final ApplicationContextRunner contextWithoutAudit = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(WorkflowPersistenceAutoConfiguration.class))
            .withBean(SqlSessionFactory.class, WorkflowPersistenceAutoConfigurationTest::sqlSessionFactory)
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(Clock.class, Clock::systemUTC)
            .withBean(WorkflowTemplateMapper.class, () -> mock(WorkflowTemplateMapper.class))
            .withBean(WorkflowInstanceMapper.class, () -> mock(WorkflowInstanceMapper.class))
            .withBean(WorkflowNodeRunMapper.class, () -> mock(WorkflowNodeRunMapper.class))
            .withBean(WorkflowNodeAttemptMapper.class, () -> mock(WorkflowNodeAttemptMapper.class))
            .withBean(WorkflowTokenMapper.class, () -> mock(WorkflowTokenMapper.class))
            .withBean(WorkflowRunEventMapper.class, () -> mock(WorkflowRunEventMapper.class))

            .withBean(WorkflowJoinArrivalMapper.class, () -> mock(WorkflowJoinArrivalMapper.class))
            .withBean(WorkflowJoinSnapshotMapper.class, () -> mock(WorkflowJoinSnapshotMapper.class))
            .withBean(WorkflowBranchSnapshotMapper.class, () -> mock(WorkflowBranchSnapshotMapper.class))
            .withBean(WorkflowSignalInboxMapper.class, () -> mock(WorkflowSignalInboxMapper.class))
            .withBean(WorkflowSignalSubscriptionMapper.class, () -> mock(WorkflowSignalSubscriptionMapper.class))
            .withBean(WorkflowApprovalTaskMapper.class, () -> mock(WorkflowApprovalTaskMapper.class))
            .withBean(WorkflowApprovalDecisionMapper.class, () -> mock(WorkflowApprovalDecisionMapper.class));

    private final ApplicationContextRunner contextRunner = contextWithoutAudit;

    @Test
    void nativePersistenceAndTransitionValidationAssembleWithoutCentralAudit() {
        contextWithoutAudit.run(context -> assertThat(context).hasNotFailed().hasSingleBean(WorkflowTemplateTransitionValidator.class));
    }

    @Test void nativeRuntimeRepositoryUsesTheRegisteredSharedCacheGateway() {
        var policyChecks = new java.util.concurrent.atomic.AtomicInteger();
        contextRunner
                .withConfiguration(AutoConfigurations.of(io.saasforge.cache.autoconfigure.CacheCoreAutoConfiguration.class, WorkflowContentCacheAutoConfiguration.class))
                .withBean(io.saasforge.cache.core.CachePolicyResolver.class, () -> (code, scope) -> {
                    policyChecks.incrementAndGet();
                    return new io.saasforge.cache.core.ResolvedCachePolicy(io.saasforge.cache.core.CachePolicy.off(), "test");
                })
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(io.saasforge.cache.core.CacheSceneRegistry.class).require("metadata-workflow-template-content").defaultPolicy().mode())
                            .isEqualTo(io.saasforge.cache.core.CacheMode.LOCAL);
                    assertThat(context.getBean(io.saasforge.workflow.port.WorkflowTemplateRepository.class).findByIdForRuntime(1L, 2L, 3L)).isEmpty();
                    assertThat(policyChecks).hasValue(1);
                });
    }

    @Test
    void startLookupUsesCustomLifecycleGuardBeforeMapper() {
        IllegalStateException refusal = new IllegalStateException("test guard refused");
        WorkflowTemplateLifecycleTransactionGuard guard = () -> { throw refusal; };
        contextRunner.withBean(WorkflowTemplateLifecycleTransactionGuard.class, () -> guard).run(context -> {
            assertThatThrownBy(() -> context.getBean(WorkflowTemplateRepository.class)
                    .findCurrentPublishedForStart(11L, 101L, "flow")).isSameAs(refusal);
            verifyNoInteractions(context.getBean(WorkflowTemplateMapper.class));
        });
    }

    @Test
    void standalonePersistenceRetainsSafeDefaultLifecycleGuardWithoutRuntimeOrTransactionManager() {
        contextRunner.run(context -> {
            assertThatThrownBy(() -> context.getBean(WorkflowTemplateRepository.class)
                    .findCurrentPublishedForStart(11L, 101L, "flow"))
                    .isInstanceOfSatisfying(ApplicationException.class, exception -> assertThat(exception.errorCode())
                            .isEqualTo("WORKFLOW_TEMPLATE_LIFECYCLE_TRANSACTION_UNSUPPORTED"));
            verifyNoInteractions(context.getBean(WorkflowTemplateMapper.class));
        });
    }

    @Test
    void registersWorkflowRepositoriesWhenMybatisMappersExist() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(WorkflowTemplateRepository.class);
            assertThat(context).hasSingleBean(WorkflowInstanceRepository.class);
            assertThat(context).hasSingleBean(WorkflowGraphRunRepository.class);
            assertThat(context).hasSingleBean(WorkflowTemplateTransitionValidator.class);
        });
    }

    @Test
    void backsOffWhenWorkflowRepositoriesAlreadyExist() {
        WorkflowTemplateRepository customTemplateRepository = mock(WorkflowTemplateRepository.class);
        WorkflowInstanceRepository customInstanceRepository = mock(WorkflowInstanceRepository.class);
        WorkflowGraphRunRepository customGraphRunRepository = mock(WorkflowGraphRunRepository.class);

        contextRunner
                .withBean(WorkflowTemplateRepository.class, () -> customTemplateRepository)
                .withBean(WorkflowInstanceRepository.class, () -> customInstanceRepository)
                .withBean(WorkflowGraphRunRepository.class, () -> customGraphRunRepository)
                .run(context -> {
                    assertThat(context).getBean(WorkflowTemplateRepository.class).isSameAs(customTemplateRepository);
                    assertThat(context).getBean(WorkflowInstanceRepository.class).isSameAs(customInstanceRepository);
                    assertThat(context).getBean(WorkflowGraphRunRepository.class).isSameAs(customGraphRunRepository);
                });
    }

    @Test
    void registersWorkflowMapperScannerEvenWhenOneMapperIsCustomized() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(WorkflowPersistenceAutoConfiguration.class))
                .withBean(SqlSessionFactory.class, WorkflowPersistenceAutoConfigurationTest::sqlSessionFactory)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(WorkflowTemplateMapper.class, () -> mock(WorkflowTemplateMapper.class))
                .withBean(WorkflowTemplateRepository.class, () -> mock(WorkflowTemplateRepository.class))
                .withBean(WorkflowInstanceRepository.class, () -> mock(WorkflowInstanceRepository.class))
                .withBean(WorkflowTemplateTransitionValidator.class, () -> mock(WorkflowTemplateTransitionValidator.class))
                .run(context -> assertThat(context).hasSingleBean(MapperScannerConfigurer.class));
    }

    @Test
    void doesNotRegisterRepositoriesWithoutSqlSessionFactory() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(WorkflowPersistenceAutoConfiguration.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(WorkflowTemplateMapper.class, () -> mock(WorkflowTemplateMapper.class))
                .withBean(WorkflowInstanceMapper.class, () -> mock(WorkflowInstanceMapper.class))
                .run(context -> {
                    assertThat(context).doesNotHaveBean(WorkflowTemplateRepository.class);
                    assertThat(context).doesNotHaveBean(WorkflowInstanceRepository.class);
                    assertThat(context).doesNotHaveBean(WorkflowTemplateTransitionValidator.class);
                });
    }

    private static SqlSessionFactory sqlSessionFactory() {
        Configuration configuration = new Configuration();
        configuration.setEnvironment(new Environment(
                "test",
                new JdbcTransactionFactory(),
                new UnpooledDataSource("org.postgresql.Driver", "jdbc:postgresql://localhost/not-used", "test", "test")
        ));
        return new SqlSessionFactoryBuilder().build(configuration);
    }
}
