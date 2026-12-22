package io.saasforge.externalautomation.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenService;
import io.saasforge.externalautomation.adapter.asynctask.ExternalAccountVerifyJobHandler;
import io.saasforge.externalautomation.adapter.asynctask.ExternalAutomationAsyncJobTimeoutHook;
import io.saasforge.externalautomation.adapter.asynctask.ExternalCollectionJobHandler;
import io.saasforge.externalautomation.adapter.managedfunction.ExternalSiteOperationDefinitionProvider;
import io.saasforge.externalautomation.adapter.sandbox.SandboxExternalAutomationInvocationAdapter;
import io.saasforge.externalautomation.application.ExternalAuthChallengeService;
import io.saasforge.externalautomation.application.ExternalAutomationInvocationOrchestrator;
import io.saasforge.externalautomation.application.ExternalCollectionTaskService;
import io.saasforge.externalautomation.application.ExternalOperationRegistry;
import io.saasforge.externalautomation.application.ExternalSiteAccountService;
import io.saasforge.externalautomation.domain.ExternalAutomationExecutionMode;
import io.saasforge.externalautomation.port.ExternalAccountLockRegistry;
import io.saasforge.externalautomation.port.ExternalAuthChallengeRepository;
import io.saasforge.externalautomation.port.ExternalAutomationInvocationPort;
import io.saasforge.externalautomation.port.ExternalAutomationManualReviewQueue;
import io.saasforge.externalautomation.port.ExternalCredentialCipher;
import io.saasforge.externalautomation.port.ExternalSiteAccountRepository;
import io.saasforge.managedfunction.autoconfigure.ManagedFunctionAutoConfiguration;
import io.saasforge.managedfunction.autoconfigure.ManagedFunctionAsyncAutoConfiguration;
import io.saasforge.managedfunction.autoconfigure.ManagedFunctionWritebackAutoConfiguration;
import io.saasforge.managedfunction.adapter.async.TaskScopedManagedFunctionAsyncInvocationSupport;
import io.saasforge.managedfunction.application.ManagedFunctionRouteSource;
import io.saasforge.sandbox.application.execution.SandboxExecutionFacade;
import io.saasforge.todo.adapter.persistence.mybatis.TodoItemMapper;
import io.saasforge.todo.autoconfigure.TodoPersistenceAutoConfiguration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ExternalAutomationAutoConfigurationTest {

    private static io.saasforge.managedfunction.port.ManagedFunctionRouteRepository explicitTestRoutes() {
        var repository = mock(io.saasforge.managedfunction.port.ManagedFunctionRouteRepository.class);
        var routes = new java.util.HashMap<String, io.saasforge.managedfunction.application.ManagedFunctionRouteView>();
        org.mockito.Mockito.when(repository.insertIfAbsent(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenAnswer(invocation -> {
                    io.saasforge.managedfunction.application.ManagedFunctionRouteView route = invocation.getArgument(0);
                    String key = route.scope() + ":" + route.appId() + ":" + route.functionCode();
                    routes.putIfAbsent(key, route);
                    return routes.get(key);
                });
        org.mockito.Mockito.when(repository.findByAppIdAndFunctionCode(org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(invocation -> {
                    long app = invocation.getArgument(0); String code = invocation.getArgument(1);
                    var global = routes.get("GLOBAL:null:" + code);
                    return java.util.Optional.ofNullable(global != null ? global : routes.get("APP:" + app + ":" + code));
                });
        return repository;
    }

    @Test
    void registersChallengeTtlReconciliationWithTheSharedScheduler() {
        contextRunner.withPropertyValues(baseProperties()).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasBean("externalAuthChallengeExpiryReconciliationContributor");
            assertThat(context.getBean("externalAuthChallengeExpiryReconciliationContributor"))
                    .isInstanceOf(io.saasforge.asynctask.port.AsyncJobReconciliationContributor.class);
        });
    }

    @Test
    void disabledRuntimeStillRegistersLegacyRetryContractGuard() {
        contextRunner.withPropertyValues("saasforge.external-automation.enabled=false")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(ExternalCredentialCipher.class);
                    assertThat(context).doesNotHaveBean(ExternalAuthChallengeService.class);
                    assertThat(context).hasSingleBean(io.saasforge.asynctask.port.AsyncJobRetryGuard.class);
                });
    }

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    ManagedFunctionAutoConfiguration.class,
                    ManagedFunctionAsyncAutoConfiguration.class,
                    ManagedFunctionWritebackAutoConfiguration.class,
                    AsyncTaskRuntimeAutoConfiguration.class,
                    TodoPersistenceAutoConfiguration.class,
                    ExternalAutomationTaskContractAutoConfiguration.class,
                    ExternalAutomationRuntimeAutoConfiguration.class, ExternalAutomationInvocationHandlersAutoConfiguration.class
            ))
            .withBean(io.saasforge.managedfunction.port.ManagedFunctionRouteRepository.class,
                    ExternalAutomationAutoConfigurationTest::explicitTestRoutes)
            .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
            .withBean(AsyncJobWritebackTokenService.class, () -> mock(AsyncJobWritebackTokenService.class))
            .withBean(ExternalSiteAccountRepository.class, () -> mock(ExternalSiteAccountRepository.class))
            .withBean(ExternalAuthChallengeRepository.class, () -> mock(ExternalAuthChallengeRepository.class))
            .withBean(SqlSessionFactory.class, () -> mock(SqlSessionFactory.class))
            .withBean(TodoItemMapper.class, () -> mock(TodoItemMapper.class))
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(RedissonClient.class, () -> mock(RedissonClient.class))
            .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
            .withUserConfiguration(TransactionManagementConfiguration.class);

    @Test
    void managedFunctionRouteConfigurationCreatesGenericSaaSForgeBeans() {
        contextRunner
                .withPropertyValues(baseProperties())
                .withPropertyValues(validManagedFunctionProperties())
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ExternalCredentialCipher.class);
                    assertThat(context).hasSingleBean(ExternalAutomationInvocationOrchestrator.class);
                    assertThat(context).hasSingleBean(ExternalAutomationInvocationPort.class);
                    assertThat(context.getBean(ExternalAutomationInvocationPort.class))
                            .isInstanceOf(ExternalAutomationInvocationOrchestrator.class);
                    assertThat(context).doesNotHaveBean(SandboxExternalAutomationInvocationAdapter.class);
                    assertThat(context).hasSingleBean(ExternalSiteAccountService.class);
                    assertThat(context).hasSingleBean(ExternalAuthChallengeService.class);
                    assertThat(context).hasSingleBean(io.saasforge.asynctask.port.AsyncJobRetryGuard.class);
                    assertThat(context).hasSingleBean(ExternalAccountVerifyJobHandler.class);
                    assertThat(context).hasSingleBean(ExternalAutomationManualReviewQueue.class);
                    assertThat(context).hasSingleBean(ExternalCollectionTaskService.class);
                    assertThat(context).hasSingleBean(ExternalCollectionJobHandler.class);
                    assertThat(context).hasSingleBean(ExternalAutomationAsyncJobTimeoutHook.class);
                    assertThat(context).hasSingleBean(ExternalOperationRegistry.class);
                    assertThat(context.getBean(ExternalOperationRegistry.class).find("mock", "collection.read", "v1"))
                            .isEmpty();
                    assertThat(context).hasSingleBean(ExternalAccountLockRegistry.class);
                    assertThat(context).hasSingleBean(ExternalSiteOperationDefinitionProvider.class);
                    assertThat(context.getBean(ManagedFunctionRouteSource.class).targetSnapshots(
                            1L,
                            ExternalAutomationInvocationOrchestrator.FUNCTION_CODE
                    )).hasSize(1);
                });
    }

    @Test
    void omittedExecutionModeDefaultsToManagedFunction() {
        contextRunner
                .withPropertyValues(baseProperties())
                .withPropertyValues(validManagedFunctionProperties())
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(ExternalAutomationProperties.class).getExecutionMode())
                            .isEqualTo(ExternalAutomationExecutionMode.MANAGED_FUNCTION);
                    assertThat(context.getBean(ExternalAutomationInvocationPort.class))
                            .isInstanceOf(ExternalAutomationInvocationOrchestrator.class);
                });
    }

    @Test
    void sandboxExecutionModeRegistersSandboxInvocationPort() {
        contextRunner
                .withBean(SandboxExecutionFacade.class, () -> mock(SandboxExecutionFacade.class))
                .withPropertyValues(baseProperties())
                .withPropertyValues(validSandboxProperties())
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(SandboxExternalAutomationInvocationAdapter.class);
                    assertThat(context).hasSingleBean(ExternalAutomationInvocationPort.class);
                    assertThat(context.getBean(ExternalAutomationInvocationPort.class))
                            .isInstanceOf(SandboxExternalAutomationInvocationAdapter.class);
                    assertThat(context).doesNotHaveBean(ExternalAutomationInvocationOrchestrator.class);
                    assertThat(context).hasSingleBean(ExternalAccountVerifyJobHandler.class);
                    assertThat(context).hasSingleBean(ExternalCollectionJobHandler.class);
                });
    }

    @Test
    void asyncInvocationSupportIsSkippedWhenWritebackBaseUrlIsBlank() {
        contextRunner
                .withPropertyValues(baseProperties())
                .withPropertyValues(validManagedFunctionProperties())
                .run(context -> assertThat(context).hasNotFailed()
                        .doesNotHaveBean(TaskScopedManagedFunctionAsyncInvocationSupport.class)
                        .hasSingleBean(ExternalAutomationInvocationOrchestrator.class));
    }

    @Test
    void orchestratorStartsWithoutAsyncInvocationSupportWhenNoWritebackTokenServiceIsAvailable() {
        runnerWithoutWritebackTokenService()
                .withPropertyValues(basePropertiesWithoutWritebackTokenKeys())
                .withPropertyValues(validManagedFunctionProperties())
                .run(context -> assertThat(context).hasNotFailed()
                        .hasSingleBean(ExternalAutomationInvocationOrchestrator.class)
                        .doesNotHaveBean(AsyncJobWritebackTokenService.class)
                        .doesNotHaveBean(TaskScopedManagedFunctionAsyncInvocationSupport.class));
    }

    @Test
    void asyncInvocationSupportIsRegisteredWhenWritebackTokenServiceAndBaseUrlAreConfigured() {
        contextRunner
                .withPropertyValues(baseProperties())
                .withPropertyValues("saasforge.managed-function.writeback.base-url=https://api.example.test")
                .withPropertyValues(validManagedFunctionProperties())
                .run(context -> assertThat(context).hasNotFailed()
                        .hasSingleBean(TaskScopedManagedFunctionAsyncInvocationSupport.class));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    static class TransactionManagementConfiguration {
    }

    private static String base64Key() {
        return Base64.getEncoder().encodeToString(new byte[32]);
    }

    private static String base64OtherKey() {
        byte[] key = new byte[32];
        key[0] = 1;
        return Base64.getEncoder().encodeToString(key);
    }

    private static String[] baseProperties() {
        return new String[]{
                "saasforge.external-automation.enabled=true",
                "saasforge.external-automation.encryption-key=" + base64Key(),
                "saasforge.external-automation.function-transport-encryption-key=" + base64OtherKey(),
                "saasforge.external-automation.login-fingerprint-secret=fingerprint-secret",
                "saasforge.async-task.writeback-token.active-key-id=v1",
                "saasforge.async-task.writeback-token.keys.v1=" + base64Key()
        };
    }

    /**
     * Omits saasforge.async-task.writeback-token config so
     * AsyncTaskRuntimeAutoConfiguration's WritebackTokenConfiguredCondition does not
     * auto-create an AsyncJobWritebackTokenService bean, truly simulating "no writeback
     * token service available".
     */
    private static String[] basePropertiesWithoutWritebackTokenKeys() {
        return new String[]{
                "saasforge.external-automation.enabled=true",
                "saasforge.external-automation.encryption-key=" + base64Key(),
                "saasforge.external-automation.function-transport-encryption-key=" + base64OtherKey(),
                "saasforge.external-automation.login-fingerprint-secret=fingerprint-secret"
        };
    }

    private static String[] validManagedFunctionProperties() {
        return new String[]{
                "saasforge.managed-function.logical-functions[external.site-operation].route-config-version=v1",
                "saasforge.managed-function.logical-functions[external.site-operation].targets[0].code=direct",
                "saasforge.managed-function.logical-functions[external.site-operation].targets[0].platform=GENERIC",
                "saasforge.managed-function.logical-functions[external.site-operation].targets[0].transport=DIRECT_HTTP",
                "saasforge.managed-function.logical-functions[external.site-operation].targets[0].session-routing-type=NONE",
                "saasforge.managed-function.logical-functions[external.site-operation].targets[0].invocation-mode=SYNC",
                "saasforge.managed-function.logical-functions[external.site-operation].targets[0].weight=1",
                "saasforge.managed-function.logical-functions[external.site-operation].targets[0].enabled=true",
                "saasforge.managed-function.trusted-internal-hosts[0]=127.0.0.1",
                "saasforge.managed-function.logical-functions[external.site-operation].targets[0].endpoint=https://127.0.0.1",
                "saasforge.managed-function.logical-functions[external.site-operation].targets[0].timeout=15s"
        };
    }

    private static String[] validSandboxProperties() {
        return new String[]{
                "saasforge.external-automation.execution-mode=SANDBOX",
                "saasforge.external-automation.sandbox.template-code=external-automation-browser",
                "saasforge.external-automation.sandbox.template-version=1",
                "saasforge.external-automation.sandbox.profile-code=browser-small",
                "saasforge.external-automation.sandbox.profile-version=1",
                "saasforge.external-automation.sandbox.provider-route-code=e2b-browser",
                "saasforge.external-automation.sandbox.provider-route-version=1",
                "saasforge.external-automation.sandbox.executable=python3",
                "saasforge.external-automation.sandbox.args[0]=runner.py",
                "saasforge.external-automation.sandbox.args[1]=workspace/request.json",
                "saasforge.external-automation.sandbox.args[2]=workspace/result.json"
        };
    }

    private static ApplicationContextRunner runnerWithoutWritebackTokenService() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        ManagedFunctionAutoConfiguration.class,
                        ManagedFunctionAsyncAutoConfiguration.class,
                        ManagedFunctionWritebackAutoConfiguration.class,
                        AsyncTaskRuntimeAutoConfiguration.class,
                        TodoPersistenceAutoConfiguration.class,
                        ExternalAutomationTaskContractAutoConfiguration.class,
                        ExternalAutomationRuntimeAutoConfiguration.class, ExternalAutomationInvocationHandlersAutoConfiguration.class
                ))
                .withBean(io.saasforge.managedfunction.port.ManagedFunctionRouteRepository.class,
                        ExternalAutomationAutoConfigurationTest::explicitTestRoutes)
                .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
                .withBean(ExternalSiteAccountRepository.class, () -> mock(ExternalSiteAccountRepository.class))
                .withBean(ExternalAuthChallengeRepository.class, () -> mock(ExternalAuthChallengeRepository.class))
                .withBean(SqlSessionFactory.class, () -> mock(SqlSessionFactory.class))
                .withBean(TodoItemMapper.class, () -> mock(TodoItemMapper.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(RedissonClient.class, () -> mock(RedissonClient.class))
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
                .withUserConfiguration(TransactionManagementConfiguration.class);
    }
}
