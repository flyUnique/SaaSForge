package io.saasforge.sandbox.application.config;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.sandbox.port.SandboxConfigurationRepository;
import io.saasforge.sandbox.provider.SandboxProviderRegistry;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SandboxConfigurationInstallationServiceTest {
    record Fixture(NativeMetadataOwner owner, SandboxConfigurationInstallationService.Content content) { }
    static Stream<Fixture> fixtures() {
        return Stream.of(new NativeMetadataOwner(MetadataScope.APP,21L,null),new NativeMetadataOwner(MetadataScope.APP,22L,null),new NativeMetadataOwner(MetadataScope.GLOBAL,null,null))
                .flatMap(owner->Stream.of(
                        new Fixture(owner,new SandboxConfigurationInstallationService.Template("template",3,
                                "{\"runtimeContract\":\"saasforge-sandbox-runtime-v1\",\"runtimeFamily\":\"PYTHON\"}",true)),
                        new Fixture(owner,new SandboxConfigurationInstallationService.Profile("profile",3,600,false,true,true))));
    }
    @ParameterizedTest @MethodSource("fixtures")
    void preparationIsPureWithExplicitOwnershipAndCompleteDefinition(Fixture fixture) {
        var repository=mock(SandboxConfigurationRepository.class);var journal=mock(NativeInstallationJournal.class);
        var authority=mock(MetadataOwnerAuthorizationPort.class);
        when(authority.requireAllowed(any(),any(),anyString())).thenAnswer(call->
                new MetadataOwnerAuthorizationPort.Authorization(call.getArgument(1),null,true));
        var configurations=new SandboxConfigurationService(repository,()->900L,Clock.fixed(Instant.EPOCH,ZoneOffset.UTC),mock(SandboxProviderRegistry.class),transactions());
        var service=new SandboxConfigurationInstallationService(repository,configurations,authority,journal);
        var app=fixture.owner().appId()==null?21L:fixture.owner().appId();var original=context(app);
        var before=service.inspect(original,fixture.owner(),fixture.content());
        var prepared=service.prepare(original,fixture.owner(),new NativeInstallationReference(800L,1,"a".repeat(64)),fixture.content());
        assertThat(prepared.owner()).isEqualTo(fixture.owner());assertThat(prepared.content()).isEqualTo(fixture.content());
        assertThat(prepared.operationTenantId()).isEqualTo(original.tenantId());
        assertThat(service.projection(before).content()).isNull();
        verify(repository,never()).upsertTemplate(any(),any());verify(repository,never()).upsertProfile(any(),any());
        verify(repository,never()).upsertProviderRoute(any(),any());verify(journal,never()).append(any(),any());
        assertThatThrownBy(()->service.prepare(original,new NativeMetadataOwner(MetadataScope.TENANT,app,12L),
                new NativeInstallationReference(801L,1,"b".repeat(64)),fixture.content())).isInstanceOf(RuntimeException.class);
    }
    static SecurityContext context(long app) {
        return new SecurityContext(new TenantContext(11L,"operations","ADMIN","Operations",1L),new AppContext(app,"app"+app,"App",1L),
                new SecurityActor(PrincipalType.SYS_USER,1L,"operator","INTERNAL"),Set.of("SUPER_ADMIN"),
                Set.of("sandbox:config:read","sandbox:config:manage"),List.of(),"sandbox-installation").withSessionId(77L);
    }    private static org.springframework.transaction.support.TransactionOperations transactions() {
        return new org.springframework.transaction.support.TransactionOperations() {
            @Override public <T> T execute(org.springframework.transaction.support.TransactionCallback<T> action) {
                return action.doInTransaction(new org.springframework.transaction.support.SimpleTransactionStatus());
            }
        };
    }

}
