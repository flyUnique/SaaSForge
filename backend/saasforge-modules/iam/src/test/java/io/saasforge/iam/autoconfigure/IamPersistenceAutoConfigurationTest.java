package io.saasforge.iam.autoconfigure;

import io.saasforge.iam.adapter.persistence.mybatis.access.IamRolePermissionMapper;
import io.saasforge.iam.adapter.persistence.mybatis.access.IamRoleDataScopeMapper;
import io.saasforge.iam.adapter.persistence.mybatis.access.IamRoleUserQueryMapper;
import io.saasforge.iam.adapter.persistence.mybatis.access.IamUserRoleMapper;
import io.saasforge.iam.adapter.persistence.mybatis.apikey.IamApiKeyMapper;
import io.saasforge.iam.adapter.persistence.mybatis.apikey.IamApiKeyPermissionMapper;
import io.saasforge.iam.adapter.persistence.mybatis.app.IamAppClientMapper;
import io.saasforge.iam.adapter.persistence.mybatis.app.IamAppMapper;
import io.saasforge.iam.adapter.persistence.mybatis.app.IamTenantAppMapper;
import io.saasforge.iam.adapter.persistence.mybatis.initialization.IamTenantAppInitializationExecutionMapper;
import io.saasforge.iam.adapter.persistence.mybatis.initialization.IamTenantAppInitializationTemplateMapper;
import io.saasforge.iam.adapter.persistence.mybatis.initialization.IamTenantAppInitializationTemplateVersionMapper;
import io.saasforge.iam.application.ApiKeyApplicationService;
import io.saasforge.iam.application.ApiKeyTokenService;
import io.saasforge.iam.adapter.persistence.mybatis.menu.IamMenuMapper;
import io.saasforge.iam.adapter.persistence.mybatis.organization.IamOrgMemberMapper;
import io.saasforge.iam.adapter.persistence.mybatis.organization.IamOrgUnitMapper;
import io.saasforge.iam.adapter.persistence.mybatis.organization.IamOrganizationQueryMapper;
import io.saasforge.iam.adapter.persistence.mybatis.organization.IamPositionMapper;
import io.saasforge.iam.adapter.persistence.mybatis.permission.IamPermissionMapper;
import io.saasforge.iam.adapter.persistence.mybatis.role.IamRoleMapper;
import io.saasforge.iam.adapter.persistence.mybatis.scope.IamDataScopeMapper;
import io.saasforge.iam.adapter.persistence.mybatis.tenant.IamTenantMapper;
import io.saasforge.iam.adapter.persistence.mybatis.tenant.IamUserTenantMapper;
import io.saasforge.iam.adapter.persistence.mybatis.user.IamUserMapper;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.application.IamAuthorizationService;
import io.saasforge.iam.application.IamMenuService;
import io.saasforge.iam.application.IamTenantAppInitializationService;
import io.saasforge.iam.application.IamTenantManagementService;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.iam.port.IamAccessInvalidationPort;
import io.saasforge.iam.port.IamApiKeyRepository;
import io.saasforge.iam.port.IamAppClientRepository;
import io.saasforge.iam.port.IamAppRepository;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRepository;
import io.saasforge.iam.port.IamMenuRepository;
import io.saasforge.iam.port.IamOrganizationRepository;
import io.saasforge.iam.port.IamTenantRepository;
import io.saasforge.iam.port.IamUserTenantRepository;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.PasswordHasher;
import io.saasforge.retention.port.RetentionTenantProvider;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class IamPersistenceAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(IamPersistenceAutoConfiguration.class))
            .withBean(SqlSessionFactory.class, () -> mock(SqlSessionFactory.class))
            .withBean(IamTenantMapper.class, () -> mock(IamTenantMapper.class))
            .withBean(IamUserTenantMapper.class, () -> mock(IamUserTenantMapper.class))
            .withBean(IamUserMapper.class, () -> mock(IamUserMapper.class))
            .withBean(IamRoleMapper.class, () -> mock(IamRoleMapper.class))
            .withBean(IamPermissionMapper.class, () -> mock(IamPermissionMapper.class))
            .withBean(IamDataScopeMapper.class, () -> mock(IamDataScopeMapper.class))
            .withBean(IamMenuMapper.class, () -> mock(IamMenuMapper.class))
            .withBean(IamOrgUnitMapper.class, () -> mock(IamOrgUnitMapper.class))
            .withBean(IamPositionMapper.class, () -> mock(IamPositionMapper.class))
            .withBean(IamOrgMemberMapper.class, () -> mock(IamOrgMemberMapper.class))
            .withBean(IamOrganizationQueryMapper.class, () -> mock(IamOrganizationQueryMapper.class))
            .withBean(IamUserRoleMapper.class, () -> mock(IamUserRoleMapper.class))
            .withBean(IamRoleUserQueryMapper.class, () -> mock(IamRoleUserQueryMapper.class))
            .withBean(IamRolePermissionMapper.class, () -> mock(IamRolePermissionMapper.class))
            .withBean(IamRoleDataScopeMapper.class, () -> mock(IamRoleDataScopeMapper.class))
            .withBean(IamApiKeyMapper.class, () -> mock(IamApiKeyMapper.class))
            .withBean(IamApiKeyPermissionMapper.class, () -> mock(IamApiKeyPermissionMapper.class))
            .withBean(IamAppClientMapper.class, () -> mock(IamAppClientMapper.class))
            .withBean(IamTenantAppMapper.class, () -> mock(IamTenantAppMapper.class))
            .withBean(IamAppMapper.class, () -> mock(IamAppMapper.class))
            .withBean(io.saasforge.iam.adapter.persistence.mybatis.initialization.IamInitializationPublicationMapper.class,
                    () -> mock(io.saasforge.iam.adapter.persistence.mybatis.initialization.IamInitializationPublicationMapper.class))
            .withBean(
                    IamTenantAppInitializationTemplateMapper.class,
                    () -> mock(IamTenantAppInitializationTemplateMapper.class)
            )
            .withBean(
                    IamTenantAppInitializationTemplateVersionMapper.class,
                    () -> mock(IamTenantAppInitializationTemplateVersionMapper.class)
            )
            .withBean(
                    IamTenantAppInitializationExecutionMapper.class,
                    () -> mock(IamTenantAppInitializationExecutionMapper.class)
            )
            .withBean(AppContextResolver.class, () -> appId -> new AppContext(appId, "app-" + appId, "App " + appId, 0L));

    @Test void nativeRuntimeRepositoryUsesTheRegisteredSharedCacheGateway() {
        var policyChecks = new java.util.concurrent.atomic.AtomicInteger();
        initializedContextRunner()
                .withConfiguration(AutoConfigurations.of(io.saasforge.cache.autoconfigure.CacheCoreAutoConfiguration.class, IamContentCacheAutoConfiguration.class))
                .withBean(java.time.Clock.class, java.time.Clock::systemUTC)
                .withBean(io.saasforge.cache.core.CachePolicyResolver.class, () -> (code, scope) -> {
                    policyChecks.incrementAndGet();
                    return new io.saasforge.cache.core.ResolvedCachePolicy(io.saasforge.cache.core.CachePolicy.off(), "test");
                })
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(io.saasforge.cache.core.CacheSceneRegistry.class).require("metadata-iam-initialization-template-content").defaultPolicy().mode())
                            .isEqualTo(io.saasforge.cache.core.CacheMode.LOCAL);
                    assertThat(context.getBean(io.saasforge.iam.core.initialization.IamTenantAppInitializationRepository.class).findExactVersion(1L, 2L, 3L)).isEmpty();
                    assertThat(policyChecks).hasValue(1);
                });
    }

    @Test
    void refusesTenantManagementAssemblyWithoutExplicitInitializationTrigger() {
        contextRunner.run(context -> assertThat(context).hasFailed());
    }

    @Test
    void registersIamRepositoriesAndServices() {
        initializedContextRunner().run(context -> {
            assertThat(context).hasSingleBean(IamTenantRepository.class);
            assertThat(context).hasSingleBean(RetentionTenantProvider.class);
            assertThat(context).hasSingleBean(io.saasforge.retention.port.RetentionAppProvider.class);
            assertThat(context).hasSingleBean(IamUserTenantRepository.class);
            assertThat(context).hasSingleBean(IamUserRepository.class);
            assertThat(context).hasSingleBean(IamOrganizationRepository.class);
            assertThat(context).hasSingleBean(IamMenuRepository.class);
            assertThat(context).hasSingleBean(IamAccessRepository.class);
            assertThat(context).hasSingleBean(IamAccessInvalidationPort.class);
            assertThat(context).hasSingleBean(IamApiKeyRepository.class);
            assertThat(context).hasSingleBean(IamAppClientRepository.class);
            assertThat(context).hasSingleBean(IamAppRepository.class);
            assertThat(context).hasSingleBean(IamTenantAppInitializationRepository.class);
            assertThat(context).hasSingleBean(PasswordHasher.class);
            assertThat(context).hasSingleBean(ApiKeyTokenService.class);
            assertThat(context).hasSingleBean(IamTenantService.class);
            assertThat(context).hasSingleBean(IamTenantAppInitializationService.class);
            assertThat(context).hasSingleBean(IamTenantManagementService.class);
            assertThat(context).hasSingleBean(IamAuthenticationService.class);
            assertThat(context).hasSingleBean(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class);
            assertThat(context).hasSingleBean(ApiKeyApplicationService.class);
            assertThat(context).hasSingleBean(IamAuthorizationService.class);
            assertThat(context).hasSingleBean(IamMenuService.class);
            assertThat(context).hasSingleBean(io.saasforge.iam.application.IamRoleMenuPermissionService.class);
            assertThat(context).hasSingleBean(io.saasforge.iam.port.IamRolePermissionCatalog.class);
        });
    }

    @Test
    void backsOffWhenCustomBeansExist() {
        IamAuthorizationService customAuthorizationService = new IamAuthorizationService(org.mockito.Mockito.mock(IamAccessRepository.class));

        initializedContextRunner()
                .withBean(IamAuthorizationService.class, () -> customAuthorizationService)
                .run(context -> assertThat(context).getBean(IamAuthorizationService.class).isSameAs(customAuthorizationService));
    }

    @Test
    void injectsCustomAccessInvalidationPortIntoManagementService() {
        IamAccessInvalidationPort customInvalidationPort = mock(IamAccessInvalidationPort.class);

        initializedContextRunner()
                .withBean(IamAccessInvalidationPort.class, () -> customInvalidationPort)
                .run(context -> assertThat(ReflectionTestUtils.getField(
                        context.getBean(io.saasforge.iam.application.IamAccessManagementService.class),
                        "invalidationPort"
                )).isSameAs(customInvalidationPort));
    }

    @Test
    void assemblesInitializationWithTheSharedInvalidationPortAndTransactionManager() {
        var invalidation = mock(IamAccessInvalidationPort.class);
        var manager = mock(org.springframework.transaction.PlatformTransactionManager.class);
        initializedContextRunner()
                .withBean(IamAccessInvalidationPort.class, () -> invalidation)
                .withBean(org.springframework.transaction.PlatformTransactionManager.class, () -> manager)
                .run(context -> {
                    var service = context.getBean(IamTenantAppInitializationService.class);
                    assertThat(ReflectionTestUtils.getField(service, "invalidation")).isSameAs(invalidation);
                    var transactions = (org.springframework.transaction.support.TransactionOperations)
                            ReflectionTestUtils.getField(service, "transactions");
                    var status = mock(org.springframework.transaction.TransactionStatus.class);
                    org.mockito.Mockito.when(manager.getTransaction(org.mockito.ArgumentMatchers.any())).thenReturn(status);
                    transactions.executeWithoutResult(ignored -> { });
                    org.mockito.Mockito.verify(manager).commit(status);
                });
    }

    private ApplicationContextRunner initializedContextRunner() {
        return contextRunner.withBean(io.saasforge.iam.port.IamTenantAppInitializationTrigger.class,
                () -> mock(io.saasforge.iam.port.IamTenantAppInitializationTrigger.class));
    }
}
