package io.saasforge.credential.core;

import io.saasforge.credential.adapter.crypto.CredentialMaterialCodec;
import io.saasforge.credential.adapter.crypto.CredentialTlsIdentityFactory;
import io.saasforge.credential.adapter.crypto.KeyringCredentialCipher;
import io.saasforge.credential.adapter.crypto.TypedCredentialMaterialValidator;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.core.service.RegisteredCredentialConsumers;
import io.saasforge.credential.port.CredentialConsumerAuthorizationPort;
import io.saasforge.credential.testsupport.CredentialTestContexts;
import io.saasforge.credential.testsupport.MemoryCredentialBindingRepository;
import io.saasforge.credential.testsupport.MemoryCredentialRepository;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

class CredentialCompositeAccessTest {
    private final CredentialScope scope=new CredentialScope(10L,20L);
    private final URI target=URI.create("https://partner.example/send");
    private final AtomicReference<Instant> now=new AtomicReference<>(Instant.parse("2026-11-06T00:00:00Z"));
    private final Clock clock=mock(Clock.class);
    private final AtomicLong ids=new AtomicLong(1000);
    private final List<String> locks=new ArrayList<>();
    private final MemoryCredentialRepository records=spy(new MemoryCredentialRepository());
    private final MemoryCredentialBindingRepository bindings=spy(new MemoryCredentialBindingRepository());
    private final CredentialConsumerRef consumer=new CredentialConsumerRef("TEST_RESOURCE",42L);
    private final CredentialManagementService management;
    private final CredentialAccessService access;
    private final CredentialBinding first,second;
    CredentialCompositeAccessTest() {
        when(clock.instant()).thenAnswer(call->now.get());when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        doAnswer(call->{locks.add("R"+call.getArgument(1));return call.callRealMethod();}).when(records).findForUpdate(any(),any());
        doAnswer(call->{locks.add("B"+call.getArgument(1));return call.callRealMethod();}).when(bindings).findForUpdate(any(),any());
        var cipher=new KeyringCredentialCipher(Map.of("v1",new byte[32]),"v1");var codec=new CredentialMaterialCodec(new JsonMapper());var uow=MemoryCredentialRepository.directTransactions();
        management=new CredentialManagementService(records,cipher,codec,uow,ids::incrementAndGet,clock,new TypedCredentialMaterialValidator(new CredentialTlsIdentityFactory(clock)));
        var providers=new RegisteredCredentialConsumers(List.of(new CredentialConsumerAuthorizationPort() {
            @Override public String consumerType(){return "TEST_RESOURCE";}
            @Override public void authorizeBinding(SecurityContext context,BindCredentialCommand command){ }
            @Override public void authorizeUnbinding(SecurityContext context,CredentialBinding binding){ }
            @Override public void authorizeUse(CredentialUseContext context,CredentialBinding binding){locks.add("C");}
        }));
        var bindingService=new CredentialBindingService(records,bindings,providers,uow,ids::incrementAndGet,clock);
        var a=management.create(user(),new CreateCredentialCommand(scope,"a","First",new CredentialMaterial.ApiKey("synthetic-first"),null));
        var b=management.create(user(),new CreateCredentialCommand(scope,"b","Second",new CredentialMaterial.ApiKey("synthetic-second"),null));
        first=bindingService.bind(user(),new BindCredentialCommand(scope,a.id(),consumer,"PRIMARY",target,CredentialAuthenticationScheme.API_KEY,null,Set.of(),null));
        second=bindingService.bind(user(),new BindCredentialCommand(scope,b.id(),consumer,"TLS",target,CredentialAuthenticationScheme.API_KEY,null,Set.of(),null));
        access=new CredentialAccessService(records,bindings,providers,cipher,codec,uow,ids::incrementAndGet,clock);locks.clear();
    }
    @Test void admitsBothMaterialsWithOnePermitAndLocksAllRootsThenBindingsBeforeAnyConsumer() {
        try(var bundle=access.openMaterials(List.of(request(second),request(first)))) {
            assertThat(locks).containsExactly("R"+first.credentialId(),"R"+second.credentialId(),"B"+first.id(),"B"+second.id(),"C","C");
            assertThat(((CredentialMaterial.ApiKey)bundle.entry(first.id()).material()).key()).isEqualTo("synthetic-first");
            assertThat(bundle.toString()).doesNotContain("synthetic-first","synthetic-second");
            locks.clear();bundle.permit().consume();
            assertThat(locks).containsExactly("R"+first.credentialId(),"R"+second.credentialId(),"B"+first.id(),"B"+second.id(),"C","C");
            assertThat(bindings.logs()).filteredOn(log->log.phase().equals("DISPATCH_ADMITTED")).hasSize(2)
                    .allSatisfy(log->assertThat(log.permitId()).isEqualTo(bundle.permit().id()));
            assertThatThrownBy(()->bundle.permit().consume()).hasMessageContaining("CREDENTIAL_PERMIT_CONSUMED");
        }
    }
    @Test void revokingEitherMaterialPreventsEveryDispatchAdmission() {
        try(var bundle=access.openMaterials(List.of(request(first),request(second)))) {
            management.changeStatus(user(),scope,second.credentialId(),0,CredentialStatus.REVOKED);
            assertThatThrownBy(()->bundle.permit().consume()).hasMessageContaining("CREDENTIAL_");
            assertThat(bindings.logs()).noneMatch(log->log.phase().equals("DISPATCH_ADMITTED"));
        }
    }
    @Test void expiryDuringFinalFactPersistenceStillCannotYieldAUsableDispatchPermit() {
        try(var bundle=access.openMaterials(List.of(request(first),request(second)))) {
            doAnswer(call->{var log=(io.saasforge.credential.core.model.CredentialUseLog)call.getArgument(0);
                if(log.phase().equals("DISPATCH_ADMITTED"))now.set(now.get().plusSeconds(61));return call.callRealMethod();}).when(bindings).appendUseLog(any());
            assertThatThrownBy(()->bundle.permit().consume()).hasMessageContaining("CREDENTIAL_PERMIT_EXPIRED");
        }
    }
    @Test void scopeAndDuplicateBindingRejectionCannotYieldAnyMaterialAndExpiryNeverExtends() {
        assertThatThrownBy(()->access.openMaterials(List.of(request(first),request(first)))).hasMessageContaining("CREDENTIAL_");
        var foreign=new CredentialUseContext(CredentialTestContexts.user(new CredentialScope(11L,20L)),consumer,"TLS",target,now.get().plusSeconds(300),"request:composite",0);
        assertThatThrownBy(()->access.openMaterials(List.of(request(first),new CredentialAccessService.MaterialRequest(foreign,second.id())))).hasMessageContaining("CREDENTIAL_");
        try(var bundle=access.openMaterials(List.of(request(first),request(second)))) {
            assertThat(bundle.permit().expiresAt()).isEqualTo(now.get().plusSeconds(60));now.set(now.get().plusSeconds(61));
            assertThatThrownBy(()->bundle.permit().consume()).hasMessageContaining("CREDENTIAL_PERMIT_EXPIRED");
        }
    }
    private SecurityContext user(){return CredentialTestContexts.user(scope);}
    private CredentialAccessService.MaterialRequest request(CredentialBinding binding){
        return new CredentialAccessService.MaterialRequest(new CredentialUseContext(user(),consumer,binding.purpose(),target,now.get().plusSeconds(300),"request:composite",0),binding.id());
    }
}
