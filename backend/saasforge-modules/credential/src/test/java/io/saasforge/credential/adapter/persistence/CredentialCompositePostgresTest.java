package io.saasforge.credential.adapter.persistence;

import io.saasforge.credential.adapter.crypto.CredentialMaterialCodec;
import io.saasforge.credential.adapter.crypto.CredentialTlsIdentityFactory;
import io.saasforge.credential.adapter.crypto.KeyringCredentialCipher;
import io.saasforge.credential.adapter.crypto.TypedCredentialMaterialValidator;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialBindingMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialUseLogMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.MybatisCredentialBindingRepository;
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
import io.saasforge.credential.testsupport.CredentialPostgresFixture;
import io.saasforge.credential.testsupport.CredentialTestContexts;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import java.net.URI;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CredentialCompositePostgresTest {
    @Test void reversedConcurrentRequestsSerializeAndRevocationCannotPartiallyAdmitABundle() throws Exception {
        try(var pg=new CredentialPostgresFixture();var pool=Executors.newFixedThreadPool(2)) {
            var scope=new CredentialScope(1L,1L);var user=CredentialTestContexts.user(scope);var clock=Clock.systemUTC();var ids=new AtomicLong(50000);
            var cipher=new KeyringCredentialCipher(Map.of("v1",new byte[32]),"v1");var codec=new CredentialMaterialCodec(new JsonMapper());
            var management=new CredentialManagementService(pg.records,cipher,codec,pg.transactions,ids::incrementAndGet,clock,new TypedCredentialMaterialValidator(new CredentialTlsIdentityFactory(clock)));
            var bindings=new MybatisCredentialBindingRepository(pg.sql.getMapper(CredentialBindingMapper.class),pg.sql.getMapper(CredentialUseLogMapper.class),new JsonMapper());
            var providers=new RegisteredCredentialConsumers(List.of(new FixtureProvider()));
            var service=new CredentialBindingService(pg.records,bindings,providers,pg.transactions,ids::incrementAndGet,clock);
            var access=new CredentialAccessService(pg.records,bindings,providers,cipher,codec,pg.transactions,ids::incrementAndGet,clock);
            var consumer=new CredentialConsumerRef("PG_BUNDLE",77L);var target=URI.create("https://partner.example/api");
            var a=management.create(user,new CreateCredentialCommand(scope,"a","A",new CredentialMaterial.ApiKey("synthetic-a"),null));
            var b=management.create(user,new CreateCredentialCommand(scope,"b","B",new CredentialMaterial.ApiKey("synthetic-b"),null));
            var first=service.bind(user,new BindCredentialCommand(scope,a.id(),consumer,"PRIMARY",target,CredentialAuthenticationScheme.API_KEY,null,Set.of(),null));
            var second=service.bind(user,new BindCredentialCommand(scope,b.id(),consumer,"TLS",target,CredentialAuthenticationScheme.API_KEY,null,Set.of(),null));
            var start=new CountDownLatch(1);
            var futures=java.util.stream.IntStream.range(0,2).mapToObj(index->pool.submit(()->{
                assertThat(start.await(5,TimeUnit.SECONDS)).isTrue();
                var system=SecurityContext.systemExecution(user.tenantContext(),user.appContext(),"trace","job:bundle-"+index);
                var left=request(system,index==0?first:second,target,clock);var right=request(system,index==0?second:first,target,clock);
                try(var bundle=access.openMaterials(List.of(left,right))){bundle.permit().consume();}
                return true;
            })).toList();start.countDown();
            for(var future:futures)assertThat(future.get(15,TimeUnit.SECONDS)).isTrue();
            assertThat(pg.jdbc.queryForObject("select count(*) from credential_use_log where admission_phase='DISPATCH_ADMITTED' and actor_type='SYSTEM' and actor_id is null",Integer.class)).isEqualTo(4);
            assertThat(pg.jdbc.queryForObject("select count(distinct permit_id) from credential_use_log where admission_phase='DISPATCH_ADMITTED'",Integer.class)).isEqualTo(2);
            try(var bundle=access.openMaterials(List.of(request(user,first,target,clock),request(user,second,target,clock)))) {
                management.changeStatus(user,scope,b.id(),0,CredentialStatus.REVOKED);
                assertThatThrownBy(()->bundle.permit().consume()).hasMessageContaining("CREDENTIAL_INACTIVE");
                assertThat(pg.jdbc.queryForObject("select count(*) from credential_use_log where permit_id=? and admission_phase='DISPATCH_ADMITTED'",Integer.class,bundle.permit().id())).isZero();
                assertThat(pg.jdbc.queryForObject("select count(*) from credential_use_log where permit_id=? and admission_phase='DENIED'",Integer.class,bundle.permit().id())).isEqualTo(2);
            }
            var other=CredentialTestContexts.user(new CredentialScope(2L,1L));
            management.create(other,new CreateCredentialCommand(new CredentialScope(2L,1L),"a","Other App A",new CredentialMaterial.ApiKey("other-app"),null));
            assertThatThrownBy(()->access.openMaterials(List.of(request(other,first,target,clock),request(other,second,target,clock)))).hasMessageContaining("CREDENTIAL_BINDING_NOT_FOUND");
            assertThat(pg.jdbc.queryForObject("select count(*) from credential_use_log where app_id=2",Integer.class)).isZero();
        }
    }
    private static CredentialAccessService.MaterialRequest request(SecurityContext context,CredentialBinding binding,URI target,Clock clock) {
        String source=context.executionReference()==null?"request:bundle":context.executionReference();
        return new CredentialAccessService.MaterialRequest(new CredentialUseContext(context,binding.consumer(),binding.purpose(),target,clock.instant().plusSeconds(30),source,0),binding.id());
    }
    private static final class FixtureProvider implements CredentialConsumerAuthorizationPort {
        @Override public String consumerType(){return "PG_BUNDLE";}
        @Override public void authorizeBinding(SecurityContext context,BindCredentialCommand command){ }
        @Override public void authorizeUnbinding(SecurityContext context,CredentialBinding binding){ }
        @Override public void authorizeUse(CredentialUseContext context,CredentialBinding binding){ }
    }
}
