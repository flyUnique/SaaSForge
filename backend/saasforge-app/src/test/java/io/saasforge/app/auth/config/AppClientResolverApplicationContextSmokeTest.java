package io.saasforge.app.auth.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.auth.client.AppClientResolver;
import io.saasforge.app.security.AppContextResolverConfiguration;
import io.saasforge.iam.adapter.persistence.mybatis.access.IamRoleDataScopeMapper;
import io.saasforge.iam.adapter.persistence.mybatis.access.IamRolePermissionMapper;
import io.saasforge.iam.adapter.persistence.mybatis.access.IamRoleUserQueryMapper;
import io.saasforge.iam.adapter.persistence.mybatis.access.IamUserRoleMapper;
import io.saasforge.iam.adapter.persistence.mybatis.apikey.IamApiKeyMapper;
import io.saasforge.iam.adapter.persistence.mybatis.apikey.IamApiKeyPermissionMapper;
import io.saasforge.iam.adapter.persistence.mybatis.app.IamAppClientMapper;
import io.saasforge.iam.adapter.persistence.mybatis.app.IamAppMapper;
import io.saasforge.iam.adapter.persistence.mybatis.app.MybatisPlusIamAppClientRepository;
import io.saasforge.iam.adapter.persistence.mybatis.app.IamTenantAppMapper;
import io.saasforge.iam.adapter.persistence.mybatis.initialization.IamTenantAppInitializationExecutionMapper;
import io.saasforge.iam.adapter.persistence.mybatis.initialization.IamTenantAppInitializationTemplateMapper;
import io.saasforge.iam.adapter.persistence.mybatis.initialization.IamTenantAppInitializationTemplateVersionMapper;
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
import io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration;
import io.saasforge.iam.port.IamAppClientRepository;
import io.saasforge.security.AppContextResolver;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AppClientResolverApplicationContextSmokeTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    IamPersistenceAutoConfiguration.class,
                    AppContextResolverConfiguration.class,
                    AuthConfiguration.class
            ))
            .withBean(io.saasforge.iam.port.IamTenantAppInitializationTrigger.class,
                        () -> mock(io.saasforge.iam.port.IamTenantAppInitializationTrigger.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(SqlSessionFactory.class, () -> mock(SqlSessionFactory.class))
            .withBean(io.saasforge.iam.adapter.persistence.mybatis.initialization.IamInitializationPublicationMapper.class,
                    () -> mock(io.saasforge.iam.adapter.persistence.mybatis.initialization.IamInitializationPublicationMapper.class))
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
            .withBean(IamAppMapper.class, () -> mock(IamAppMapper.class))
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
            .withBean(IamTenantAppMapper.class, () -> mock(IamTenantAppMapper.class));

    @Test
    void registersResolverWithProductionIamAppClientRepository() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(IamAppClientRepository.class);
            assertThat(context.getBean(IamAppClientRepository.class))
                    .isInstanceOf(MybatisPlusIamAppClientRepository.class);
            assertThat(context).hasSingleBean(AppClientResolver.class);
            assertThat(context).hasSingleBean(AppContextResolver.class);
        });
    }
}
