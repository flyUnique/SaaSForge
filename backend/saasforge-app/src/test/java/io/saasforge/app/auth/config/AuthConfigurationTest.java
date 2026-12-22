package io.saasforge.app.auth.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.auth.client.AppClientResolver;
import io.saasforge.app.auth.otp.LoginAttemptTokenService;
import io.saasforge.app.auth.otp.OtpLoginApplicationService;
import io.saasforge.app.auth.token.AuthProperties;
import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.app.auth.token.TenantSelectionTokenService;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.port.IamAppClientRepository;
import io.saasforge.verification.application.VerificationApplicationService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class AuthConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(AuthConfiguration.class)
            .withBean(ObjectMapper.class, ObjectMapper::new);

    private final ApplicationContextRunner resolverContextRunner = new ApplicationContextRunner()
            .withUserConfiguration(AuthConfiguration.class)
            .withBean(AuthTokenService.class, () -> mock(AuthTokenService.class))
            .withBean(TenantSelectionTokenService.class, () -> mock(TenantSelectionTokenService.class));

    @Test
    void fullLoginAssemblyUsesTokenIamAndSessionPortsWithoutConditionsOnItsOwnBeans() {
        contextRunner.withUserConfiguration(SysUserLoginConfiguration.class)
                .withBean(IamAuthenticationService.class, () -> mock(IamAuthenticationService.class))
                .withBean(RefreshSessionService.class, () -> mock(RefreshSessionService.class))
                .run(context -> assertThat(context).hasSingleBean(io.saasforge.app.auth.application.SysUserLoginIssuanceService.class));
    }

    @Test
    void registersOtpLoginApplicationServiceWhenVerificationAndIamAreAvailable() {
        contextRunner
                .withPropertyValues("saasforge.auth.otp-login-secret=otp-login-test-secret-with-at-least-32-bytes")
                .withBean(VerificationApplicationService.class, () -> mock(VerificationApplicationService.class))
                .withBean(IamAuthenticationService.class, () -> mock(IamAuthenticationService.class))
                .withBean(RefreshSessionService.class, () -> mock(RefreshSessionService.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(LoginAttemptTokenService.class);
                    assertThat(context).hasSingleBean(OtpLoginApplicationService.class);
                });
    }

    @Test
    void skipsOtpLoginApplicationServiceWhenVerificationIsUnavailable() {
        contextRunner
                .withBean(IamAuthenticationService.class, () -> mock(IamAuthenticationService.class))
                .run(context -> assertThat(context).doesNotHaveBean(OtpLoginApplicationService.class));
    }

    @Test
    void registersIamOnlyContextResolverAndRegistryWithoutBusinessCustomerPolicy() {
        contextRunner.withBean(IamAuthenticationService.class, () -> mock(IamAuthenticationService.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(io.saasforge.authsession.application.RefreshPrincipalContextRegistry.class);
                    assertThat(context).hasSingleBean(io.saasforge.authsession.port.RefreshPrincipalContextResolver.class);
                    assertThat(context.getBean(io.saasforge.authsession.port.RefreshPrincipalContextResolver.class).principalType())
                            .isEqualTo(io.saasforge.security.PrincipalType.SYS_USER);
                });
    }

    @Test
    void registersSysUserContextResolverAfterRealIamAutoConfiguration() {
        var runner = new ApplicationContextRunner()
                .withConfiguration(org.springframework.boot.autoconfigure.AutoConfigurations.of(
                        io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration.class,
                        AuthConfiguration.class))
                .withBean(io.saasforge.iam.port.IamTenantAppInitializationTrigger.class,
                        () -> mock(io.saasforge.iam.port.IamTenantAppInitializationTrigger.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(org.apache.ibatis.session.SqlSessionFactory.class,
                        () -> mock(org.apache.ibatis.session.SqlSessionFactory.class))
                .withBean(io.saasforge.security.AppContextResolver.class, () -> appId -> {
                    if (!Long.valueOf(1L).equals(appId)) throw new IllegalArgumentException("test App unavailable");
                    return new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L);
                });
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
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(IamAuthenticationService.class);
            assertThat(context).hasSingleBean(io.saasforge.authsession.application.RefreshPrincipalContextRegistry.class);
            assertThat(context).hasSingleBean(io.saasforge.authsession.port.RefreshPrincipalContextResolver.class);
            var resolver = context.getBean(io.saasforge.authsession.port.RefreshPrincipalContextResolver.class);
            assertThat(resolver).isInstanceOf(io.saasforge.app.auth.adapter.IamRefreshPrincipalContextResolver.class);
            assertThat(resolver.principalType()).isEqualTo(io.saasforge.security.PrincipalType.SYS_USER);
            assertThat(org.springframework.test.util.ReflectionTestUtils.getField(resolver, "authentication"))
                    .isSameAs(context.getBean(IamAuthenticationService.class));
        });
    }

    @Test
    void rejectsMissingOrWeakOtpLoginSecret() {
        AuthProperties properties = new AuthProperties();
        assertThatThrownBy(properties::otpLoginSecret).isInstanceOf(IllegalArgumentException.class);

        properties.setOtpLoginSecret("too-short");
        assertThatThrownBy(properties::otpLoginSecret).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void registersAppClientResolverWhenIamAppClientRepositoryIsAvailable() {
        resolverContextRunner
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(IamAppClientRepository.class, () -> mock(IamAppClientRepository.class))
                .run(context -> assertThat(context).hasSingleBean(AppClientResolver.class));
    }

    @Test
    void skipsAppClientResolverWhenIamAppClientRepositoryIsUnavailable() {
        contextRunner.run(context -> assertThat(context).doesNotHaveBean(AppClientResolver.class));
    }

    @Test
    void skipsAppClientResolverWhenObjectMapperIsUnavailable() {
        resolverContextRunner
                .withBean(IamAppClientRepository.class, () -> mock(IamAppClientRepository.class))
                .run(context -> assertThat(context).doesNotHaveBean(AppClientResolver.class));
    }

    private static <T> ApplicationContextRunner withMockMapper(ApplicationContextRunner runner, Class<T> mapperType) {
        return runner.withBean(mapperType, () -> mock(mapperType));
    }
}
