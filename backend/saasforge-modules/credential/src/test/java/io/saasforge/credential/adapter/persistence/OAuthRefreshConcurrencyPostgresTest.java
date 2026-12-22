package io.saasforge.credential.adapter.persistence;

import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialBindingMapper;
import io.saasforge.credential.adapter.maintenance.JdbcCredentialEnvelopeStore;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialUseLogMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.MybatisCredentialBindingRepository;
import io.saasforge.credential.adapter.persistence.mybatis.oauth.MybatisOAuthRepository;
import io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthClientRegistrationMapper;
import io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthConnectionMapper;
import io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthRefreshGrantMapper;
import io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthTokenOperationMapper;
import io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthTokenSetMapper;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.oauth.model.OAuthTokenOperation;
import io.saasforge.credential.core.service.CredentialEnvelopeMaintenanceService;
import io.saasforge.credential.core.service.CredentialSecretRetentionService;
import io.saasforge.credential.testsupport.CredentialPostgresFixture;
import io.saasforge.credential.testsupport.MemoryOAuthAttemptRepository;
import io.saasforge.credential.testsupport.OAuthTestFixture;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Timestamp;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OAuthRefreshConcurrencyPostgresTest {
    @Test void nanosecondCallerDeadlineRoundTripsWithoutWideningOrDisagreeingWithJobDeadline() throws Exception {
        try (var pg = new CredentialPostgresFixture()) {
            var oauth = repository(pg); var f = fixture(pg, oauth);
            var use = f.use();
            var rawDeadline = f.clock.instant().plusSeconds(30).plusNanos(123456789);
            var expected = io.saasforge.common.persistence.DatabaseTimestampPrecision.microseconds(rawDeadline);
            Long id = f.tokens.prepareOperation(new io.saasforge.credential.core.model.CredentialUseContext(
                    use.securityContext(),use.consumer(),use.purpose(),use.target(),rawDeadline,use.executionReference(),use.consumerVersion()),f.binding.id());
            var stored = oauth.operation(f.scope,id,false).orElseThrow();
            assertThat(stored.deadline()).isEqualTo(expected);
            var running = stored.startExecution(71L,1,f.clock.instant().plusSeconds(1));
            assertThat(pg.transactions.required(() -> oauth.updateOperation(running,stored.versionNo()))).isTrue();
            var reloaded = oauth.operation(f.scope,id,false).orElseThrow();
            assertThat(reloaded.deadline()).isEqualTo(expected);
            assertThat(reloaded.execution()).isEqualTo(running.execution());
            assertThat(reloaded.requestDeadline()).isBeforeOrEqualTo(expected);
        }
    }

    @Test
    void noRefreshTokenExpiryCommitsReauthorizationStateDespiteTheRejectedResourceDemand() throws Exception {
        try (var pg = new CredentialPostgresFixture()) {
            var oauth = repository(pg); var base = fixture(pg, oauth);
            var attempts = new io.saasforge.credential.adapter.persistence.mybatis.oauth.MybatisOAuthAttemptRepository(
                    pg.sql.getMapper(io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthAuthorizationAttemptMapper.class),
                    new JsonMapper(), new io.saasforge.credential.adapter.maintenance.JdbcCredentialEnvelopeStore(pg.jdbc));
            var f = new io.saasforge.credential.testsupport.OAuthAuthorizationFixture(base, attempts, pg.transactions);
            var start = f.start(); var callback = f.callback(start);
            f.service.complete(start.attemptId(), start.browserProof(), callback.callbackProof());
            Long operation = f.attempt(start.attemptId()).operationId();
            base.endpoint.success("no-refresh-real-pg", null, 10, Set.of("read"));
            f.tokens.dispatchAndRecord(base.scope, operation, operation, 1); f.tokens.publish(base.scope, operation);
            try (var token = f.tokens.acquire(base.use(), base.binding.id())) { assertThat(token.token()).isEqualTo("no-refresh-real-pg"); }
            assertThat(base.connectionState()).isEqualTo("READY");
            base.clock.advance(11);
            assertThatThrownBy(() -> f.tokens.acquire(base.use(), base.binding.id())).hasMessageContaining("OAUTH_REAUTH_REQUIRED");
            assertThat(base.connectionState()).isEqualTo("REAUTH_REQUIRED");
            assertThat(base.endpoint.calls()).isEqualTo(1);
        }
    }

    @Test
    void retainedHistoryDoesNotEnterLiveQueriesOrAcquisitionDecisions() throws Exception {
        try (var pg = new CredentialPostgresFixture()) {
            var oauth = repository(pg); var f = fixture(pg, oauth);
            f.endpoint.success("live-access", "live-refresh", 100, Set.of("read"));
            try (var token = f.acquire()) { assertThat(token.token()).isEqualTo("live-access"); }
            var operation = oauth.operations(f.scope, f.credentialId).getFirst();
            pg.jdbc.update("""
                INSERT INTO oauth_token_operation
                SELECT (jsonb_populate_record(NULL::oauth_token_operation, to_jsonb(o) ||
                    jsonb_build_object('id', 9000000+n, 'execution_reference', 'credential-oauth-operation:'||(9000000+n)::text,
                        'generation', o.generation+n, 'created_at', o.created_at-INTERVAL '1 hour'))).*
                FROM oauth_token_operation o CROSS JOIN generate_series(1,2000) n WHERE o.id=?
                """, operation.id());
            var history = oauth.acquisitionHistory(f.scope, f.credentialId, operation.key().hash(), f.clock.instant().minusSeconds(300));
            assertThat(history.maximumGeneration()).isEqualTo(operation.generation()+2000);
            assertThat(history.recentAttempts()).isEqualTo(1);
            assertThat(history.configurationFailure()).isFalse();
            assertThat(oauth.activeOperationsPage(f.scope, f.credentialId, null, 0, 200)).isEmpty();
            assertThat(oauth.activeOperation(f.scope, f.credentialId, operation.key().hash(), operation.refreshGrantId())).isEmpty();
            var alien = new CredentialScope(11L,20L);
            assertThat(oauth.acquisitionHistory(alien, f.credentialId, operation.key().hash(), f.clock.instant().minusSeconds(300)).maximumGeneration()).isZero();
            assertThat(oauth.availableTokensPage(alien, f.credentialId, null, null, 0, 200)).isEmpty();
            var live = oauth.availableTokensPage(f.scope, f.credentialId, f.connectionId, f.binding.id(), 0, 1);
            assertThat(live).hasSize(1);
            pg.jdbc.update("""
                INSERT INTO oauth_token_set
                SELECT (jsonb_populate_record(NULL::oauth_token_set, to_jsonb(t) ||
                    jsonb_build_object('id', 8000000+n, 'cache_key', md5(n::text)||md5('retained-'||n::text),
                        'state', 'INVALIDATED', 'ciphertext', NULL, 'nonce', NULL, 'key_version', NULL))).*
                FROM oauth_token_set t CROSS JOIN generate_series(1,2000) n WHERE t.id=?
                """, live.getFirst().id());
            assertThat(oauth.availableTokensPage(f.scope, f.credentialId, f.connectionId, null, 0, 200)).hasSize(1);
            assertThat(oauth.hasUsableConnectionToken(pg.records.find(f.scope,f.credentialId).orElseThrow(),
                    oauth.connection(f.scope,f.connectionId,false).orElseThrow(),f.clock.instant())).isTrue();
            f.clock.advance(101);
            assertThat(oauth.hasUsableConnectionToken(pg.records.find(f.scope,f.credentialId).orElseThrow(),
                    oauth.connection(f.scope,f.connectionId,false).orElseThrow(),f.clock.instant())).isFalse();
            assertThat(pg.jdbc.queryForList("select indexname from pg_indexes where indexname in ('idx_oauth_operation_key_generation','idx_oauth_operation_key_recent','idx_oauth_operation_key_failure')",String.class)).hasSize(3);
        }
    }

    @Test
    void unconfiguredOAuthMaterialsAreDestroyedAfterRotationExpiryAndRevocation() throws Exception {
        try (var pg = new CredentialPostgresFixture()) {
            var f = fixture(pg, repository(pg));
            var material = new io.saasforge.credential.core.model.CredentialMaterial.OAuth2Client(
                    io.saasforge.credential.core.model.CredentialMaterial.ClientAuthentication.CLIENT_SECRET_BASIC, "synthetic-unconfigured-secret", null);
            var rotated = f.management.create(f.user(), new io.saasforge.credential.core.service.CreateCredentialCommand(f.scope, "unconfigured-rotate", "Rotate", material, null));
            f.management.rotate(f.user(), new io.saasforge.credential.core.service.RotateCredentialCommand(f.scope, rotated.id(), 0, material, null));
            var revoked = f.management.create(f.user(), new io.saasforge.credential.core.service.CreateCredentialCommand(f.scope, "unconfigured-revoke", "Revoke", material, null));
            f.management.changeStatus(f.user(), f.scope, revoked.id(), 0, io.saasforge.credential.core.model.CredentialStatus.REVOKED);
            var expired = f.management.create(f.user(), new io.saasforge.credential.core.service.CreateCredentialCommand(f.scope, "unconfigured-expire", "Expire", material, f.clock.instant().plusSeconds(10)));
            var envelopes = new io.saasforge.credential.core.service.CredentialEnvelopeMaintenanceService(
                    new io.saasforge.credential.adapter.maintenance.JdbcCredentialEnvelopeStore(pg.jdbc), f.cipher, pg.transactions, f.clock);
            var retention = new io.saasforge.credential.core.service.CredentialSecretRetentionService(
                    pg.records, new io.saasforge.credential.testsupport.MemoryOAuthAttemptRepository(), f.tokens, envelopes, pg.transactions, f.clock);
            f.clock.advance(86411);
            for (var root : java.util.List.of(rotated, revoked, expired)) {
                assertThat(f.oauth.registration(f.scope, root.id(), false)).isEmpty();
                assertThat(retention.purge(f.scope, root.id(), "retention:unconfigured-test")).isPositive();
                assertThat(pg.records.secret(f.scope, root.id(), 1)).isEmpty();
                assertThat(pg.records.version(f.scope, root.id(), 1)).isPresent();
            }
            assertThat(pg.records.secret(f.scope, rotated.id(), 2)).isPresent();
        }
    }

    @Test
    void durableReturnedResponseRecoversAcrossTransactionsAndAllLookupsAreScoped() throws Exception {
        try (var pg = new CredentialPostgresFixture()) {
            var oauth = repository(pg);
            var f = fixture(pg,oauth);
            f.endpoint.success("access-returned","refresh-returned",100,Set.of("read"));
            Long operation = f.prepare();
            assertThat(oauth.operation(new CredentialScope(11L,20L),operation,false)).isEmpty();
            assertThat(oauth.operation(new CredentialScope(10L,21L),operation,false)).isEmpty();
            assertThat(oauth.registration(new CredentialScope(11L,20L),f.credentialId,false)).isEmpty();
            assertThat(oauth.connection(new CredentialScope(10L,21L),f.connectionId,false)).isEmpty();
            assertThatThrownBy(() -> oauth.operation(f.scope,operation,true)).hasMessageContaining("TRANSACTION_REQUIRED");
            assertThat(pg.jdbc.queryForObject("select execution_reference from oauth_token_operation where id=?",String.class,operation))
                    .isEqualTo("credential-oauth-operation:"+operation);
            f.dispatchAndRecord(operation);
            assertThat(f.operationStates()).containsExactly("RETURNED");
            f.clock.advance(20);
            f.recoverAll();
            assertThat(f.currentRefreshToken()).isEqualTo("refresh-returned");
            assertThat(f.returnedResponseCopies()).isZero();
            assertThat(f.endpoint.calls()).isEqualTo(1);
            assertThat(pg.transactions.required(() -> oauth.updateOperation(oauth.operation(f.scope,operation,false).orElseThrow(),0))).isFalse();
            assertThat(pg.jdbc.queryForObject("select count(*) from credential_use_log where actor_type='SYSTEM' and actor_id is null and execution_reference=?",Long.class,
                    "credential-oauth-operation:"+operation)).isEqualTo(2);
        }
    }

    @Test
    void concurrentRefreshCallersCannotTurnTheWinnersDispatchIntoUnknownOrReuseItsOldRefreshToken() throws Exception {
        try (var pg = new CredentialPostgresFixture(); var threads = Executors.newFixedThreadPool(2)) {
            var oauth = repository(pg);
            var f = fixture(pg,oauth);
            f.endpoint.success("access-first","refresh-second",100,Set.of("read"));
            Long operation = f.prepare();
            var prepared = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var sent = new CountDownLatch(1);
            var returnResponse = new CountDownLatch(1);
            var oneFinished = new CountDownLatch(1);
            f.endpoint.beforeReturn = () -> {
                sent.countDown();
                try { if (!returnResponse.await(5,TimeUnit.SECONDS)) throw new AssertionError("timeout"); }
                catch (InterruptedException interrupted) { throw new AssertionError(interrupted); }
            };
            f.endpoint.beforePrepare = () -> {
                prepared.countDown();
                try { if (!release.await(5,TimeUnit.SECONDS)) throw new AssertionError("timeout"); }
                catch (InterruptedException interrupted) { throw new AssertionError(interrupted); }
            };
            var first = threads.submit(() -> { try { f.dispatchAndRecord(operation); } catch (RuntimeException expected) { } finally { oneFinished.countDown(); } });
            var second = threads.submit(() -> { try { f.dispatchAndRecord(operation); } catch (RuntimeException expected) { } finally { oneFinished.countDown(); } });
            assertThat(prepared.await(5,TimeUnit.SECONDS)).isTrue();
            release.countDown();
            try {
                assertThat(sent.await(5,TimeUnit.SECONDS)).isTrue();
                assertThat(oneFinished.await(5,TimeUnit.SECONDS)).isTrue();
                assertThat(oauth.operation(f.scope,operation,false).orElseThrow().state()).isEqualTo(OAuthTokenOperation.State.DISPATCHED);
            } finally { returnResponse.countDown(); }
            first.get(10,TimeUnit.SECONDS);
            second.get(10,TimeUnit.SECONDS);
            assertThat(f.endpoint.calls()).isEqualTo(1);
            assertThat(oauth.operation(f.scope,operation,false).orElseThrow().state()).isEqualTo(OAuthTokenOperation.State.RETURNED);
            f.recoverAll();
            assertThat(f.currentRefreshToken()).isEqualTo("refresh-second");
            assertThat(f.endpoint.sentRefreshTokens()).containsExactly("refresh-initial");
        }
    }


    @Test
    void publicationFailureRollsBackAllTokenWritesAndKeepsTheDurableReturnRecoverable() throws Exception {
        try (var pg=new CredentialPostgresFixture()) {
            var oauth=repository(pg);
            var f=fixture(pg,oauth);
            f.endpoint.success("access-returned","refresh-returned",100,Set.of("read"));
            Long operation=f.prepare();
            f.dispatchAndRecord(operation);
            pg.jdbc.execute("ALTER TABLE oauth_token_set ADD CONSTRAINT test_block_publish CHECK (false)");
            assertThatThrownBy(f::recoverAll).hasMessageContaining("OAUTH_PUBLICATION_UNAVAILABLE").hasCause(null);
            assertThat(f.refreshVersion()).isEqualTo(1);
            assertThat(f.currentRefreshToken()).isEqualTo("refresh-initial");
            assertThat(f.operationStates()).containsExactly("RETURNED");
            pg.jdbc.execute("ALTER TABLE oauth_token_set DROP CONSTRAINT test_block_publish");
            f.clock.advance(20);
            f.recoverAll();
            assertThat(f.currentRefreshToken()).isEqualTo("refresh-returned");
            assertThat(f.returnedResponseCopies()).isZero();
            assertThat(f.endpoint.calls()).isEqualTo(1);
        }
    }


    @Test
    void normalRecoveryCannotPublishAnExpiredReturnedResponseAfterStorageRecovers() throws Exception {
        try (var pg = new CredentialPostgresFixture()) {
            var oauth = repository(pg);
            var f = fixture(pg, oauth);
            f.endpoint.success("access-returned", "refresh-returned", 100, Set.of("read"));
            Long operation = f.prepare();
            f.dispatchAndRecord(operation);

            pg.jdbc.execute("ALTER TABLE oauth_token_set ADD CONSTRAINT test_block_publish CHECK (false)");
            assertThatThrownBy(f::recoverAll).hasMessage("OAUTH_PUBLICATION_UNAVAILABLE");
            assertThat(f.operationStates()).containsExactly("RETURNED");
            assertThat(f.returnedResponseCopies()).isOne();
            pg.jdbc.execute("ALTER TABLE oauth_token_set DROP CONSTRAINT test_block_publish");

            f.clock.advance(86401);
            f.tokens.recover(f.scope, operation);
            f.tokens.recover(f.scope, operation);

            assertThat(oauth.operation(f.scope, operation, false)).hasValueSatisfying(result -> {
                assertThat(result.state()).isEqualTo(OAuthTokenOperation.State.UNKNOWN);
                assertThat(result.errorCode()).isEqualTo("OAUTH_RETURNED_MATERIAL_EXPIRED");
                assertThat(result.returnedResponse()).isNull();
            });
            assertThat(f.currentRefreshToken()).isNull();
            assertThat(f.refreshVersion()).isOne();
            assertThat(f.connectionState()).isEqualTo("REAUTH_REQUIRED");
            assertThat(f.availableTokens()).isZero();
            assertThat(f.endpoint.calls()).isOne();
        }
    }

    @Test
    void failedKnownErrorTerminalizationInCleanupLeavesTheReturnAndCommitsTheOuterUnit() throws Exception {
        try (var pg = new CredentialPostgresFixture()) {
            var oauth = repository(pg);
            var f = fixture(pg, oauth);
            f.rotateClientSecret("client-rotated");
            f.endpoint.success("access-returned", "refresh-returned", 100, Set.of("write"));
            Long operation = f.prepare();
            f.dispatchAndRecord(operation);
            pg.jdbc.execute("ALTER TABLE oauth_token_operation ADD CONSTRAINT test_block_terminalization CHECK (status<>'UNKNOWN')");
            assertThatThrownBy(f::recoverAll).hasStackTraceContaining("test_block_terminalization");
            assertThat(f.operationStates()).containsExactly("RETURNED");
            var originalGrant = oauth.grant(f.scope, f.connectionId, false).orElseThrow();
            var originalConnection = oauth.connection(f.scope, f.connectionId, false).orElseThrow();
            var originalReturn = oauth.operation(f.scope, operation, false).orElseThrow();

            purgeWithCheckpoint(pg, f, retention(pg, f));

            assertThat(oauth.grant(f.scope, f.connectionId, false)).contains(originalGrant);
            assertThat(oauth.connection(f.scope, f.connectionId, false)).contains(originalConnection);
            assertThat(oauth.operation(f.scope, operation, false)).contains(originalReturn);
            assertThat(f.returnedResponseCopies()).isOne();
            assertThat(f.endpoint.calls()).isOne();
        }
    }

    @Test
    void failedPublicationInCleanupRollsBackOnlyItsOwnWritesAndKeepsReturnedUntilTheOriginalBound() throws Exception {
        try (var pg = new CredentialPostgresFixture()) {
            var oauth = repository(pg);
            var f = fixture(pg, oauth);
            f.rotateClientSecret("client-rotated");
            f.endpoint.success("access-returned", "refresh-returned", 100, Set.of("read"));
            Long operation = f.prepare();
            f.dispatchAndRecord(operation);
            var retention = retention(pg, f);
            // A failure after a new refresh grant was saved must roll back to the savepoint, leaving the outer unit usable.
            pg.jdbc.execute("ALTER TABLE oauth_token_set ADD CONSTRAINT test_block_publish CHECK (false)");
            purgeWithCheckpoint(pg, f, retention);
            assertThat(f.refreshVersion()).isEqualTo(1);
            assertThat(f.operationStates()).containsExactly("RETURNED");
            assertThat(f.returnedResponseCopies()).isEqualTo(1);
            f.clock.advance(86400);
            pg.transactions.required(() -> retention.purge(f.scope, f.credentialId, "retention:returned-expiry"));
            assertThat(f.operationStates()).containsExactly("UNKNOWN");
            assertThat(f.returnedResponseCopies()).isZero();
            assertThat(f.endpoint.calls()).isOne();
        }
    }

    @Test
    void databaseRejectsUsableRefreshStateWithoutMaterialAndScansRecoveryThroughAnExplicitPlatformContract() throws Exception {
        try(var pg=new CredentialPostgresFixture()) {
            var oauth=repository(pg);
            var f=fixture(pg,oauth);
            assertThatThrownBy(()->pg.jdbc.update("update oauth_refresh_grant set ciphertext=null,nonce=null,key_version=null where app_id=? and tenant_id=? and connection_id=?",
                    f.scope.appId(),f.scope.tenantId(),f.connectionId)).isInstanceOf(org.springframework.dao.DataAccessException.class);
            Long id=f.prepare();
            var scan=new io.saasforge.credential.adapter.persistence.mybatis.oauth.MybatisOAuthPlatformRecoveryScan(pg.sql.getMapper(OAuthTokenOperationMapper.class));
            assertThat(scan.scanPlatformRecoverable(f.clock.instant(),null,10)).isEmpty();
            f.clock.advance(31);
            var candidates=scan.scanPlatformRecoverable(f.clock.instant(),null,10);
            assertThat(candidates).hasSize(1);
            assertThat(candidates.getFirst().scope()).isEqualTo(f.scope);
            assertThat(candidates.getFirst().operationId()).isEqualTo(id);
            assertThat(scan.scanPlatformRecoverable(f.clock.instant(),candidates.getFirst().cursor(),10)).isEmpty();
            f.recoverAll();
            assertThat(f.operationStates()).containsExactly("CANCELLED");
            assertThat(f.currentRefreshToken()).isEqualTo("refresh-initial");
            assertThat(scan.scanPlatformRecoverable(f.clock.instant(),null,10)).isEmpty();
        }
    }


    @Test
    void differentBindingsScopesAndAudiencesShareOneRefreshFenceAndThenUseTheRotatedToken() throws Exception {
        try(var pg=new CredentialPostgresFixture();var threads=Executors.newFixedThreadPool(2)) {
            var oauth=repository(pg);
            var f=fixture(pg,oauth);
            var registration=oauth.registration(f.scope,f.credentialId,false).orElseThrow();
            var c=registration.configuration();
            var audiences=Set.of("https://resource.example/a","https://resource.example/b");
            var config=new io.saasforge.credential.core.oauth.model.OAuthClientConfiguration(c.issuer(),c.clientId(),c.grantType(),c.clientAuthentication(),c.endpoints(),
                    c.allowedScopes(),audiences,c.tokenPolicy(),new io.saasforge.credential.core.oauth.model.OAuthClientConfiguration.AuthorizationPolicy(
                        c.authorizationPolicy().responseMode(),false,io.saasforge.credential.core.oauth.model.OAuthClientConfiguration.AudienceParameter.RESOURCE,null,java.util.Map.of()));
            pg.transactions.required(()-> {
                pg.records.findForUpdate(f.scope,f.credentialId).orElseThrow();
                oauth.updateRegistration(registration.revise(config,1,registration.updatedBy(),f.clock.instant()),registration.versionNo());
                var connection=oauth.connection(f.scope,f.connectionId,true).orElseThrow();
                oauth.updateConnection(connection.authorized(connection.consentScopes(),audiences,"https://resource.example/a",connection.refreshGrantId(),null,
                        connection.updatedBy(),f.clock.instant()),connection.versionNo());
                return null;
            });
            var first=f.bindingService.bind(f.user(),new io.saasforge.credential.core.service.BindCredentialCommand(f.scope,f.credentialId,
                    new io.saasforge.credential.core.model.CredentialConsumerRef("TEST_RESOURCE",43L),"AUTHENTICATION",java.net.URI.create("https://resource.example"),
                    io.saasforge.credential.core.model.CredentialAuthenticationScheme.OAUTH2_AUTHORIZATION_CODE,f.connectionId,Set.of("read"),"https://resource.example/a"));
            var second=f.bindingService.bind(f.user(),new io.saasforge.credential.core.service.BindCredentialCommand(f.scope,f.credentialId,
                    new io.saasforge.credential.core.model.CredentialConsumerRef("TEST_RESOURCE",44L),"AUTHENTICATION",java.net.URI.create("https://resource.example"),
                    io.saasforge.credential.core.model.CredentialAuthenticationScheme.OAUTH2_AUTHORIZATION_CODE,f.connectionId,Set.of("write"),"https://resource.example/b"));
            var firstUse=new io.saasforge.credential.core.model.CredentialUseContext(f.user(),first.consumer(),first.purpose(),java.net.URI.create("https://resource.example"),
                    f.clock.instant().plusSeconds(30),"request:audience-a",0);
            var secondUse=new io.saasforge.credential.core.model.CredentialUseContext(f.user(),second.consumer(),second.purpose(),java.net.URI.create("https://resource.example"),
                    f.clock.instant().plusSeconds(30),"request:audience-b",0);
            var start=new CountDownLatch(1);
            var a=threads.submit(()-> { start.await(); return f.tokens.prepareOperation(firstUse,first.id()); });
            var b=threads.submit(()-> { start.await(); return f.tokens.prepareOperation(secondUse,second.id()); });
            start.countDown();
            Long operation=a.get(10,TimeUnit.SECONDS);
            assertThat(b.get(10,TimeUnit.SECONDS)).isEqualTo(operation);
            assertThat(f.operationStates()).hasSize(1);
            var winning=oauth.operation(f.scope,operation,false).orElseThrow();
            f.endpoint.success("access-first","refresh-second",100,winning.key().scopes());
            f.dispatchAndRecord(operation); f.recoverAll();
            var waiting=winning.key().bindingId().equals(first.id())?second:first;
            var waitingUse=winning.key().bindingId().equals(first.id())?secondUse:firstUse;
            f.endpoint.success("access-other","refresh-third",100,waiting.allowedScopes());
            try(var lease=f.acquire(waitingUse,waiting.id())) { assertThat(lease.token()).isEqualTo("access-other"); }
            assertThat(f.endpoint.sentRefreshTokens()).containsExactly("refresh-initial","refresh-second");
            assertThat(f.currentRefreshToken()).isEqualTo("refresh-third");
            assertThat(f.availableTokens()).isEqualTo(2);
            assertThat(f.consentScopes()).containsExactlyInAnyOrder("read","write");
        }
    }


    @Test
    void aCallerTransactionCannotKeepTheNativeDispatchFactUncommittedAcrossTheProviderCall() throws Exception {
        try(var pg=new CredentialPostgresFixture()) {
            var f=fixture(pg,repository(pg));
            f.endpoint.success("must-not-send","must-not-rotate",100,Set.of("read"));
            Long id=f.prepare();
            assertThatThrownBy(()->pg.transactions.required(()-> { f.dispatchAndRecord(id); return null; }))
                    .hasMessage("CREDENTIAL_NETWORK_TRANSACTION_ACTIVE");
            assertThat(f.endpoint.calls()).isZero();
            assertThat(f.operationStates()).containsExactly("PREPARED");
        }
    }

    private static void purgeWithCheckpoint(CredentialPostgresFixture pg, OAuthTestFixture f,
            CredentialSecretRetentionService retention) {
        pg.jdbc.update("update credential_secret set destroy_after=? where credential_id=? and material_version=1",
                Timestamp.from(f.clock.instant().minusSeconds(10)), f.credentialId);
        pg.transactions.required(() -> {
            assertThat(retention.purge(f.scope, f.credentialId, "retention:publication-failure")).isOne();
            pg.jdbc.execute("CREATE TABLE test_cleanup_checkpoint (credential_id bigint primary key)");
            pg.jdbc.update("insert into test_cleanup_checkpoint values(?)", f.credentialId);
            return null;
        });
        assertThat(pg.jdbc.queryForObject("select credential_id from test_cleanup_checkpoint", Long.class)).isEqualTo(f.credentialId);
        assertThat(pg.records.secret(f.scope, f.credentialId, 1)).isEmpty();
        assertThat(pg.records.secret(f.scope, f.credentialId, 2)).isPresent();
    }

    private static CredentialSecretRetentionService retention(CredentialPostgresFixture pg, OAuthTestFixture f) {
        var envelopes = new CredentialEnvelopeMaintenanceService(new JdbcCredentialEnvelopeStore(pg.jdbc),
                f.cipher, pg.transactions, f.clock);
        return new CredentialSecretRetentionService(pg.records, new MemoryOAuthAttemptRepository(),
                f.tokens, envelopes, pg.transactions, f.clock);
    }

    private static OAuthTestFixture fixture(CredentialPostgresFixture pg,MybatisOAuthRepository oauth) {
        var bindings = new MybatisCredentialBindingRepository(pg.sql.getMapper(CredentialBindingMapper.class),
                pg.sql.getMapper(CredentialUseLogMapper.class),new JsonMapper());
        return OAuthTestFixture.authorizationCode(pg.records,bindings,oauth,pg.transactions,Set.of("read"),Set.of("read","write"));
    }
    private static MybatisOAuthRepository repository(CredentialPostgresFixture pg) {
        return new MybatisOAuthRepository(pg.sql.getMapper(OAuthClientRegistrationMapper.class),pg.sql.getMapper(OAuthConnectionMapper.class),
                pg.sql.getMapper(OAuthRefreshGrantMapper.class),pg.sql.getMapper(OAuthTokenSetMapper.class),
                pg.sql.getMapper(OAuthTokenOperationMapper.class),new JsonMapper(),new io.saasforge.credential.adapter.maintenance.JdbcCredentialEnvelopeStore(pg.jdbc));
    }
}
