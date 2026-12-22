package io.saasforge.credential.adapter.persistence;

import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialBindingMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialUseLogMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.MybatisCredentialBindingRepository;
import io.saasforge.credential.adapter.persistence.mybatis.oauth.MybatisOAuthAttemptRepository;
import io.saasforge.credential.adapter.persistence.mybatis.oauth.MybatisOAuthRepository;
import io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthAuthorizationAttemptMapper;
import io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthClientRegistrationMapper;
import io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthConnectionMapper;
import io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthRefreshGrantMapper;
import io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthTokenOperationMapper;
import io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthTokenSetMapper;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.oauth.model.OAuthAuthorizationAttempt;
import io.saasforge.credential.core.oauth.model.OAuthClientConfiguration;
import io.saasforge.credential.core.oauth.model.OAuthClientRegistration;
import io.saasforge.credential.core.oauth.model.OAuthConnection;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.testsupport.CredentialPostgresFixture;
import io.saasforge.credential.testsupport.OAuthAuthorizationFixture;
import io.saasforge.credential.testsupport.OAuthTestFixture;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OAuthAttemptRepositoryPostgresTest {
    @Test void storesScopedEvidenceAndEncryptedMaterialAndConsumesCompletionOnce() throws Exception {
        try(var pg=new CredentialPostgresFixture();var threads=Executors.newFixedThreadPool(2)) {
            var f=fixture(pg);
            var started=f.start();
            assertThat(f.attempts.find(new CredentialScope(11L,20L),started.attemptId(),false)).isEmpty();
            assertThat(f.attempts.find(new CredentialScope(10L,21L),started.attemptId(),false)).isEmpty();
            assertThatThrownBy(()->f.attempts.find(f.base.scope,started.attemptId(),true)).hasMessageContaining("TRANSACTION_REQUIRED");
            var callback=f.callback(started);
            var candidate=f.attempt(started.attemptId());
            assertThat(candidate.proofs().callbackProofHash()).isNotNull();
            assertThat(candidate.proofs().code().ciphertext()).doesNotContain("synthetic-code");
            var start=new CountDownLatch(1);
            var a=threads.submit(()-> { start.await(); return f.service.complete(started.attemptId(),started.browserProof(),callback.callbackProof()); });
            var b=threads.submit(()-> { start.await(); return f.service.complete(started.attemptId(),started.browserProof(),callback.callbackProof()); });
            start.countDown();
            assertThat(a.get(10,TimeUnit.SECONDS).errorCode()).isNull();
            assertThat(b.get(10,TimeUnit.SECONDS).errorCode()).isNull();
            assertThat(f.base.operationStates()).containsExactly("PREPARED");
            assertThat(f.base.queued).hasSize(1);
            var accepted=f.attempt(started.attemptId());
            assertThat(accepted.status()).isEqualTo(OAuthAuthorizationAttempt.Status.ACCEPTED);
            assertThat(accepted.requestedBy()).isEqualTo(101L); assertThat(accepted.sessionId()).isEqualTo(901L);
            assertThat(pg.transactions.required(()->f.attempts.update(candidate.terminal(OAuthAuthorizationAttempt.Status.FAILED,
                    "OAUTH_TEST_FAILURE","test-attempt-write:1",f.base.clock.instant()),candidate.versionNo()))).isFalse();
            assertThat(f.attempt(started.attemptId()).status()).isEqualTo(OAuthAuthorizationAttempt.Status.ACCEPTED);
            assertThat(pg.jdbc.queryForObject("select count(*) from pg_constraint where contype='f'",Integer.class)).isZero();
        }
    }

    @Test void sessionQuotaIsAtomicAcrossTwoDifferentOAuthClients() throws Exception {
        try(var pg=new CredentialPostgresFixture();var threads=Executors.newFixedThreadPool(6)) {
            var f=fixture(pg);
            var connections=new ArrayList<Long>();
            for(int i=0;i<3;i++) connections.add(f.addConnection("first-client-"+i));
            connections.addAll(otherClient(pg,f));
            var request=new OAuthAuthorizationAttempt.Request(Set.of("read"),Set.of(),null,OAuthClientConfiguration.ResponseMode.QUERY);
            var start=new CountDownLatch(1);
            var submitted=connections.stream().map(id->threads.submit(()-> {
                start.await(); return f.service.start(f.user(),id,0,request,"https://console.example");
            })).toList();
            start.countDown(); int accepted=0; int rejected=0;
            for(var future:submitted) {
                try { future.get(15,TimeUnit.SECONDS); accepted++; }
                catch(ExecutionException failure) {
                    assertThat(failure.getCause()).isInstanceOf(CredentialException.class).hasMessageContaining("OAUTH_SESSION_ATTEMPT_LIMIT"); rejected++;
                }
            }
            assertThat(accepted).isEqualTo(5); assertThat(rejected).isEqualTo(1);
            assertThat(pg.jdbc.queryForObject("select count(*) from oauth_authorization_attempt where app_id=10 and tenant_id=20 and session_id=901",Long.class)).isEqualTo(5);
        }
    }
    private static OAuthAuthorizationFixture fixture(CredentialPostgresFixture pg) {
        var oauth=new MybatisOAuthRepository(pg.sql.getMapper(OAuthClientRegistrationMapper.class),pg.sql.getMapper(OAuthConnectionMapper.class),
                pg.sql.getMapper(OAuthRefreshGrantMapper.class),pg.sql.getMapper(OAuthTokenSetMapper.class),pg.sql.getMapper(OAuthTokenOperationMapper.class),new JsonMapper(),new io.saasforge.credential.adapter.maintenance.JdbcCredentialEnvelopeStore(pg.jdbc));
        var bindings=new MybatisCredentialBindingRepository(pg.sql.getMapper(CredentialBindingMapper.class),pg.sql.getMapper(CredentialUseLogMapper.class),new JsonMapper());
        var base=OAuthTestFixture.authorizationCode(pg.records,bindings,oauth,pg.transactions,Set.of("read"),Set.of("read","write"));
        return new OAuthAuthorizationFixture(base,new MybatisOAuthAttemptRepository(pg.sql.getMapper(OAuthAuthorizationAttemptMapper.class),new JsonMapper(),new io.saasforge.credential.adapter.maintenance.JdbcCredentialEnvelopeStore(pg.jdbc)),pg.transactions);
    }
    private static List<Long> otherClient(CredentialPostgresFixture pg,OAuthAuthorizationFixture f) {
        var root=f.base.management.create(f.user(),new CreateCredentialCommand(f.base.scope,"other-oauth-client","Other OAuth client",
                new CredentialMaterial.OAuth2Client(CredentialMaterial.ClientAuthentication.CLIENT_SECRET_BASIC,"synthetic-other-client",null),null));
        Long registrationId=f.base.ids.incrementAndGet();
        var c=f.base.oauth.registration(f.base.scope,f.base.credentialId,false).orElseThrow().configuration();
        var config=new OAuthClientConfiguration(c.issuer(),"other-client",c.grantType(),c.clientAuthentication(),new OAuthClientConfiguration.Endpoints(
                c.endpoints().authorization(),c.endpoints().token(),null,f.browser.callbackUri(registrationId)),c.allowedScopes(),c.allowedAudiences(),c.tokenPolicy(),c.authorizationPolicy());
        return pg.transactions.required(()-> {
            pg.records.findForUpdate(f.base.scope,root.id()).orElseThrow();
            var actor=MetadataMaintenanceActor.from(f.user()); var now=f.base.clock.instant();
            f.base.oauth.insertRegistration(new OAuthClientRegistration(registrationId,f.base.scope,root.id(),config,1,0,actor,now,actor,now));
            var result=new ArrayList<Long>();
            for(int i=0;i<3;i++) {
                Long id=f.base.ids.incrementAndGet(); result.add(id);
                f.base.oauth.insertConnection(new OAuthConnection(id,f.base.scope,root.id(),registrationId,"other-"+i,Set.of(),Set.of(),null,
                        OAuthConnection.Status.PENDING_AUTHORIZATION,1,null,null,0,actor,now,actor,now));
            }
            return result;
        });
    }
}
