package io.saasforge.credential.adapter.maintenance;

import io.saasforge.credential.adapter.crypto.CredentialMaterialCodec;
import io.saasforge.credential.adapter.crypto.CredentialTlsIdentityFactory;
import io.saasforge.credential.adapter.crypto.KeyringCredentialCipher;
import io.saasforge.credential.adapter.crypto.TypedCredentialMaterialValidator;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialPurpose;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.core.service.RotateCredentialCommand;
import io.saasforge.credential.core.service.CredentialEnvelopeMaintenanceService;
import io.saasforge.credential.testsupport.CredentialPostgresFixture;
import io.saasforge.credential.testsupport.CredentialTestContexts;
import io.saasforge.credential.port.CredentialLifecyclePort;
import io.saasforge.testsupport.ControlledHttpsIdentity;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CredentialEnvelopeMaintenancePostgresTest {
    @Test void independentWrapCasPreservesImmutableVersionAndScopeAndRetirementFencesCopiedEnvelopes() throws Exception {
        try(var pg=new CredentialPostgresFixture()) {
            var scope=new CredentialScope(1L,1L); var other=new CredentialScope(2L,1L); var user=CredentialTestContexts.user(scope);
            var ids=new AtomicLong(50000); var clock=Clock.systemUTC(); var codec=new CredentialMaterialCodec(new JsonMapper());
            var old=new KeyringCredentialCipher(Map.of("v1",new byte[32]),"v1");
            var management=new CredentialManagementService(pg.records,old,codec,pg.transactions,ids::incrementAndGet,clock,new TypedCredentialMaterialValidator(new CredentialTlsIdentityFactory(clock)));
            var root=management.create(user,new CreateCredentialCommand(scope,"key","Key",new CredentialMaterial.ApiKey("local-test-secret"),null));
            var alien=management.create(CredentialTestContexts.user(other),new CreateCredentialCommand(other,"key","Other",new CredentialMaterial.ApiKey("other-test-secret"),null));
            var snapshot=pg.records.secret(scope,root.id(),1).orElseThrow(); var version=pg.records.version(scope,root.id(),1).orElseThrow();
            byte[] nextKey=new byte[32]; nextKey[0]=1;
            var cipher=new KeyringCredentialCipher(Map.of("v1",new byte[32],"v2",nextKey),"v2");
            var store=new JdbcCredentialEnvelopeStore(pg.jdbc);
            var service=new CredentialEnvelopeMaintenanceService(store,cipher,pg.transactions,clock);
            verifyAllProtocolEnvelopeSlots(pg,service,cipher,store);
            assertThat(service.rewrap(scope,root.id(),"rewrap:test:1")).isEqualTo(1);
            assertThat(pg.records.secret(scope,root.id(),1).orElseThrow().envelope().keyVersion()).isEqualTo("v2");
            assertThat(pg.records.secret(other,alien.id(),1).orElseThrow().envelope().keyVersion()).isEqualTo("v1");
            assertThat(pg.records.version(scope,root.id(),1)).contains(version);
            assertThat(pg.records.find(scope,root.id())).contains(root);
            assertThat(service.platformKeyAssessment("v1").envelopes()).isEqualTo(1);
            assertThatThrownBy(()->service.retirePlatformKey("v1","key-retirement:test:1")).hasMessageContaining("CREDENTIAL_KEY_STILL_REFERENCED");
            assertThat(service.rewrap(other,alien.id(),"rewrap:test:2")).isEqualTo(1);
            assertThat(service.platformKeyAssessment("v1").envelopes()).isZero();
            assertThatThrownBy(()->service.retirePlatformKey("v1","key-retirement:too-early")).hasMessageContaining("CREDENTIAL_KEY_SNAPSHOTS_BUSY");
            var retirementService=new CredentialEnvelopeMaintenanceService(store,cipher,pg.transactions,Clock.offset(clock,java.time.Duration.ofSeconds(61)));
            try(var executor=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                var entered=new java.util.concurrent.CountDownLatch(1);var release=new java.util.concurrent.CountDownLatch(1);
                var reading=executor.submit(()->pg.transactions.required(()->{store.acquireKeyReadLease("v1");entered.countDown();try{release.await();}catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IllegalStateException(interrupted);}return null;}));
                assertThat(entered.await(5,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                var retirement=executor.submit(()->retirementService.retirePlatformKey("v1","key-retirement:test:1"));
                try {assertThatThrownBy(()->retirement.get(100,java.util.concurrent.TimeUnit.MILLISECONDS)).isInstanceOf(java.util.concurrent.TimeoutException.class);}
                finally {release.countDown();}
                reading.get(5,java.util.concurrent.TimeUnit.SECONDS);retirement.get(5,java.util.concurrent.TimeUnit.SECONDS);
            }
            var staleWriter=management;
            assertThatThrownBy(()->staleWriter.create(user,new CreateCredentialCommand(scope,"retired-key","Retired key",new CredentialMaterial.ApiKey("stale-writer-secret"),null)))
                    .hasMessageContaining("CREDENTIAL_KEY_RETIRED");
            assertThat(pg.records.findByCode(scope,"retired-key")).isEmpty();
            var tracked=new TrackedCredentialCipher(cipher,store,pg.transactions);
            assertThatThrownBy(()->tracked.decrypt(scope,root.id(),1,"API_KEY",CredentialPurpose.LONG_TERM,snapshot.envelope())).hasMessageContaining("CREDENTIAL_KEY_RETIRED");
            var live=pg.records.secret(scope,root.id(),1).orElseThrow();
            assertThat(codec.decode(root.kind(),tracked.decrypt(scope,root.id(),1,"API_KEY",CredentialPurpose.LONG_TERM,live.envelope())))
                    .isEqualTo(new CredentialMaterial.ApiKey("local-test-secret"));
            assertThatThrownBy(()->service.retirePlatformKey("v2","key-retirement:test:active")).hasMessageContaining("CREDENTIAL_KEY_ACTIVE");
            management=new CredentialManagementService(pg.records,tracked,codec,pg.transactions,ids::incrementAndGet,clock,new TypedCredentialMaterialValidator(new CredentialTlsIdentityFactory(clock)));
            management.rotate(user,new RotateCredentialCommand(scope,root.id(),0,new CredentialMaterial.ApiKey("replacement-test-secret"),null));
            assertThat(pg.records.secret(scope,root.id(),1).orElseThrow().destroyAfter()).isNotNull();
            assertThat(service.destroyLongTerm(scope,root.id(),Instant.now().plusSeconds(86401),"retention:test:1")).isEqualTo(1);
            assertThat(pg.records.secret(scope,root.id(),1)).isEmpty();
            assertThat(pg.records.version(scope,root.id(),1)).contains(version);
            assertThat(pg.records.actions(scope,root.id())).hasSize(2);
        }
    }
    @Test
    void rewrapsAndDestroysLongTermEnvelopesOnlyInTheExactSharedOwner() throws Exception {
        try (var pg = new CredentialPostgresFixture()) {
            var ids = new AtomicLong(70000);
            var clock = Clock.systemUTC();
            var codec = new CredentialMaterialCodec(new JsonMapper());
            var validator = new TypedCredentialMaterialValidator(new CredentialTlsIdentityFactory(clock));
            var oldKey = new KeyringCredentialCipher(Map.of("old", new byte[32]), "old");
            var writer = new CredentialManagementService(pg.records, oldKey, codec, pg.transactions,
                    ids::incrementAndGet, clock, validator);
            var app = CredentialScope.app(1L);
            var global = CredentialScope.global();
            var admin = CredentialTestContexts.admin(1L, true, Set.of());
            var records = List.of(app, global).stream().map(owner -> writer.create(admin,
                    new CreateCredentialCommand(owner, "shared-key", "Shared", new CredentialMaterial.ApiKey("synthetic"), null))).toList();
            var nextKey = new KeyringCredentialCipher(Map.of("old", new byte[32], "next", new byte[32]), "next");
            var store = new JdbcCredentialEnvelopeStore(pg.jdbc);
            var maintenance = new CredentialEnvelopeMaintenanceService(store, nextKey, pg.transactions, clock);
            var nextWriter = new CredentialManagementService(pg.records, nextKey, codec, pg.transactions,
                    ids::incrementAndGet, clock, validator);
            assertThat(maintenance.platformKeyAssessment("old").envelopes()).isEqualTo(2);
            for (var record : records) {
                var other = record.scope().equals(app) ? global : app;
                assertThat(maintenance.rewrap(other, record.id(), "rewrap:wrong-owner")).isZero();
                assertThat(maintenance.rewrap(record.scope(), record.id(), "rewrap:shared")).isEqualTo(1);
                assertThat(pg.records.secret(record.scope(), record.id(), 1L).orElseThrow().envelope().keyVersion())
                        .isEqualTo("next");
                nextWriter.rotate(admin, new RotateCredentialCommand(record.scope(), record.id(), 0L,
                        new CredentialMaterial.ApiKey("replacement"), null));
                var due = clock.instant().plusSeconds(86410);
                var scan = new JdbcCredentialRetentionScan(pg.jdbc);
                assertThat(scan.scan(record.scope(), due, null, null, 10)).singleElement()
                        .satisfies(candidate -> assertThat(candidate.credentialId()).isEqualTo(record.id()));
                assertThat(scan.scan(other, due, null, null, 10)).isEmpty();
                assertThat(maintenance.destroyLongTerm(other, record.id(), due, "destroy:wrong-owner")).isZero();
                assertThat(maintenance.destroyLongTerm(record.scope(), record.id(), due, "destroy:shared")).isEqualTo(1);
                assertThat(pg.records.secret(record.scope(), record.id(), 1L)).isEmpty();
                assertThat(pg.records.secret(record.scope(), record.id(), 2L)).isPresent();
                assertThat(pg.records.versions(record.scope(), record.id())).hasSize(2);
                assertThat(pg.records.actions(record.scope(), record.id())).hasSize(2);
            }
            assertThat(maintenance.platformKeyAssessment("old").envelopes()).isZero();
        }
    }

    /** Synthetic owned protocol rows exercise every AAD/column mapping without sending a provider request. */
    private static void verifyAllProtocolEnvelopeSlots(CredentialPostgresFixture pg,CredentialEnvelopeMaintenanceService maintenance,
            KeyringCredentialCipher cipher,JdbcCredentialEnvelopeStore store) throws Exception {
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(pg.source,10L,20L);
        var oauth=new io.saasforge.credential.adapter.persistence.mybatis.oauth.MybatisOAuthRepository(
                pg.sql.getMapper(io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthClientRegistrationMapper.class),
                pg.sql.getMapper(io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthConnectionMapper.class),
                pg.sql.getMapper(io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthRefreshGrantMapper.class),
                pg.sql.getMapper(io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthTokenSetMapper.class),
                pg.sql.getMapper(io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthTokenOperationMapper.class),new JsonMapper(),store);
        var bindings=new io.saasforge.credential.adapter.persistence.mybatis.credential.MybatisCredentialBindingRepository(
                pg.sql.getMapper(io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialBindingMapper.class),
                pg.sql.getMapper(io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialUseLogMapper.class),new JsonMapper());
        var attempts=new io.saasforge.credential.adapter.persistence.mybatis.oauth.MybatisOAuthAttemptRepository(
                pg.sql.getMapper(io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthAuthorizationAttemptMapper.class),new JsonMapper(),store);
        var base=io.saasforge.credential.testsupport.OAuthTestFixture.authorizationCode(pg.records,bindings,oauth,pg.transactions,java.util.Set.of("read"),java.util.Set.of("read"));
        var f=new io.saasforge.credential.testsupport.OAuthAuthorizationFixture(base,attempts,pg.transactions);
        // A second explicit connection retains a known Refresh Token while the first performs a new code exchange.
        Long retainedConnection=base.ids.incrementAndGet();Long retainedGrant=base.ids.incrementAndGet();
        var original=oauth.connection(base.scope,base.connectionId,false).orElseThrow();
        pg.transactions.required(()->{
            oauth.insertConnection(new io.saasforge.credential.core.oauth.model.OAuthConnection(retainedConnection,base.scope,base.credentialId,original.registrationId(),"retained-refresh",java.util.Set.of("read"),java.util.Set.of(),null,
                    io.saasforge.credential.core.oauth.model.OAuthConnection.Status.READY,1,retainedGrant,null,0,original.createdBy(),original.createdAt(),original.updatedBy(),original.updatedAt()));
            oauth.insertGrant(new io.saasforge.credential.core.oauth.model.OAuthRefreshGrant(retainedGrant,base.scope,retainedConnection,1,1,
                    base.cipher.encrypt(base.scope,retainedGrant,1,"REFRESH_TOKEN",CredentialPurpose.OAUTH_REFRESH_TOKEN,"synthetic-refresh-retained".getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                    java.util.Set.of("read"),io.saasforge.credential.core.oauth.model.OAuthRefreshGrant.State.READY,null,null,null,0,"synthetic-protocol-fixture",base.clock.instant(),base.clock.instant()));return null;
        });
        var started=f.start();var callback=f.callback(started);f.service.complete(started.attemptId(),started.browserProof(),callback.callbackProof());
        var operation=oauth.operations(base.scope,base.credentialId).getFirst();
        var now=base.clock.instant();
        var response=base.cipher.encrypt(base.scope,operation.id(),operation.generation(),"NATIVE_RESPONSE",CredentialPurpose.OAUTH_RETURNED_RESPONSE,"synthetic-returned".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var executing=operation.startExecution(operation.id(),1,now);
        var returned=executing.dispatched(now).returned(200,response,now);
        pg.transactions.required(()->{
            oauth.updateOperation(executing.dispatched(now),operation.versionNo());oauth.updateOperation(returned,executing.versionNo()+1);
            Long tokenId=base.ids.incrementAndGet();
            oauth.insertToken(new io.saasforge.credential.core.oauth.model.OAuthTokenSet(tokenId,operation.key(),1,
                    base.cipher.encrypt(base.scope,tokenId,1,"ACCESS_TOKEN",CredentialPurpose.OAUTH_ACCESS_TOKEN,"synthetic-access".getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                    now.plusSeconds(300),now.plusSeconds(270),java.util.Set.of("read"),io.saasforge.credential.core.oauth.model.OAuthTokenSet.State.AVAILABLE,operation.id(),operation.nativeExecutionReference(),now,now));return null;
        });
        var before=store.forCredential(base.scope,base.credentialId,"v2");
        assertThat(before).extracting(io.saasforge.credential.port.CredentialEnvelopeStore.Envelope::slot).containsExactlyInAnyOrder(
                io.saasforge.credential.port.CredentialEnvelopeStore.Slot.LONG_TERM,io.saasforge.credential.port.CredentialEnvelopeStore.Slot.ACCESS_TOKEN,
                io.saasforge.credential.port.CredentialEnvelopeStore.Slot.REFRESH_TOKEN,io.saasforge.credential.port.CredentialEnvelopeStore.Slot.PKCE,
                io.saasforge.credential.port.CredentialEnvelopeStore.Slot.CODE,io.saasforge.credential.port.CredentialEnvelopeStore.Slot.RETURNED);
        var digests=new java.util.HashMap<String,String>();
        for(var entry:before)digests.put(entry.slot()+":"+entry.rowId(),io.saasforge.common.crypto.Sha256Digests.bytes(cipher.decrypt(entry.scope(),entry.ownerId(),entry.materialVersion(),entry.materialType(),entry.purpose(),entry.encrypted())));
        assertThat(maintenance.rewrap(base.scope,base.credentialId,"rewrap:all-protocol-slots")).isEqualTo(5);
        // PKCE/code share a technical row CAS; a second batch rereads the other envelope after the first succeeds.
        assertThat(maintenance.rewrap(base.scope,base.credentialId,"rewrap:all-protocol-slots:next-batch")).isEqualTo(1);
        for(var entry:store.forCredential(base.scope,base.credentialId,"v1")) {
            assertThat(entry.encrypted().keyVersion()).isEqualTo("v2");
            assertThat(io.saasforge.common.crypto.Sha256Digests.bytes(cipher.decrypt(entry.scope(),entry.ownerId(),entry.materialVersion(),entry.materialType(),entry.purpose(),entry.encrypted())))
                    .isEqualTo(digests.get(entry.slot()+":"+entry.rowId()));
        }
        var rewritten=oauth.operation(base.scope,returned.id(),false).orElseThrow();
        assertThat(rewritten.sameAuthority(returned)).isTrue();assertThat(rewritten).isNotEqualTo(returned);
        var terminal=rewritten.terminal(io.saasforge.credential.core.oauth.model.OAuthTokenOperation.State.UNKNOWN,"OAUTH_RESULT_UNKNOWN",now);
        Long revokeId=base.ids.incrementAndGet();
        var revocation=new io.saasforge.credential.core.oauth.model.OAuthTokenOperation(revokeId,operation.key(),operation.registrationId(),
                io.saasforge.credential.core.oauth.model.OAuthTokenOperation.Kind.REVOKE,operation.refreshGrantId(),operation.refreshVersion(),operation.generation()+1,null,
                null,0,null,null,operation.requestedBy(),"synthetic-revocation",operation.deadline(),io.saasforge.credential.core.oauth.model.OAuthTokenOperation.State.PREPARED,
                null,null,null,null,null,0,now,now,new io.saasforge.credential.core.oauth.model.OAuthTokenOperation.Revocation(901L,
                    base.cipher.encrypt(base.scope,revokeId,operation.generation()+1,"REVOCATION_TOKEN",CredentialPurpose.OAUTH_REVOCATION_TOKEN,"synthetic-revoke".getBytes(java.nio.charset.StandardCharsets.UTF_8))),10,null);
        pg.transactions.required(()->{oauth.updateOperation(terminal,rewritten.versionNo());oauth.insertOperation(revocation);return null;});
        assertThat(maintenance.rewrap(base.scope,base.credentialId,"rewrap:revocation-slot")).isEqualTo(1);
        var rewrittenRevoke=oauth.operation(base.scope,revokeId,false).orElseThrow();
        assertThat(rewrittenRevoke.sameAuthority(revocation)).isTrue();
        assertThat(new String(cipher.decrypt(base.scope,revokeId,revocation.generation(),"REVOCATION_TOKEN",CredentialPurpose.OAUTH_REVOCATION_TOKEN,rewrittenRevoke.revocation().token()),java.nio.charset.StandardCharsets.UTF_8)).isEqualTo("synthetic-revoke");
        var stale=before.getFirst();
        assertThat(pg.transactions.required(()->store.rewrap(stale,stale.encrypted(),"rewrap:stale-cas",now))).isFalse();
        var scan=new JdbcCredentialRetentionScan(pg.jdbc);
        base.clock.advance(601);
        assertThat(scan.scan(base.scope,base.clock.instant(),null,null,10)).extracting(io.saasforge.credential.port.CredentialRetentionScanPort.Candidate::credentialId).containsExactly(base.credentialId);
        assertThat(scan.scan(new CredentialScope(11L,20L),base.clock.instant(),null,null,10)).isEmpty();
        var cleanup=new io.saasforge.credential.core.service.CredentialSecretRetentionService(pg.records,attempts,f.tokens,maintenance,pg.transactions,base.clock);
        assertThat(cleanup.purge(base.scope,base.credentialId,"retention:protocol-fixture")).isPositive();
        assertThat(scan.scan(base.scope,base.clock.instant(),null,null,10)).isEmpty();
        assertThat(oauth.grant(base.scope,retainedConnection,false).orElseThrow().secret()).isNotNull();
        assertThat(oauth.operation(base.scope,terminal.id(),false).orElseThrow().state()).isEqualTo(io.saasforge.credential.core.oauth.model.OAuthTokenOperation.State.UNKNOWN);
        assertThat(base.endpoint.calls()).isZero();
        verifySharedCertificateLifecycle(pg, maintenance, cipher, base.tokens);
    }

    private static void verifySharedCertificateLifecycle(CredentialPostgresFixture pg,
            CredentialEnvelopeMaintenanceService maintenance, KeyringCredentialCipher cipher,
            CredentialLifecyclePort oauthLifecycle) throws Exception {
        try (var identity = ControlledHttpsIdentity.create(List.of("shared-client.test"))) {
            var clock = Clock.systemUTC();
            var ids = new AtomicLong(91000);
            var service = new CredentialManagementService(pg.records, cipher, new CredentialMaterialCodec(new JsonMapper()),
                    pg.transactions, ids::incrementAndGet, clock, oauthLifecycle,
                    new TypedCredentialMaterialValidator(new CredentialTlsIdentityFactory(clock)));
            var app = CredentialScope.app(1L);
            var admin = CredentialTestContexts.admin(1L, false, Set.of("credential:app-record:*"));
            var certificate = new CredentialMaterial.ClientCertificate(CredentialMaterial.CertificateFormat.PKCS12,
                    Base64.getEncoder().encodeToString(Files.readAllBytes(identity.keyStorePath())),
                    null, ControlledHttpsIdentity.PASSWORD);
            var root = service.create(admin, new CreateCredentialCommand(app, "client-cert", "Client certificate",
                    certificate, null));
            var rotated = service.rotate(admin, new RotateCredentialCommand(app, root.id(), 0, certificate, null));
            var revoked = service.changeStatus(admin, app, root.id(), rotated.versionNo(), CredentialStatus.REVOKED);
            assertThat(revoked.status()).isEqualTo(CredentialStatus.REVOKED);
            assertThat(pg.records.version(app, root.id(), 2L).orElseThrow().materialFacts().certificateFingerprint()).isNotBlank();
            assertThat(pg.records.secret(app, root.id(), 2L)).isPresent();
            assertThat(maintenance.destroyLongTerm(app, root.id(), clock.instant().plusSeconds(86410),
                    "retention:shared-certificate")).isEqualTo(2);
            assertThat(pg.records.secret(app, root.id(), 2L)).isEmpty();
            assertThat(pg.records.actions(app, root.id())).hasSize(3);
        }
    }

}
