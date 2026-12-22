package io.saasforge.app.iam.config;

import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobResultOutcome;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration;
import io.saasforge.iam.application.IamTenantAppInitializationException;
import io.saasforge.iam.application.IamTenantAppInitializationService;
import io.saasforge.iam.core.app.IamApp;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationExecutionStatus;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationResult;
import io.saasforge.iam.port.IamAppClientRepository;
import io.saasforge.iam.port.IamTenantAppInitializationTrigger;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class IamTenantAppInitializationAsyncConfigurationTest {

    private final IamTenantAppInitializationService initializationService = mock(IamTenantAppInitializationService.class);
    private final IamAppClientRepository appClientRepository = mock(IamAppClientRepository.class);

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(IamTenantAppInitializationAsyncConfiguration.class)
            .withBean(IamTenantAppInitializationService.class, () -> initializationService)
            .withBean(IamAppClientRepository.class, () -> appClientRepository)
            .withBean(AsyncJobService.class, () -> new AsyncJobService(
                    mock(AsyncJobRepository.class),
                    new AtomicLong(9000)::incrementAndGet,
                    Clock.systemUTC(),
                    io.saasforge.asynctask.port.AsyncJobTrigger.manual()
            ));

    @Test
    void registersSubmitterTriggerAndHandlerWhenDependenciesExist() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(IamTenantAppInitializationAsyncSubmitter.class);
            assertThat(context).hasSingleBean(IamTenantAppInitializationTrigger.class);
            assertThat(context).hasSingleBean(AsyncJobHandler.class);
            assertThat(context.getBean(AsyncJobHandler.class).jobType())
                    .isEqualTo(IamTenantAppInitializationService.JOB_TYPE);
        });
    }

    @Test
    void assemblesRealIamTenantManagementWithTheCurrentAppInitializationTrigger() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        IamPersistenceAutoConfiguration.class,
                        AsyncTaskRuntimeAutoConfiguration.class,
                        IamTenantAppInitializationAsyncConfiguration.class))
                .withBean(org.apache.ibatis.session.SqlSessionFactory.class,
                        () -> mock(org.apache.ibatis.session.SqlSessionFactory.class))
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new AppContext(appId, "app-" + appId, "Test App", 0L))
                .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class));
        Class<?>[] mappers = {
                io.saasforge.iam.adapter.persistence.mybatis.tenant.IamTenantMapper.class,
                io.saasforge.iam.adapter.persistence.mybatis.tenant.IamUserTenantMapper.class,
                io.saasforge.iam.adapter.persistence.mybatis.user.IamUserMapper.class,
                io.saasforge.iam.adapter.persistence.mybatis.role.IamRoleMapper.class,
                io.saasforge.iam.adapter.persistence.mybatis.permission.IamPermissionMapper.class,
                io.saasforge.iam.adapter.persistence.mybatis.scope.IamDataScopeMapper.class,
                io.saasforge.iam.adapter.persistence.mybatis.menu.IamMenuMapper.class,
                io.saasforge.iam.adapter.persistence.mybatis.organization.IamOrgUnitMapper.class,
                io.saasforge.iam.adapter.persistence.mybatis.organization.IamPositionMapper.class,
                io.saasforge.iam.adapter.persistence.mybatis.organization.IamOrgMemberMapper.class,
                io.saasforge.iam.adapter.persistence.mybatis.organization.IamOrganizationQueryMapper.class,
                io.saasforge.iam.adapter.persistence.mybatis.access.IamUserRoleMapper.class,
                io.saasforge.iam.adapter.persistence.mybatis.access.IamRoleUserQueryMapper.class,
                io.saasforge.iam.adapter.persistence.mybatis.access.IamRolePermissionMapper.class,
                io.saasforge.iam.adapter.persistence.mybatis.access.IamRoleDataScopeMapper.class,
                io.saasforge.iam.adapter.persistence.mybatis.apikey.IamApiKeyMapper.class,
                io.saasforge.iam.adapter.persistence.mybatis.apikey.IamApiKeyPermissionMapper.class,
                io.saasforge.iam.adapter.persistence.mybatis.app.IamAppClientMapper.class,
                io.saasforge.iam.adapter.persistence.mybatis.app.IamTenantAppMapper.class,
                io.saasforge.iam.adapter.persistence.mybatis.app.IamAppMapper.class,
                io.saasforge.iam.adapter.persistence.mybatis.initialization.IamTenantAppInitializationTemplateMapper.class,
                io.saasforge.iam.adapter.persistence.mybatis.initialization.IamTenantAppInitializationTemplateVersionMapper.class,
                io.saasforge.iam.adapter.persistence.mybatis.initialization.IamTenantAppInitializationExecutionMapper.class,
                io.saasforge.iam.adapter.persistence.mybatis.initialization.IamInitializationPublicationMapper.class
        };
        for (Class<?> mapper : mappers) {
            runner = withMockMapper(runner, mapper);
        }
        runner.run(context -> {
            assertThat(context).hasNotFailed()
                    .hasSingleBean(io.saasforge.iam.application.IamTenantManagementService.class)
                    .hasSingleBean(IamTenantAppInitializationAsyncSubmitter.class)
                    .hasSingleBean(IamTenantAppInitializationTrigger.class);
            assertThat(org.springframework.test.util.ReflectionTestUtils.getField(
                    context.getBean(io.saasforge.iam.application.IamTenantManagementService.class),
                    "initializationTrigger"))
                    .isSameAs(context.getBean(IamTenantAppInitializationTrigger.class));
        });
    }

    @Test
    void currentTriggerSkipsOnlyAnExplicitlyMissingInitializationTemplate() {
        when(appClientRepository.isTenantAppActive(10L, 20L)).thenReturn(true);
        when(initializationService.submitTenantAppInitialization(org.mockito.ArgumentMatchers.any()))
                .thenThrow(IamTenantAppInitializationException.activeTemplateNotFound(20L));

        contextRunner.run(context -> {
            IamTenantAppInitializationTrigger trigger = context.getBean(IamTenantAppInitializationTrigger.class);
            org.assertj.core.api.Assertions.assertThatCode(() -> trigger.submitInitializations(
                    adminContext(), 10L, List.of(new IamApp(20L, "app-twenty", "App Twenty", "ACTIVE")),
                    "TENANT_CREATED"))
                    .doesNotThrowAnyException();
            verify(initializationService).submitTenantAppInitialization(org.mockito.ArgumentMatchers.any());
        });
    }

    private static <T> ApplicationContextRunner withMockMapper(ApplicationContextRunner runner, Class<T> type) {
        return runner.withBean(type, () -> mock(type));
    }

    @Test
    void tenantAppInitializationAsyncConfigurationIsImportedAfterIamAndAsyncTaskRuntime() {
        ImportCandidates imports = ImportCandidates.load(
                AutoConfiguration.class,
                IamTenantAppInitializationAsyncConfigurationTest.class.getClassLoader()
        );

        assertThat(imports).contains(IamTenantAppInitializationAsyncConfiguration.class.getName());
        assertThat(IamTenantAppInitializationAsyncConfiguration.class.getAnnotation(AutoConfiguration.class).after())
                .containsExactlyInAnyOrder(
                        IamPersistenceAutoConfiguration.class,
                        AsyncTaskRuntimeAutoConfiguration.class
                );
    }

    @Test
    void registersSubmitterWhenAsyncJobServiceComesFromAsyncTaskAutoConfiguration() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        AsyncTaskRuntimeAutoConfiguration.class,
                        IamTenantAppInitializationAsyncConfiguration.class
                ))
                .withBean(IamTenantAppInitializationService.class, () -> initializationService)
                .withBean(IamAppClientRepository.class, () -> appClientRepository)
                .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(AsyncJobService.class);
                    assertThat(context).hasSingleBean(IamTenantAppInitializationAsyncSubmitter.class);
                    assertThat(context).hasSingleBean(IamTenantAppInitializationTrigger.class);
                });
    }

    @Test
    void submitterRejectsManualInitializationWhenTenantAppIsNotActive() {
        when(appClientRepository.isTenantAppActive(10L, 20L)).thenReturn(false);

        contextRunner.run(context -> {
            IamTenantAppInitializationAsyncSubmitter submitter =
                    context.getBean(IamTenantAppInitializationAsyncSubmitter.class);

            assertThatThrownBy(() -> submitter.submit(adminContext(), 10L, 20L, "MANUAL"))
                    .isInstanceOf(IamTenantAppInitializationException.class)
                    .extracting("errorCode")
                    .isEqualTo("IAM_TENANT_APP_INIT_TENANT_APP_NOT_ACTIVE");
            verify(appClientRepository).isTenantAppActive(10L, 20L);
            verifyNoInteractions(initializationService);
        });
    }

    @Test
    void submitterRejectsManualInitializationForCurrentTenantCurrentApp() {
        contextRunner.run(context -> {
            IamTenantAppInitializationAsyncSubmitter submitter =
                    context.getBean(IamTenantAppInitializationAsyncSubmitter.class);

            assertThatThrownBy(() -> submitter.submit(adminContext(), 1L, 1L, "MANUAL"))
                    .isInstanceOf(IamTenantAppInitializationException.class)
                    .extracting("errorCode")
                    .isEqualTo("IAM_TENANT_APP_INIT_CURRENT_TENANT_APP_NOT_ALLOWED");
            verifyNoInteractions(appClientRepository, initializationService);
        });
    }

    @Test
    void triggerSkipsAutomaticInitializationForCurrentTenantCurrentApp() {
        contextRunner.run(context -> {
            IamTenantAppInitializationTrigger trigger = context.getBean(IamTenantAppInitializationTrigger.class);

            trigger.submitInitializations(
                    adminContext(),
                    1L,
                    List.of(new IamApp(1L, "platform", "Platform Console", "ACTIVE")),
                    "TENANT_APP_CHANGED"
            );
            verifyNoInteractions(appClientRepository, initializationService);
        });
    }

    @Test
    void handlerRejectsJobWhenPayloadDoesNotMatchTrustedTenantAppIdentity() {
        contextRunner.run(context -> {
            AsyncJobHandler handler = context.getBean(AsyncJobHandler.class);
            AsyncJob job = initializationJob(Map.of(
                    "executionId",
                    "100",
                    "tenantId",
                    "10",
                    "appId",
                    "21",
                    "templateVersionId",
                    "300"
            ));

            AsyncJobResult result = handler.handle(job);

            assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
            assertThat(result.retryable()).isFalse();
            assertThat(result.errorMessage()).isEqualTo("IAM_TENANT_APP_INIT_JOB_IDENTITY_MISMATCH");
            verifyNoInteractions(initializationService);
        });
    }

    @Test
    void handlerRunsInitializationOnlyForMatchingTenantAppExecutionJob() {
        when(initializationService.runInitialization(100L)).thenReturn(new IamTenantAppInitializationResult(
                100L,
                IamTenantAppInitializationExecutionStatus.SUCCEEDED,
                Map.of("rolesCreated", 1)
        ));

        contextRunner.run(context -> {
            AsyncJobHandler handler = context.getBean(AsyncJobHandler.class);
            AsyncJob job = initializationJob(Map.of(
                    "executionId",
                    "100",
                    "tenantId",
                    "10",
                    "appId",
                    "20",
                    "templateVersionId",
                    "300"
            ));

            AsyncJobResult result = handler.handle(job);

            assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.SUCCEEDED);
            assertThat(result.resultPayload()).containsEntry("executionId", "100");
            assertThat(result.resultPayload()).containsEntry("status", "SUCCEEDED");
            assertThat(result.resultPayload()).containsEntry("rolesCreated", 1);
        });
    }

    private static AsyncJob initializationJob(Map<String, Object> payload) {
        return AsyncJob.create(
                10L,
                20L,
                9001L,
                new AsyncJobRequester(PrincipalType.SYS_USER, 7001L),
                IamTenantAppInitializationService.JOB_TYPE,
                IamTenantAppInitializationService.BIZ_TYPE,
                "100",
                payload,
                3,
                "iam:tenant-app-init:10:20:300",
                AsyncJobTriggerMode.MANUAL,
                0,
                null,
                "trace-iam-init",
                Instant.parse("2026-08-27T10:00:00Z")
        );
    }

    private static SecurityContext adminContext() {
        return new SecurityContext(
                new TenantContext(1L, "admin", "ADMIN", "Admin", 0L),
                new AppContext(1L, "platform", "Platform Console", 0L),
                Set.of(1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 7001L, "Admin", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                Set.of(),
                List.of(),
                null,
                Set.of(),
                Set.of(),
                "trace-iam-init"
        );
    }
}
