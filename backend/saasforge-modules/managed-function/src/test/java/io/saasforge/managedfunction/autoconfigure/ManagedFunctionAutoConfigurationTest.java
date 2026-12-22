package io.saasforge.managedfunction.autoconfigure;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenService;
import io.saasforge.managedfunction.adapter.async.TaskScopedManagedFunctionAsyncInvocationSupport;
import io.saasforge.managedfunction.adapter.persistence.InMemoryManagedFunctionRouteRepository;
import io.saasforge.managedfunction.adapter.persistence.mybatis.MybatisManagedFunctionRouteRepository;
import io.saasforge.managedfunction.application.ManagedFunctionRouteBootstrap;
import io.saasforge.managedfunction.application.ManagedFunctionRoutePublisher;
import io.saasforge.managedfunction.application.ManagedFunctionRouteSource;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.managedfunction.application.ManagedFunctionSessionControllerRegistry;
import io.saasforge.managedfunction.domain.ManagedFunctionSessionRoutingType;
import io.saasforge.managedfunction.port.ManagedFunctionControlPlaneProfileResolver;
import io.saasforge.managedfunction.port.ManagedFunctionControlPlaneCredentialResolver;
import io.saasforge.managedfunction.adapter.session.aliyun.AliyunFcSessionController;
import io.saasforge.managedfunction.adapter.session.aliyun.AliyunFcSessionApiFactory;
import io.saasforge.managedfunction.port.ManagedFunctionRouteRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import java.util.Base64;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class ManagedFunctionAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(ManagedFunctionAutoConfiguration.class)
            .withBean(ManagedFunctionRouteRepository.class, InMemoryManagedFunctionRouteRepository::new);

    @Test
    void loadsAutoConfiguration() {
        runner.run(context -> assertThat(context)
                .hasNotFailed()
                .hasSingleBean(ManagedFunctionRouteSource.class)
                .hasSingleBean(ManagedFunctionRouteBootstrap.class)
                .hasSingleBean(ManagedFunctionRoutePublisher.class)
                .hasSingleBean(ManagedFunctionSessionControllerRegistry.class)
                .hasSingleBean(ManagedFunctionControlPlaneProfileResolver.class));
    }

    @Test
    void defaultRuntimeDoesNotRegisterExampleDefinitionsOrExecutors() {
        runner.run(context -> assertThat(context).hasNotFailed()
                .doesNotHaveBean(io.saasforge.managedfunction.adapter.local.DemoEchoFunctionDefinitionProvider.class)
                .doesNotHaveBean(io.saasforge.managedfunction.adapter.local.DemoEchoLocalExecutor.class));
    }

    @Test
    void registersAliyunSessionControllerOnlyWhenCredentialResolverIsAvailable() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        ManagedFunctionAutoConfiguration.class,
                        ManagedFunctionSessionAutoConfiguration.class
                ))
                .withBean(ManagedFunctionRouteRepository.class, InMemoryManagedFunctionRouteRepository::new)
                .withPropertyValues("saasforge.managed-function.bootstrap-from-config=false")
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .doesNotHaveBean(AliyunFcSessionApiFactory.class)
                        .doesNotHaveBean(AliyunFcSessionController.class));

        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        ManagedFunctionAutoConfiguration.class,
                        ManagedFunctionSessionAutoConfiguration.class
                ))
                .withBean(ManagedFunctionRouteRepository.class, InMemoryManagedFunctionRouteRepository::new)
                .withBean(ManagedFunctionControlPlaneCredentialResolver.class,
                        () -> mock(ManagedFunctionControlPlaneCredentialResolver.class))
                .withPropertyValues("saasforge.managed-function.bootstrap-from-config=false")
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(AliyunFcSessionApiFactory.class)
                        .hasSingleBean(AliyunFcSessionController.class));
    }

    @Test
    void retiredEnvironmentReferencesDoNotAssembleSessionControl() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        ManagedFunctionAutoConfiguration.class,
                        ManagedFunctionSessionAutoConfiguration.class
                ))
                .withBean(ManagedFunctionRouteRepository.class, InMemoryManagedFunctionRouteRepository::new)
                .withPropertyValues(
                        "saasforge.managed-function.bootstrap-from-config=false",
                        "saasforge.managed-function.control-plane-credentials.enabled=true",
                        "saasforge.managed-function.control-plane-credentials.references[test-fc].account-id=123456789",
                        "saasforge.managed-function.control-plane-credentials.references[test-fc].access-key-id-env=TEST_FC_KEY_ID",
                        "saasforge.managed-function.control-plane-credentials.references[test-fc].access-key-secret-env=TEST_FC_KEY_SECRET"
                )
                .run(context -> assertThat(context).hasNotFailed()
                        .doesNotHaveBean(ManagedFunctionControlPlaneCredentialResolver.class)
                        .doesNotHaveBean(AliyunFcSessionController.class));
    }

    @Test
    void assemblesAuthoritativeRoutesWithSchedulingEnabled() {
        runner.withUserConfiguration(SchedulingEnabledConfiguration.class)
                .withPropertyValues("saasforge.managed-function.bootstrap-from-config=false")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(ManagedFunctionRouteSource.class);
                    assertThat(context.getBean(ManagedFunctionRouteSource.class))
                            .isInstanceOf(io.saasforge.managedfunction.application.RepositoryManagedFunctionRouteSource.class);
                });
    }

    @Test
    void rejectsMissingPersistentRouteRepositoryWithoutImplicitFallback() {
        new ApplicationContextRunner().withUserConfiguration(ManagedFunctionAutoConfiguration.class)
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void usesMybatisRouteRepositoryWithDataSource() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        DataSourceAutoConfiguration.class,
                        DataSourceTransactionManagerAutoConfiguration.class,
                        MybatisPlusAutoConfiguration.class,
                        ManagedFunctionPersistenceAutoConfiguration.class,
                        ManagedFunctionAutoConfiguration.class,
                        ManagedFunctionAsyncAutoConfiguration.class,
                        ManagedFunctionWritebackAutoConfiguration.class
                ))
                .withPropertyValues(
                        "spring.datasource.url=jdbc:h2:mem:managed-function-context;MODE=PostgreSQL",
                        "spring.datasource.username=sa",
                        "spring.datasource.password=",
                        "saasforge.managed-function.bootstrap-from-config=false"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ManagedFunctionRouteRepository.class);
                    assertThat(context.getBean(ManagedFunctionRouteRepository.class))
                            .isInstanceOf(MybatisManagedFunctionRouteRepository.class);
                });
    }

    @Test
    void acceptsCustomAsyncSupportWithoutRegisteringAnAmbiguousLocalDefault() {
        var custom = mock(io.saasforge.managedfunction.application.ManagedFunctionService.AsyncInvocationSupport.class);
        asyncWritebackRunner()
                .withBean(io.saasforge.managedfunction.application.ManagedFunctionService.AsyncInvocationSupport.class, () -> custom)
                .withPropertyValues("saasforge.managed-function.writeback.base-url=https://api.example.test")
                .run(context -> {
                    assertThat(context).hasNotFailed()
                            .hasSingleBean(io.saasforge.managedfunction.application.ManagedFunctionService.class)
                            .doesNotHaveBean(io.saasforge.managedfunction.adapter.async.LocalAsyncInvocationSupport.class)
                            .doesNotHaveBean(TaskScopedManagedFunctionAsyncInvocationSupport.class);
                    assertThat(context.getBean(io.saasforge.managedfunction.application.ManagedFunctionService.AsyncInvocationSupport.class))
                            .isSameAs(custom);
                });
    }

    @Test
    void assemblesOnlyLocalAsyncSupportWhenRemoteWritebackIsNotConfigured() {
        asyncWritebackRunner().run(context -> assertThat(context).hasNotFailed()
                .hasSingleBean(io.saasforge.managedfunction.adapter.async.LocalAsyncInvocationSupport.class)
                .hasSingleBean(io.saasforge.managedfunction.application.ManagedFunctionService.AsyncInvocationSupport.class)
                .doesNotHaveBean(TaskScopedManagedFunctionAsyncInvocationSupport.class));
    }

    @Test
    void registersGenericTaskScopedAsyncInvocationSupportWhenWritebackIsConfigured() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        AsyncTaskRuntimeAutoConfiguration.class,
                        ManagedFunctionAutoConfiguration.class,
                        ManagedFunctionAsyncAutoConfiguration.class,
                        ManagedFunctionWritebackAutoConfiguration.class
                ))
                .withBean(ManagedFunctionRouteRepository.class, InMemoryManagedFunctionRouteRepository::new)
                .withBean(org.springframework.transaction.PlatformTransactionManager.class,
                        () -> mock(org.springframework.transaction.PlatformTransactionManager.class))
                .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
                .withBean(AsyncJobWritebackTokenService.class, () -> mock(AsyncJobWritebackTokenService.class))
                .withPropertyValues(
                        "saasforge.managed-function.bootstrap-from-config=false",
                        "saasforge.managed-function.writeback.base-url=https://api.example.test",
                        "saasforge.async-task.writeback-token.active-key-id=wb-v2",
                        "saasforge.async-task.writeback-token.keys[wb-v2]=" + base64Key()
                )
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(TaskScopedManagedFunctionAsyncInvocationSupport.class));
    }

    @Test
    void skipsGenericTaskScopedAsyncInvocationSupportWhenBaseUrlIsBlank() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        AsyncTaskRuntimeAutoConfiguration.class,
                        ManagedFunctionAutoConfiguration.class,
                        ManagedFunctionAsyncAutoConfiguration.class,
                        ManagedFunctionWritebackAutoConfiguration.class
                ))
                .withBean(ManagedFunctionRouteRepository.class, InMemoryManagedFunctionRouteRepository::new)
                .withBean(org.springframework.transaction.PlatformTransactionManager.class,
                        () -> mock(org.springframework.transaction.PlatformTransactionManager.class))
                .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
                .withBean(AsyncJobWritebackTokenService.class, () -> mock(AsyncJobWritebackTokenService.class))
                .withPropertyValues(
                        "saasforge.managed-function.bootstrap-from-config=false",
                        "saasforge.managed-function.writeback.base-url=",
                        "saasforge.async-task.writeback-token.active-key-id=wb-v2",
                        "saasforge.async-task.writeback-token.keys[wb-v2]=" + base64Key()
                )
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .doesNotHaveBean(TaskScopedManagedFunctionAsyncInvocationSupport.class));
    }

    @Test
    void externalAutomationPropertyDoesNotConfigureManagedFunctionWriteback() {
        asyncWritebackRunner()
                .withPropertyValues("saasforge.external-automation.writeback-base-url=https://api.example.test")
                .run(context -> {
                    assertThat(context).hasNotFailed()
                            .doesNotHaveBean(TaskScopedManagedFunctionAsyncInvocationSupport.class);
                    ManagedFunctionWritebackProperties properties = context.getBean(ManagedFunctionWritebackProperties.class);
                    assertThat(properties.isConfigured()).isFalse();
                    assertThatThrownBy(properties::requireBaseUri)
                            .isInstanceOf(IllegalArgumentException.class)
                            .hasMessageContaining("managed function writeback baseUrl must not be blank");
                });
    }

    @Test
    void configuresWritebackFromCurrentEnvironmentVariable() {
        asyncWritebackRunner()
                .withInitializer(context -> context.getEnvironment().getPropertySources().addFirst(
                        new SystemEnvironmentPropertySource("writebackTestEnvironment", Map.of(
                                "MANAGED_FUNCTION_WRITEBACK_BASE_URL", "https://api.example.test"
                        ))))
                .withPropertyValues(
                        "saasforge.managed-function.writeback.base-url=${MANAGED_FUNCTION_WRITEBACK_BASE_URL:}"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed()
                            .hasSingleBean(TaskScopedManagedFunctionAsyncInvocationSupport.class);
                    assertThat(context.getBean(ManagedFunctionWritebackProperties.class).requireBaseUri())
                            .hasToString("https://api.example.test");
                });
    }

    @Test
    void rejectsMalformedCurrentWritebackBaseUrl() {
        asyncWritebackRunner()
                .withPropertyValues("saasforge.managed-function.writeback.base-url=:: not a uri ::")
                .run(context -> assertThat(context).hasFailed());
    }

    private ApplicationContextRunner asyncWritebackRunner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        AsyncTaskRuntimeAutoConfiguration.class,
                        ManagedFunctionAutoConfiguration.class,
                        ManagedFunctionAsyncAutoConfiguration.class,
                        ManagedFunctionWritebackAutoConfiguration.class
                ))
                .withBean(ManagedFunctionRouteRepository.class, InMemoryManagedFunctionRouteRepository::new)
                .withBean(org.springframework.transaction.PlatformTransactionManager.class,
                        () -> mock(org.springframework.transaction.PlatformTransactionManager.class))
                .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
                .withBean(AsyncJobWritebackTokenService.class, () -> mock(AsyncJobWritebackTokenService.class))
                .withPropertyValues(
                        "saasforge.managed-function.bootstrap-from-config=false",
                        "saasforge.async-task.writeback-token.active-key-id=wb-v2",
                        "saasforge.async-task.writeback-token.keys[wb-v2]=" + base64Key()
                );
    }

    @Test
    void bindsDottedFunctionCodeWhenMapKeyUsesBracketNotation() {
        runner.withPropertyValues(
                        "saasforge.managed-function.logical-functions[external.site-operation].route-config-version=v1",
                        "saasforge.managed-function.logical-functions[external.site-operation].targets[0].code=direct-http",
                        "saasforge.managed-function.logical-functions[external.site-operation].targets[0].platform=GENERIC",
                        "saasforge.managed-function.logical-functions[external.site-operation].targets[0].transport=DIRECT_HTTP",
                        "saasforge.managed-function.logical-functions[external.site-operation].targets[0].session-routing-type=NONE",
                        "saasforge.managed-function.logical-functions[external.site-operation].targets[0].invocation-mode=SYNC",
                        "saasforge.managed-function.logical-functions[external.site-operation].targets[0].weight=1",
                        "saasforge.managed-function.logical-functions[external.site-operation].targets[0].enabled=true",
                        "saasforge.managed-function.logical-functions[external.site-operation].targets[0].endpoint=https://1.1.1.1/invoke",
                        "saasforge.managed-function.logical-functions[external.site-operation].targets[0].timeout=60s"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    ManagedFunctionProperties properties = context.getBean(ManagedFunctionProperties.class);
                    assertThatCode(() -> properties.targetSnapshots("external.site-operation"))
                            .doesNotThrowAnyException();
                    assertThat(properties.targetSnapshots("external.site-operation")).hasSize(1);
                    ManagedFunctionRouteRepository repository = context.getBean(ManagedFunctionRouteRepository.class);
                    assertThat(repository.findByAppIdAndFunctionCode(1L, "external.site-operation"))
                            .get()
                            .satisfies(route -> {
                                assertThat(route.scope()).isEqualTo(MetadataScope.GLOBAL);
                                assertThat(route.appId()).isNull();
                            });
                });
    }

    @Test
    void bindsCookieSessionRoutingFromConfiguration() {
        runner.withPropertyValues(
                        "saasforge.managed-function.logical-functions[sandbox.protocol.dispatch].route-config-version=v2",
                        "saasforge.managed-function.logical-functions[sandbox.protocol.dispatch].targets[0].code=direct-http",
                        "saasforge.managed-function.logical-functions[sandbox.protocol.dispatch].targets[0].platform=ALIYUN_FC",
                        "saasforge.managed-function.logical-functions[sandbox.protocol.dispatch].targets[0].transport=DIRECT_HTTP",
                        "saasforge.managed-function.logical-functions[sandbox.protocol.dispatch].targets[0].session-routing-type=COOKIE",
                        "saasforge.managed-function.logical-functions[sandbox.protocol.dispatch].targets[0].session-routing-key-name=FC_INSTANCE_KEY",
                        "saasforge.managed-function.logical-functions[sandbox.protocol.dispatch].targets[0].invocation-mode=SYNC",
                        "saasforge.managed-function.logical-functions[sandbox.protocol.dispatch].targets[0].weight=1",
                        "saasforge.managed-function.logical-functions[sandbox.protocol.dispatch].targets[0].enabled=true",
                        "saasforge.managed-function.logical-functions[sandbox.protocol.dispatch].targets[0].control-plane-profile-code=aliyun-sandbox",
                        "saasforge.managed-function.logical-functions[sandbox.protocol.dispatch].targets[0].region=cn-hongkong",
                        "saasforge.managed-function.logical-functions[sandbox.protocol.dispatch].targets[0].function-name=sandbox-runtime",
                        "saasforge.managed-function.logical-functions[sandbox.protocol.dispatch].targets[0].endpoint=https://1.1.1.1/invoke",
                        "saasforge.managed-function.logical-functions[sandbox.protocol.dispatch].targets[0].timeout=60s"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    ManagedFunctionProperties properties = context.getBean(ManagedFunctionProperties.class);
                    assertThat(properties.targetSnapshots("sandbox.protocol.dispatch")).singleElement()
                            .satisfies(target -> {
                                assertThat(target.sessionRouting().type())
                                        .isEqualTo(ManagedFunctionSessionRoutingType.COOKIE);
                                assertThat(target.sessionRouting().keyName()).isEqualTo("FC_INSTANCE_KEY");
                            });
                });
    }

    @Test
    void doesNotBindDottedFunctionCodeWhenMapKeyOmitsBracketNotation() {
        runner.withPropertyValues(
                        "saasforge.managed-function.logical-functions.external.site-operation.route-config-version=v1",
                        "saasforge.managed-function.logical-functions.external.site-operation.targets[0].code=direct-http",
                        "saasforge.managed-function.logical-functions.external.site-operation.targets[0].platform=GENERIC",
                        "saasforge.managed-function.logical-functions.external.site-operation.targets[0].transport=DIRECT_HTTP",
                        "saasforge.managed-function.logical-functions.external.site-operation.targets[0].session-routing-type=NONE",
                        "saasforge.managed-function.logical-functions.external.site-operation.targets[0].invocation-mode=SYNC",
                        "saasforge.managed-function.logical-functions.external.site-operation.targets[0].weight=1",
                        "saasforge.managed-function.logical-functions.external.site-operation.targets[0].enabled=true",
                        "saasforge.managed-function.logical-functions.external.site-operation.targets[0].endpoint=https://1.1.1.1/invoke",
                        "saasforge.managed-function.logical-functions.external.site-operation.targets[0].timeout=60s"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    ManagedFunctionProperties properties = context.getBean(ManagedFunctionProperties.class);
                    assertThatThrownBy(() -> properties.targetSnapshots("external.site-operation"))
                            .isInstanceOf(IllegalArgumentException.class)
                            .hasMessageContaining("logical function is not configured: external.site-operation");
                });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    static class SchedulingEnabledConfiguration {
    }

    private static String base64Key() {
        return Base64.getEncoder().encodeToString(new byte[32]);
    }
}
