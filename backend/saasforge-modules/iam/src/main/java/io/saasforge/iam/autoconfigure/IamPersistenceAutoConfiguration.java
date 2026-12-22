package io.saasforge.iam.autoconfigure;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.iam.adapter.persistence.mybatis.access.IamRoleDataScopeMapper;
import io.saasforge.iam.adapter.persistence.mybatis.access.IamRolePermissionMapper;
import io.saasforge.iam.adapter.persistence.mybatis.access.IamRoleUserQueryMapper;
import io.saasforge.iam.adapter.persistence.mybatis.access.IamUserRoleMapper;
import io.saasforge.iam.adapter.persistence.mybatis.apikey.IamApiKeyMapper;
import io.saasforge.iam.adapter.persistence.mybatis.apikey.IamApiKeyPermissionMapper;
import io.saasforge.iam.adapter.persistence.mybatis.apikey.MybatisPlusIamApiKeyRepository;
import io.saasforge.iam.adapter.persistence.mybatis.app.IamAppClientMapper;
import io.saasforge.iam.adapter.persistence.mybatis.app.IamAppMapper;
import io.saasforge.iam.adapter.persistence.mybatis.app.IamTenantAppMapper;
import io.saasforge.iam.adapter.persistence.mybatis.app.MybatisPlusIamAppClientRepository;
import io.saasforge.iam.adapter.persistence.mybatis.app.MybatisPlusIamAppRepository;
import io.saasforge.iam.adapter.persistence.mybatis.access.MybatisPlusIamAccessRepository;
import io.saasforge.iam.adapter.persistence.mybatis.initialization.IamTenantAppInitializationExecutionMapper;
import io.saasforge.iam.adapter.persistence.mybatis.initialization.IamTenantAppInitializationTemplateMapper;
import io.saasforge.iam.adapter.persistence.mybatis.initialization.IamTenantAppInitializationTemplateVersionMapper;
import io.saasforge.iam.adapter.persistence.mybatis.initialization.MybatisPlusIamTenantAppInitializationRepository;
import io.saasforge.iam.adapter.persistence.mybatis.menu.IamMenuMapper;
import io.saasforge.iam.adapter.persistence.mybatis.menu.MybatisPlusIamMenuRepository;
import io.saasforge.iam.adapter.persistence.mybatis.organization.IamOrgMemberMapper;
import io.saasforge.iam.adapter.persistence.mybatis.organization.IamOrgUnitMapper;
import io.saasforge.iam.adapter.persistence.mybatis.organization.IamOrganizationQueryMapper;
import io.saasforge.iam.adapter.persistence.mybatis.organization.IamPositionMapper;
import io.saasforge.iam.adapter.persistence.mybatis.organization.MybatisPlusIamOrganizationRepository;
import io.saasforge.iam.adapter.persistence.mybatis.permission.IamPermissionMapper;
import io.saasforge.iam.adapter.persistence.mybatis.permission.MybatisIamPermissionCatalog;
import io.saasforge.iam.adapter.persistence.mybatis.role.IamRoleMapper;
import io.saasforge.iam.adapter.persistence.mybatis.scope.IamDataScopeMapper;
import io.saasforge.iam.adapter.persistence.mybatis.tenant.IamTenantMapper;
import io.saasforge.iam.adapter.persistence.mybatis.tenant.IamUserTenantMapper;
import io.saasforge.iam.adapter.persistence.mybatis.tenant.MybatisPlusIamTenantRepository;
import io.saasforge.iam.adapter.persistence.mybatis.tenant.MybatisPlusIamUserTenantRepository;
import io.saasforge.iam.adapter.persistence.mybatis.user.IamUserMapper;
import io.saasforge.iam.adapter.persistence.mybatis.user.MybatisPlusIamUserRepository;
import io.saasforge.iam.adapter.retention.IamRetentionTenantProvider;
import io.saasforge.iam.adapter.retention.IamRetentionAppProvider;
import io.saasforge.iam.adapter.security.password.BCryptPasswordHasher;
import io.saasforge.iam.application.ApiKeyApplicationService;
import io.saasforge.iam.application.ApiKeyTokenService;
import io.saasforge.iam.application.IamAccessManagementService;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.application.IamAuthorizationService;
import io.saasforge.iam.application.IamPermissionCatalog;
import io.saasforge.iam.application.IamMenuService;
import io.saasforge.iam.application.IamEmployeeManagementService;
import io.saasforge.iam.application.IamOrganizationManagementService;
import io.saasforge.iam.application.IamRoleDetailQueryService;
import io.saasforge.iam.application.IamTenantAppInitializationService;
import io.saasforge.iam.application.IamTenantManagementService;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.iam.application.IamUserManagementService;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.iam.port.IamAccessInvalidationPort;
import io.saasforge.iam.port.IamApiKeyRepository;
import io.saasforge.iam.port.IamAppClientRepository;
import io.saasforge.iam.port.IamAppRepository;
import io.saasforge.iam.port.IamMenuRepository;
import io.saasforge.iam.port.IamOrganizationRepository;
import io.saasforge.iam.port.IamTenantRepository;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRepository;
import io.saasforge.iam.port.IamTenantAppInitializationTrigger;
import io.saasforge.iam.port.IamUserTenantRepository;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.PasswordHasher;
import io.saasforge.retention.port.RetentionTenantProvider;
import io.saasforge.retention.port.RetentionAppProvider;
import io.saasforge.security.AppContextResolver;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = MybatisPlusAutoConfiguration.class)
@ConditionalOnClass({
        SqlSessionFactory.class,
        IamTenantMapper.class,
        IamUserTenantMapper.class,
        IamUserMapper.class,
        IamUserRoleMapper.class,
        IamRoleUserQueryMapper.class,
        IamOrgUnitMapper.class,
        IamPositionMapper.class,
        IamOrgMemberMapper.class,
        IamOrganizationQueryMapper.class,
        IamRoleMapper.class,
        IamPermissionMapper.class,
        IamMenuMapper.class,
        IamDataScopeMapper.class,
        IamApiKeyMapper.class,
        IamApiKeyPermissionMapper.class,
        IamAppClientMapper.class,
        IamTenantAppMapper.class,
        IamAppMapper.class,
        io.saasforge.iam.adapter.persistence.mybatis.initialization.IamInitializationPublicationMapper.class,
        IamTenantAppInitializationTemplateMapper.class,
        IamTenantAppInitializationTemplateVersionMapper.class,
        IamTenantAppInitializationExecutionMapper.class
})
@ConditionalOnBean(SqlSessionFactory.class)
public class IamPersistenceAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean({
            IamUserMapper.class,
            IamTenantMapper.class,
            IamUserTenantMapper.class,
            IamUserRoleMapper.class,
            IamRoleUserQueryMapper.class,
            IamOrgUnitMapper.class,
            IamPositionMapper.class,
            IamOrgMemberMapper.class,
            IamOrganizationQueryMapper.class,
            IamRoleMapper.class,
            IamPermissionMapper.class,
            IamMenuMapper.class,
            IamDataScopeMapper.class,
            IamRolePermissionMapper.class,
            IamRoleDataScopeMapper.class,
            IamApiKeyMapper.class,
            IamApiKeyPermissionMapper.class,
            IamAppClientMapper.class,
            IamTenantAppMapper.class,
            IamAppMapper.class,
            io.saasforge.iam.adapter.persistence.mybatis.initialization.IamInitializationPublicationMapper.class,
        IamTenantAppInitializationTemplateMapper.class,
            IamTenantAppInitializationTemplateVersionMapper.class,
            IamTenantAppInitializationExecutionMapper.class
    })
    public static MapperScannerConfigurer iamMapperScannerConfigurer() {
        MapperScannerConfigurer configurer = new MapperScannerConfigurer();
        configurer.setBasePackage("io.saasforge.iam.adapter.persistence.mybatis");
        configurer.setAnnotationClass(Mapper.class);
        return configurer;
    }

    @Bean
    @ConditionalOnMissingBean(IamTenantRepository.class)
    public IamTenantRepository iamTenantRepository(IamTenantMapper tenantMapper) {
        return new MybatisPlusIamTenantRepository(tenantMapper);
    }

    @Bean
    @ConditionalOnMissingBean(RetentionAppProvider.class)
    public RetentionAppProvider retentionAppProvider(IamAppMapper appMapper) {
        return new IamRetentionAppProvider(appMapper);
    }

    @Bean
    @ConditionalOnMissingBean(RetentionTenantProvider.class)
    public RetentionTenantProvider retentionTenantProvider(IamTenantMapper tenantMapper) {
        return new IamRetentionTenantProvider(tenantMapper);
    }

    @Bean
    @ConditionalOnMissingBean(IamUserTenantRepository.class)
    public IamUserTenantRepository iamUserTenantRepository(IamUserTenantMapper userTenantMapper) {
        return new MybatisPlusIamUserTenantRepository(userTenantMapper);
    }

    @Bean
    @ConditionalOnMissingBean(IamUserRepository.class)
    public IamUserRepository iamUserRepository(IamUserMapper userMapper) {
        return new MybatisPlusIamUserRepository(userMapper);
    }

    @Bean
    @ConditionalOnMissingBean(IamOrganizationRepository.class)
    public IamOrganizationRepository iamOrganizationRepository(
            IamOrgUnitMapper orgUnitMapper,
            IamPositionMapper positionMapper,
            IamOrgMemberMapper orgMemberMapper,
            IamOrganizationQueryMapper queryMapper
    ) {
        return new MybatisPlusIamOrganizationRepository(orgUnitMapper, positionMapper, orgMemberMapper, queryMapper);
    }

    @Bean
    @ConditionalOnMissingBean(IamMenuRepository.class)
    public IamMenuRepository iamMenuRepository(IamMenuMapper menuMapper) {
        return new MybatisPlusIamMenuRepository(menuMapper);
    }

    @Bean
    @ConditionalOnMissingBean(IamAccessRepository.class)
    public IamAccessRepository iamAccessRepository(
            IamUserMapper userMapper,
            IamUserRoleMapper userRoleMapper,
            IamRoleMapper roleMapper,
            IamPermissionMapper permissionMapper,
            IamRolePermissionMapper rolePermissionMapper,
            IamDataScopeMapper dataScopeMapper,
            IamRoleDataScopeMapper roleDataScopeMapper,
            IamRoleUserQueryMapper roleUserQueryMapper,
            IamOrgMemberMapper orgMemberMapper
    ) {
        return new MybatisPlusIamAccessRepository(
                userMapper,
                userRoleMapper,
                roleMapper,
                permissionMapper,
                rolePermissionMapper,
                dataScopeMapper,
                roleDataScopeMapper,
                roleUserQueryMapper,
                orgMemberMapper
        );
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.iam.application.IamPermissionBindingCatalog.class)
    public io.saasforge.iam.application.IamPermissionBindingCatalog iamPermissionBindingCatalog(IamPermissionMapper mapper) {
        return new io.saasforge.iam.adapter.persistence.mybatis.permission.MybatisIamPermissionBindingCatalog(mapper);
    }

    @Bean
    @ConditionalOnMissingBean(IamPermissionCatalog.class)
    public IamPermissionCatalog iamPermissionCatalog(IamPermissionMapper permissionMapper) {
        return new MybatisIamPermissionCatalog(permissionMapper);
    }

    @Bean
    @ConditionalOnMissingBean(IamTenantAppInitializationRepository.class)
    public IamTenantAppInitializationRepository iamTenantAppInitializationRepository(
            IamTenantAppInitializationTemplateMapper templateMapper,
            IamTenantAppInitializationTemplateVersionMapper versionMapper,
            IamTenantAppInitializationExecutionMapper executionMapper,
            io.saasforge.iam.adapter.persistence.mybatis.initialization.IamInitializationPublicationMapper publications,
            ObjectProvider<ObjectMapper> objectMapper,
            ObjectProvider<io.saasforge.cache.adapter.metadata.NativeMetadataContentCache> contentCache
    ) {
        return new MybatisPlusIamTenantAppInitializationRepository(
                templateMapper,
                versionMapper,
                executionMapper,
                objectMapper.getIfAvailable(ObjectMapper::new),
                publications,
                contentCache.getIfAvailable()
        );
    }

    @Bean
    @ConditionalOnMissingBean(IamTenantAppInitializationService.class)
    public IamTenantAppInitializationService iamTenantAppInitializationService(
            IamTenantAppInitializationRepository repository,
            IamAccessRepository accessRepository,
            IamAccessInvalidationPort invalidation,
            @org.springframework.context.annotation.Lazy org.springframework.transaction.PlatformTransactionManager transactions
    ) {
        return new IamTenantAppInitializationService(
                repository,
                accessRepository,
                MybatisPlusIdGenerator::nextId,
                java.time.Clock.systemUTC(),
                new org.springframework.transaction.support.TransactionTemplate(transactions),
                invalidation
        );
    }

    @Bean
    @ConditionalOnMissingBean(IamAccessInvalidationPort.class)
    public IamAccessInvalidationPort iamAccessInvalidationPort() {
        return IamAccessInvalidationPort.uncached();
    }

    @Bean
    @ConditionalOnMissingBean(IamApiKeyRepository.class)
    public IamApiKeyRepository iamApiKeyRepository(
            IamApiKeyMapper apiKeyMapper,
            IamApiKeyPermissionMapper apiKeyPermissionMapper
    ) {
        return new MybatisPlusIamApiKeyRepository(apiKeyMapper, apiKeyPermissionMapper);
    }

    @Bean
    @ConditionalOnMissingBean(IamAppClientRepository.class)
    public IamAppClientRepository iamAppClientRepository(
            IamAppClientMapper appClientMapper,
            IamTenantAppMapper tenantAppMapper
    ) {
        return new MybatisPlusIamAppClientRepository(appClientMapper, tenantAppMapper);
    }

    @Bean
    @ConditionalOnMissingBean(IamAppRepository.class)
    public IamAppRepository iamAppRepository(
            IamAppMapper appMapper,
            IamTenantAppMapper tenantAppMapper
    ) {
        return new MybatisPlusIamAppRepository(appMapper, tenantAppMapper);
    }

    @Bean
    @ConditionalOnMissingBean(PasswordHasher.class)
    public PasswordHasher passwordHasher() {
        return new BCryptPasswordHasher();
    }

    @Bean
    @ConditionalOnMissingBean(ApiKeyTokenService.class)
    public ApiKeyTokenService apiKeyTokenService(
            @Value("${saasforge.security.api-key.pepper:change-me-local-development-api-key-pepper}") String pepper
    ) {
        return new ApiKeyTokenService(pepper);
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class)
    public io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort metadataOwnerAuthorizationPort(
            IamAuthenticationService authentication, IamAppRepository apps, IamAccessRepository permissions) {
        return new io.saasforge.iam.application.MetadataOwnerAuthorizationService(authentication, apps, permissions);
    }

    @Bean
    @ConditionalOnMissingBean(IamAuthenticationService.class)
    public IamAuthenticationService iamAuthenticationService(
            IamTenantService tenantService,
            IamUserRepository userRepository,
            IamUserTenantRepository membershipRepository,
            IamAccessRepository accessRepository,
            PasswordHasher passwordHasher
    ) {
        return new IamAuthenticationService(
                tenantService,
                userRepository,
                membershipRepository,
                accessRepository,
                passwordHasher
        );
    }

    @Bean
    @ConditionalOnMissingBean(IamUserManagementService.class)
    public IamUserManagementService iamUserManagementService(
            IamTenantService tenantService,
            IamUserRepository userRepository,
            IamUserTenantRepository membershipRepository,
            PasswordHasher passwordHasher
    ) {
        return new IamUserManagementService(tenantService, userRepository, membershipRepository, passwordHasher);
    }

    @Bean
    @ConditionalOnMissingBean(IamOrganizationManagementService.class)
    public IamOrganizationManagementService iamOrganizationManagementService(
            IamOrganizationRepository organizationRepository,
            IamUserRepository userRepository,
            IamUserTenantRepository membershipRepository
    ) {
        return new IamOrganizationManagementService(organizationRepository, userRepository, membershipRepository);
    }

    @Bean
    @ConditionalOnMissingBean(IamEmployeeManagementService.class)
    public IamEmployeeManagementService iamEmployeeManagementService(
            IamUserManagementService userManagementService,
            IamOrganizationManagementService organizationManagementService,
            IamAccessRepository accessRepository,
            IamOrganizationRepository organizationRepository,
            IamUserRepository userRepository,
            IamUserTenantRepository membershipRepository
    ) {
        return new IamEmployeeManagementService(
                userManagementService,
                organizationManagementService,
                accessRepository,
                organizationRepository,
                userRepository,
                membershipRepository
        );
    }

    @Bean
    @ConditionalOnMissingBean(IamAccessManagementService.class)
    public IamAccessManagementService iamAccessManagementService(
            IamAccessRepository accessRepository,
            IamAccessInvalidationPort invalidationPort
    ) {
        return new IamAccessManagementService(accessRepository, invalidationPort);
    }

    @Bean
    @ConditionalOnMissingBean(IamRoleDetailQueryService.class)
    public IamRoleDetailQueryService iamRoleDetailQueryService(
            IamAccessRepository accessRepository,
            IamOrganizationRepository organizationRepository
    ) {
        return new IamRoleDetailQueryService(accessRepository, organizationRepository);
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.iam.port.IamRolePermissionCatalog.class)
    public io.saasforge.iam.port.IamRolePermissionCatalog iamRolePermissionCatalog() {
        return (context, area) -> java.util.List.of();
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.iam.application.IamRoleMenuPermissionService.class)
    public io.saasforge.iam.application.IamRoleMenuPermissionService iamRoleMenuPermissionService(
            IamAccessRepository repository, io.saasforge.iam.port.IamRolePermissionCatalog catalog,
            IamAccessInvalidationPort invalidation, io.saasforge.security.AuthorizationPort authorization) {
        return new io.saasforge.iam.application.IamRoleMenuPermissionService(
                repository, catalog, invalidation, authorization, java.time.Clock.systemUTC());
    }

    @Bean
    @ConditionalOnMissingBean(ApiKeyApplicationService.class)
    public ApiKeyApplicationService apiKeyApplicationService(
            IamTenantService tenantService,
            IamUserRepository userRepository,
            IamUserTenantRepository membershipRepository,
            IamAccessRepository accessRepository,
            IamApiKeyRepository apiKeyRepository,
            ApiKeyTokenService tokenService,
            AppContextResolver appContextResolver
    ) {
        return new ApiKeyApplicationService(
                tenantService,
                userRepository,
                membershipRepository,
                accessRepository,
                apiKeyRepository,
                tokenService,
                appContextResolver
        );
    }

    @Bean
    @ConditionalOnMissingBean(IamTenantManagementService.class)
    public IamTenantManagementService iamTenantManagementService(
            IamTenantRepository tenantRepository,
            IamAppRepository appRepository,
            IamUserTenantRepository membershipRepository,
            IamUserRepository userRepository,
            IamOrganizationRepository organizationRepository,
            IamAccessRepository accessRepository,
            IamAccessManagementService accessManagementService,
            IamOrganizationManagementService organizationManagementService,
            IamTenantAppInitializationTrigger initializationTrigger,
            java.util.List<io.saasforge.iam.port.IamTenantDeletionGuard> deletionGuards
    ) {
        return new IamTenantManagementService(
                tenantRepository,
                appRepository,
                membershipRepository,
                userRepository,
                organizationRepository,
                accessRepository,
                accessManagementService,
                organizationManagementService,
                initializationTrigger,
                deletionGuards,
                MybatisPlusIdGenerator::nextId,
                java.time.Clock.systemUTC()
        );
    }

    @Bean
    @ConditionalOnMissingBean(IamTenantService.class)
    public IamTenantService iamTenantService(IamTenantRepository tenantRepository) {
        return new IamTenantService(tenantRepository);
    }

    @Bean
    @ConditionalOnMissingBean(IamAuthorizationService.class)
    public IamAuthorizationService iamAuthorizationService(IamAccessRepository accessRepository) {
        return new IamAuthorizationService(accessRepository);
    }

    @Bean
    @ConditionalOnMissingBean(IamMenuService.class)
    public IamMenuService iamMenuService(IamMenuRepository menuRepository) {
        return new IamMenuService(menuRepository);
    }
}
