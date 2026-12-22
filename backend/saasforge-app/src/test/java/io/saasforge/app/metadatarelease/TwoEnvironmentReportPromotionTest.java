package io.saasforge.app.metadatarelease;

import io.saasforge.metadatarelease.core.model.InstallationState;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import io.saasforge.error.ApplicationException;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.service.RotateCredentialCommand;
import io.saasforge.metadatarelease.core.ReleaseTargetIdentityConflictException;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.port.ReleasePromotionRepository.TargetRecord;
import io.saasforge.metadatarelease.port.ReleaseTransportPort;

import java.util.List;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class TwoEnvironmentReportPromotionTest {

    @Container
    private static final PostgreSQLContainer SOURCE_DATABASE =
            new PostgreSQLContainer("postgres:16-alpine");

    @Container
    private static final PostgreSQLContainer TARGET_DATABASE =
            new PostgreSQLContainer("postgres:16-alpine");

    private static TwoEnvironmentReportPromotionFixture fixture;

    @BeforeAll
    static void startEnvironments() {
        fixture = new TwoEnvironmentReportPromotionFixture(SOURCE_DATABASE, TARGET_DATABASE);
    }

    @AfterAll
    static void closeEnvironments() {
        if (fixture != null) {
            fixture.close();
        }
    }

    @Test
    @Order(1)
    void promotesReportThroughRealHttpThenKeepsTenantAndExecutionBindingsStable() {
        assertThat(fixture.targetJdbc().queryForObject(
                "select count(*) from metadata_release_origin", Long.class)).isZero();
        assertThat(fixture.sourcePort()).isPositive().isNotEqualTo(fixture.targetPort());
        assertThat(TwoEnvironmentReportPromotionFixture.SOURCE_APP_ID)
                .isNotEqualTo(TwoEnvironmentReportPromotionFixture.TARGET_APP_ID);
        Long registeredTargetId = fixture.sourceJdbc().queryForObject(
                "select id from metadata_release_target where app_id = ?",
                Long.class, TwoEnvironmentReportPromotionFixture.SOURCE_APP_ID);
        assertThat(fixture.sourcePromotionRepository().findTarget(
                TwoEnvironmentReportPromotionFixture.SOURCE_APP_ID, registeredTargetId)).isPresent();
        assertThat(fixture.sourcePromotionRepository().findTarget(91_002L, registeredTargetId)).isEmpty();
        assertThat(fixture.sourceJdbc().queryForMap("""
                select credential_ciphertext,credential_nonce,credential_key_version from metadata_release_target where id=?
                """, registeredTargetId).values()).containsOnlyNulls();
        Long initialSlot = fixture.sourceJdbc().queryForObject(
                "select credential_slot_id from metadata_release_target where id=?", Long.class, registeredTargetId);
        assertThat(fixture.rotateReceiverApiKey().versionNo()).isEqualTo(1);
        assertThat(fixture.sourceJdbc().queryForObject(
                "select credential_slot_id from metadata_release_target where id=?", Long.class, registeredTargetId)).isNotEqualTo(initialSlot);

        fixture.publishSourceReport();
        var received = fixture.push("report-promotion-e2e-1");
        assertThat(received.state()).isEqualTo(InstallationState.RECEIVED);
        assertThat(fixture.push("report-promotion-e2e-1")).isEqualTo(received);
        assertThat(fixture.targetJdbc().queryForObject("""
                select count(*) from metadata_release_origin o
                join metadata_release_bundle b on b.app_id = o.app_id and b.origin_id = o.id
                join metadata_release_installation i on i.app_id = b.app_id and i.bundle_id = b.id
                where i.app_id = ? and i.id = ? and o.created_by_type = 'SYS_USER'
                  and o.created_by_id = i.requested_by_id
                  and b.source_actor_id = i.requested_by_id
                """, Long.class, TwoEnvironmentReportPromotionFixture.TARGET_APP_ID,
                received.installationId())).isEqualTo(1L);
        assertThat(fixture.bindings(received.installationId())).isEmpty();
        assertThat(fixture.preflight(received.installationId()).state())
                .isEqualTo(InstallationState.BINDING_REQUIRED);
        assertThat(fixture.executeTarget(
                TwoEnvironmentReportPromotionFixture.TARGET_TENANT_A, "before-install"))
                .extracting(TwoEnvironmentReportPromotionFixture.ExecutionResult::reportVersionId)
                .isEqualTo(TwoEnvironmentReportPromotionFixture.BASELINE_REPORT_VERSION_ID);

        var firstBinding = fixture.bindTargetDataSource();
        assertThat(fixture.bindings(received.installationId())).containsExactly(firstBinding.binding());
        assertThat(fixture.install(received.installationId())).isEqualTo(InstallationState.READY);
        assertThat(fixture.executeTarget(
                TwoEnvironmentReportPromotionFixture.TARGET_TENANT_B, "before-activation"))
                .extracting(TwoEnvironmentReportPromotionFixture.ExecutionResult::reportVersionId)
                .isEqualTo(TwoEnvironmentReportPromotionFixture.BASELINE_REPORT_VERSION_ID);

        fixture.activateWhitelist();
        var tenantA = fixture.executeTarget(
                TwoEnvironmentReportPromotionFixture.TARGET_TENANT_A, "tenant-a-candidate");
        var tenantB = fixture.executeTarget(
                TwoEnvironmentReportPromotionFixture.TARGET_TENANT_B, "tenant-b-stable");
        assertThat(tenantA.releaseSetId()).isEqualTo(fixture.firstCandidateSetId());
        assertThat(tenantA.reportVersionId())
                .isNotEqualTo(TwoEnvironmentReportPromotionFixture.BASELINE_REPORT_VERSION_ID);
        assertThat(tenantB.reportVersionId())
                .isEqualTo(TwoEnvironmentReportPromotionFixture.BASELINE_REPORT_VERSION_ID);

        var queued = fixture.executeTarget(
                TwoEnvironmentReportPromotionFixture.TARGET_TENANT_A, "queued-before-binding-change");
        var variant = fixture.changeTargetDataSourceBinding();
        assertThat(variant.newVariant()).isTrue();
        assertThat(variant.installationId()).isNotEqualTo(received.installationId());
        assertThat(fixture.bindings(received.installationId())).containsExactly(firstBinding.binding());
        assertThat(fixture.bindings(variant.installationId())).containsExactly(variant.binding());
        assertThat(fixture.install(variant.installationId())).isEqualTo(InstallationState.READY);
        fixture.activateCurrentVariant();
        assertThat(fixture.executeTarget(
                TwoEnvironmentReportPromotionFixture.TARGET_TENANT_A,
                "queued-before-binding-change"))
                .isEqualTo(queued);

        long rollbackRevision = fixture.rollback();
        assertThat(rollbackRevision).isGreaterThan(2L);
        assertThat(fixture.executeTarget(
                TwoEnvironmentReportPromotionFixture.TARGET_TENANT_A,
                "queued-before-binding-change"))
                .isEqualTo(queued);

        fixture.revokeFirstDependency();
        assertThatThrownBy(() -> fixture.executeTarget(
                TwoEnvironmentReportPromotionFixture.TARGET_TENANT_A,
                "after-dependency-revocation"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("REPORT_RELEASE_DEPENDENCY_REVOKED");
        assertThat(fixture.targetJdbc().queryForObject("""
                select count(*) from metadata_release_fixture_execution
                where request_key = 'after-dependency-revocation'
                """, Long.class)).isZero();
    }

    @Test
    @Order(2)
    void tlsDispatchRecoveryUsesTheOriginalKeyAndReceiptEvenAfterRebind() {
        var relay = fixture.receiver();
        var source = fixture.sourceAccess();
        var target = fixture.targetRecord();
        String oldKey = fixture.receiverApiKey();
        Long bundle = fixture.attachmentBundle();
        String idempotency = "managed-release-lost-receipt";
        int original = relay.calls().size();
        relay.dropResponses(call -> idempotency.equals(call.idempotencyKey()) || call.path().endsWith("/receipts/" + idempotency));
        try {
            assertThatThrownBy(() -> fixture.promotions().push(source, bundle, target.id(), idempotency))
                    .hasMessage("METADATA_RELEASE_TARGET_DELIVERY_UNCERTAIN");
        } finally {
            relay.dropResponses(call -> false);
        }
        assertThat(relay.calls().subList(original, relay.calls().size())).filteredOn(call -> "POST".equals(call.method()))
                .singleElement().satisfies(call -> {
                    assertThat(call.idempotencyKey()).isEqualTo(idempotency);
                    assertThat(call.authenticatedWith(oldKey)).isTrue();
                });
        Long originalSlot = fixture.sourceJdbc().queryForObject("""
                select credential_slot_id from metadata_release_promotion where target_id=? and idempotency_key=? and target_installation_id is null
                """, Long.class, target.id(), idempotency);
        assertThat(originalSlot).isPositive();
        Long receiverInstallation = fixture.targetJdbc().queryForObject("""
                select id from metadata_release_installation where app_id=? and request_key=?
                """, Long.class, TwoEnvironmentReportPromotionFixture.TARGET_APP_ID, idempotency);
        String beforeBinding = installationContentDigest(receiverInstallation);
        assertThat(fixture.bindRecoveredInstallation(receiverInstallation).installationId()).isEqualTo(receiverInstallation);
        assertThat(installationContentDigest(receiverInstallation)).isNotEqualTo(beforeBinding);
        Long originalBinding = fixture.bindingFor(target);
        var fresh = fixture.rotateReceiverApiKey();
        assertThat(bindingStatus(originalBinding)).isEqualTo("ACTIVE");
        assertThat(fresh.versionNo()).isGreaterThan(target.versionNo());
        int afterRebind = relay.calls().size();

        var receipt = fixture.promotions().push(source, bundle, fresh.id(), idempotency);
        assertThat(receipt.targetEnvironmentId()).isEqualTo("target-test");
        assertThat(receipt.installationId()).isEqualTo(receiverInstallation);
        assertThat(bindingStatus(originalBinding)).isEqualTo("UNBOUND");
        assertThat(receipt.state()).isEqualTo(InstallationState.BINDING_REQUIRED);
        assertThat(relay.calls().subList(afterRebind, relay.calls().size())).allSatisfy(call ->
                assertThat(call.authenticatedWith(oldKey)).isTrue());
        assertThat(relay.calls()).filteredOn(call -> idempotency.equals(call.idempotencyKey())).hasSize(1);
        String artifactDigest = wireArtifactDigest(receipt.installationId());
        assertThat(relay.calls()).filteredOn(call -> call.path().endsWith("/attachments/" + artifactDigest + "/wire"))
                .singleElement().satisfies(call -> {
                    assertThat(call.authenticatedWith(oldKey)).isTrue();
                    assertThat(call.bodyDigest()).isEqualTo(io.saasforge.common.crypto.Sha256Digests.bytes(
                            TwoEnvironmentReportPromotionFixture.ATTACHMENT));
                    assertThat(call.size()).isEqualTo(TwoEnvironmentReportPromotionFixture.ATTACHMENT.length);
                });
        int completedCalls = relay.calls().size();
        assertThat(fixture.promotions().push(source, bundle, fresh.id(), idempotency)).isEqualTo(receipt);
        assertThat(relay.calls()).hasSize(completedCalls);
        assertThat(fixture.targetJdbc().queryForObject("""
                select count(*) from metadata_release_attachment where installation_id=? and state='AVAILABLE'
                """, Long.class, receipt.installationId())).isOne();
        assertThat(fixture.sourceJdbc().queryForMap("""
                select credential_slot_id,target_installation_id from metadata_release_promotion where target_id=? and idempotency_key=?
                """, target.id(), idempotency)).containsEntry("credential_slot_id", originalSlot)
                .containsEntry("target_installation_id", receipt.installationId());
        assertThat(fixture.sourceJdbc().queryForObject("""
                select count(*) from credential_use_log l join metadata_release_target_credential s on l.consumer_id=s.id
                where s.id=? and l.source_app_id=? and l.execution_tenant_id=? and l.admission_phase='DISPATCH_ADMITTED'
                """, Long.class, originalSlot, source.appId(), source.operationTenantId())).isGreaterThanOrEqualTo(4);
    }

    @Test
    @Order(3)
    void exactAppTargetAndCredentialAuthorityDenyBeforeWireAndCandidateCasKeepsTheWinner() throws Exception {
        var relay = fixture.receiver();
        var source = fixture.sourceAccess();
        var other = fixture.otherAppWriter();
        var current = fixture.targetRecord();
        var valid = fixture.issueReceiverKey();
        Long credential = fixture.saveReceiverKey(valid.rawApiKey());
        Long foreign = fixture.saveReceiverKey(other, valid.rawApiKey());
        Long bundle = fixture.attachmentBundle();
        int before = relay.calls().size();

        assertThatThrownBy(() -> fixture.createTarget(source, "foreign-key", "target-test", foreign))
                .isInstanceOf(ApplicationException.class);
        assertThatThrownBy(() -> fixture.promotions().push(other, bundle, current.id(), "wrong-app"))
                .hasMessage("METADATA_RELEASE_TARGET_NOT_FOUND");
        assertThatThrownBy(() -> fixture.replace(current.versionNo() - 1, credential))
                .isInstanceOfSatisfying(ApplicationException.class, error ->
                        assertThat(error.errorCode()).isEqualTo("METADATA_RELEASE_TARGET_VERSION_CONFLICT"));
        assertThat(relay.calls()).hasSize(before);

        Long wrongEnvironmentCredential = fixture.saveReceiverKey(fixture.issueReceiverKey().rawApiKey());
        assertThatThrownBy(() -> fixture.createTarget(source, "wrong-environment", "wrong", wrongEnvironmentCredential))
                .isInstanceOf(ReleaseTargetIdentityConflictException.class);
        assertThat(fixture.promotions().targets(source)).noneMatch(value -> value.targetCode().equals("wrong-environment"));
        relay.overrideIdentities(call -> call.authenticatedWith(valid.rawApiKey())
                ? "{\"success\":true,\"data\":{\"targetEnvironmentId\":\"target-test\",\"targetAppCode\":\"secondary-app\"}}" : null);
        try {
            assertThatThrownBy(() -> fixture.replace(current.versionNo(), credential))
                    .isInstanceOfSatisfying(ApplicationException.class, failure ->
                            assertThat(failure.errorCode()).isEqualTo("METADATA_RELEASE_TARGET_APP_MISMATCH"));
            assertThat(fixture.targetRecord()).isEqualTo(current);
        } finally {
            relay.overrideIdentities(call -> null);
        }
        assertThat(fixture.promotions().push(source, bundle, current.id(), "prior-remains-usable").state())
                .isEqualTo(InstallationState.RECEIVED);

        var candidateKey = fixture.issueReceiverKey();
        var winnerKey = fixture.issueReceiverKey();
        Long candidateCredential = fixture.saveReceiverKey(candidateKey.rawApiKey());
        Long winnerCredential = fixture.saveReceiverKey(winnerKey.rawApiKey());
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        relay.overrideIdentities(call -> {
            if (call.authenticatedWith(candidateKey.rawApiKey())) {
                entered.countDown();
                await(release);
            }
            return null;
        });
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var loser = executor.submit(() -> fixture.replace(current.versionNo(), candidateCredential));
            try {
                assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
                var winner = fixture.replace(current.versionNo(), winnerCredential);
                assertThat(winner.versionNo()).isEqualTo(current.versionNo() + 1);
            } finally {
                release.countDown();
            }
            assertThatThrownBy(() -> loser.get(10, TimeUnit.SECONDS)).hasRootCauseInstanceOf(ApplicationException.class);
        } finally {
            release.countDown();
            relay.overrideIdentities(call -> null);
        }
        assertThat(fixture.sourceJdbc().queryForObject("""
                select count(*) from metadata_release_target_credential s join credential_binding b on b.id=s.binding_id
                where s.target_id=? and s.selected_credential_id=? and s.state='FAILED'
                    and b.status='UNBOUND' and b.fixed_material_version is null
                """, Long.class, current.id(), candidateCredential)).isOne();
        var activeSlot = fixture.sourceJdbc().queryForObject(
                "select credential_slot_id from metadata_release_target where id=?", Long.class, current.id());
        var reference = fixture.targetReferenceReader().resourceReference(source.securityContext(), CredentialScope.app(source.appId()), activeSlot);
        assertThat(reference.id()).isEqualTo(current.id());
        assertThat(reference.code()).isEqualTo(current.targetCode());
        assertThat(fixture.targetReferenceReader().resourceReference(other.securityContext(), CredentialScope.app(source.appId()), activeSlot)).isNull();
        assertThat(fixture.targetAuthority().targetReferences(source.securityContext(), List.of(current.id())))
                .containsKey(current.id()).satisfies(refs -> assertThat(refs.get(current.id()).credentialId()).isEqualTo(winnerCredential.toString()));
        assertThat(fixture.targetAuthority().targetReferences(other.securityContext(), List.of(current.id()))).isEmpty();
        int beforeForged = relay.calls().size();
        assertThatThrownBy(() -> fixture.transport().lookup(new ReleaseTransportPort.Execution() {
            @Override public ReleaseAccess access() { return source; }
            @Override public TargetRecord target() { return fixture.targetRecord(); }
        }, "forged-publication")).isInstanceOf(ApplicationException.class);
        assertThat(relay.calls()).hasSize(beforeForged);

        var revokedTarget = fixture.createTarget(source, "revoked-test", "target-test", credential);
        fixture.revokeCredential(credential);
        before = relay.calls().size();
        assertThatThrownBy(() -> fixture.promotions().push(source, bundle, revokedTarget.id(), "revoked-does-not-send"))
                .isInstanceOf(ApplicationException.class);
        assertThat(relay.calls()).hasSize(before);
    }

    @Test
    @Order(4)
    void aKeyBoundInThisAppCannotReachASecondOrigin() {
        var original = fixture.targetRecord();
        Long credential = fixture.credentialFor(original);
        try (var second = fixture.siblingReceiver()) {
            assertThatThrownBy(() -> fixture.promotions().createTarget(fixture.sourceAccess(), "second-origin",
                    original.targetEnvironmentId(), second.origin(), credential)).isInstanceOf(ApplicationException.class);
            assertThat(second.calls()).isEmpty();
        }
    }

    @Test
    @Order(5)
    void lostReceiverConflictCannotAttachOrRecordAnotherBundlesReceipt() {
        var original = fixture.targetRecord();
        var other = fixture.createTarget(fixture.sourceAccess(), "same-receiver-conflict", "target-test", fixture.credentialFor(original));
        Long first = fixture.publishSourceReport();
        Long second = fixture.attachmentBundle();
        String key = "same-receiver-different-bundle";
        var accepted = fixture.promotions().push(fixture.sourceAccess(), first, original.id(), key);
        int before = fixture.receiver().calls().size();
        fixture.receiver().dropResponses(call -> key.equals(call.idempotencyKey()));
        try {
            assertThatThrownBy(() -> fixture.promotions().push(fixture.sourceAccess(), second, other.id(), key))
                    .isInstanceOfSatisfying(ApplicationException.class, conflict ->
                            assertThat(conflict.errorCode()).isEqualTo("METADATA_RELEASE_IDEMPOTENCY_CONFLICT"));
        } finally {
            fixture.receiver().dropResponses(call -> false);
        }
        assertThat(fixture.sourceJdbc().queryForMap("""
                select target_installation_id,delivery_outcome from metadata_release_promotion where target_id=? and idempotency_key=?
                """, other.id(), key)).containsEntry("target_installation_id", null).containsEntry("delivery_outcome", "CONFLICT");
        var calls = fixture.receiver().calls();
        assertThat(calls.subList(before, calls.size())).noneMatch(call -> call.path().contains("/attachments/"));
        assertThat(calls.subList(before, calls.size())).filteredOn(call -> key.equals(call.idempotencyKey())).hasSize(1);
        int after = calls.size();
        assertThatThrownBy(() -> fixture.promotions().push(fixture.sourceAccess(), second, other.id(), key))
                .isInstanceOfSatisfying(ApplicationException.class, conflict ->
                        assertThat(conflict.errorCode()).isEqualTo("METADATA_RELEASE_IDEMPOTENCY_CONFLICT"));
        assertThat(fixture.receiver().calls()).hasSize(after);
        assertThat(fixture.targetJdbc().queryForObject("""
                select count(*) from metadata_release_attachment where installation_id=?
                """, Long.class, accepted.installationId())).isZero();

        String knownConflict = "same-receiver-known-conflict";
        fixture.promotions().push(fixture.sourceAccess(), first, original.id(), knownConflict);
        int beforeKnown = fixture.receiver().calls().size();
        for (int duplicate = 0; duplicate < 2; duplicate++) {
            assertThatThrownBy(() -> fixture.promotions().push(fixture.sourceAccess(), second, other.id(), knownConflict))
                    .isInstanceOfSatisfying(ApplicationException.class, conflict ->
                            assertThat(conflict.errorCode()).isEqualTo("METADATA_RELEASE_IDEMPOTENCY_CONFLICT"));
        }
        var knownCalls = fixture.receiver().calls();
        assertThat(knownCalls.subList(beforeKnown, knownCalls.size())).extracting(ReleaseReceiverTlsRelay.Call::method)
                .containsExactly("GET", "POST");
        assertThat(fixture.sourceJdbc().queryForObject("""
                select delivery_outcome from metadata_release_promotion where target_id=? and idempotency_key=?
                """, String.class, other.id(), knownConflict)).isEqualTo("CONFLICT");
    }

    @Test
    @Order(6)
    void completedPromotionKeepsItsReceiptLocallyAndDrainsTheOldPin() {
        var firstKey = fixture.issueReceiverKey();
        Long firstCredential = fixture.saveReceiverKey(firstKey.rawApiKey());
        var target = fixture.createTarget(fixture.sourceAccess(), "finished-drain", "target-test", firstCredential);
        Long binding = fixture.bindingFor(target);
        Long bundle = fixture.publishSourceReport();
        String key = "completed-and-drained";
        var original = fixture.promotions().push(fixture.sourceAccess(), bundle, target.id(), key);
        fixture.sourceJdbc().update("""
                update metadata_release_promotion set delivery_outcome=null,confirmed_receipt_state=null,
                    confirmed_bundle_digest=null,delivery_settled_at=null where app_id=? and target_id=? and idempotency_key=?
                """, fixture.sourceAccess().appId(), target.id(), key);
        int beforeHistoricalLookup = fixture.receiver().calls().size();
        assertThat(fixture.promotions().push(fixture.sourceAccess(), bundle, target.id(), key)).isEqualTo(original);
        var historicalCalls = fixture.receiver().calls();
        assertThat(historicalCalls.subList(beforeHistoricalLookup, historicalCalls.size()))
                .extracting(ReleaseReceiverTlsRelay.Call::method).containsExactly("GET", "GET");
        Long replacement = fixture.saveReceiverKey(fixture.issueReceiverKey().rawApiKey());
        var rebound = fixture.replace(target, target.versionNo(), replacement);
        assertThat(fixture.sourceJdbc().queryForObject("select status from credential_binding where id=?", String.class, binding))
                .isEqualTo("UNBOUND");
        int calls = fixture.receiver().calls().size();
        assertThat(fixture.promotions().push(fixture.sourceAccess(), bundle, rebound.id(), key)).isEqualTo(original);
        assertThat(fixture.receiver().calls()).hasSize(calls);
    }

    @Test
    @Order(7)
    void sameTlsOriginCannotMutateTheWrongEnvironmentAfterIdentity() throws Exception {
        var key = fixture.issueReceiverKey();
        var alternate = fixture.mirrorReceiverKeyInSource(key);
        var source = fixture.sourceAccess();
        var target = fixture.createTarget(source, "ingress-change", "target-test", fixture.saveReceiverKey(key.rawApiKey()));
        var relay = fixture.receiver();
        Long attachmentBundle = fixture.attachmentBundle();
        String bundleKey = "switched-ingress-bundle";
        relay.route(call -> call.path().endsWith("/v2/bundles") ? alternate : null);
        try {
            assertThatThrownBy(() -> fixture.promotions().push(source, attachmentBundle, target.id(), bundleKey))
                    .isInstanceOfSatisfying(ApplicationException.class, rejected -> {
                        assertThat(rejected.details()).containsEntry("targetHttpStatus", 409);
                        assertThat(rejected.details()).containsEntry("targetErrorCode", "METADATA_RELEASE_RECEIVER_DESTINATION_MISMATCH");
                    });
        } finally {
            relay.route(call -> null);
        }
        assertThat(fixture.sourceJdbc().queryForObject("select count(*) from metadata_release_installation where request_key=?",
                Long.class, bundleKey)).isZero();
        assertThat(fixture.targetJdbc().queryForObject("select count(*) from metadata_release_installation where request_key=?",
                Long.class, bundleKey)).isZero();
        assertThat(fixture.promotions().push(source, attachmentBundle, target.id(), bundleKey).state()).isEqualTo(InstallationState.RECEIVED);

        long originalWrongFiles = fixture.sourceJdbc().queryForObject("select count(*) from metadata_release_attachment", Long.class);
        String attachmentKey = "switched-ingress-attachment";
        relay.route(call -> call.path().contains("/attachments/") ? alternate : null);
        try {
            assertThatThrownBy(() -> fixture.promotions().push(source, attachmentBundle, target.id(), attachmentKey))
                    .isInstanceOfSatisfying(ApplicationException.class, rejected -> {
                        assertThat(rejected.details()).containsEntry("targetHttpStatus", 409);
                        assertThat(rejected.details()).containsEntry("targetErrorCode", "METADATA_RELEASE_RECEIVER_DESTINATION_MISMATCH");
                    });
        } finally {
            relay.route(call -> null);
        }
        assertThat(fixture.sourceJdbc().queryForObject("select count(*) from metadata_release_attachment", Long.class))
                .isEqualTo(originalWrongFiles);
        var receipt = fixture.promotions().push(source, attachmentBundle, target.id(), attachmentKey);
        assertThat(fixture.targetJdbc().queryForObject(
                "select count(*) from metadata_release_attachment where installation_id=? and state='AVAILABLE'",
                Long.class, receipt.installationId())).isOne();
    }

    @Test
    @Order(8)
    void concurrentFirstRegistrationAuthorizesOnlyOneOrigin() throws Exception {
        var original = fixture.targetRecord();
        var source = fixture.sourceAccess();
        String rawKey = fixture.issueReceiverKey().rawApiKey();
        Long credential = fixture.saveReceiverKey(rawKey);
        var start = new CountDownLatch(1);
        try (var second = fixture.siblingReceiver(); var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var firstRegistration = executor.submit(() -> {
                await(start);
                return fixture.promotions().createTarget(source, "first-use-one", original.targetEnvironmentId(),
                        original.serviceBaseUri(), credential);
            });
            var secondRegistration = executor.submit(() -> {
                await(start);
                return fixture.promotions().createTarget(source, "first-use-two", original.targetEnvironmentId(),
                        second.origin(), credential);
            });
            start.countDown();
            int accepted = 0;
            for (var registration : List.of(firstRegistration, secondRegistration)) {
                try {
                    assertThat(registration.get(10, TimeUnit.SECONDS).id()).isPositive();
                    accepted++;
                } catch (ExecutionException failure) {
                    assertThat(failure.getCause()).isInstanceOfSatisfying(ApplicationException.class, rejected ->
                            assertThat(rejected.errorCode()).isEqualTo("METADATA_RELEASE_CREDENTIAL_DESTINATION_MISMATCH"));
                }
            }
            assertThat(accepted).isOne();
            assertThat(Stream.concat(fixture.receiver().calls().stream(), second.calls().stream())
                    .filter(call -> call.authenticatedWith(rawKey)).map(ReleaseReceiverTlsRelay.Call::path).toList())
                    .containsExactly("/api/v1/metadata-releases/receiver/identity");
        }
    }

    @Test
    @Order(9)
    void unfinishedAttachmentKeepsItsPinAndCompletedCleanupRetriesLocally() {
        var source = fixture.sourceAccess();
        var key = fixture.issueReceiverKey();
        Long oldCredential = fixture.saveReceiverKey(key.rawApiKey());
        var initial = fixture.createTarget(source, "attachment-drain-retry", "target-test", oldCredential);
        Long binding = fixture.bindingFor(initial);
        Long bundle = fixture.attachmentBundle();
        String idempotency = "attachment-delivery-drain-retry";
        var relay = fixture.receiver();
        relay.dropResponses(call -> call.path().contains("/attachments/"));
        try {
            assertThatThrownBy(() -> fixture.promotions().push(source, bundle, initial.id(), idempotency))
                    .hasMessage("METADATA_RELEASE_TARGET_DELIVERY_UNCERTAIN");
        } finally {
            relay.dropResponses(call -> false);
        }
        var pending = fixture.sourceJdbc().queryForMap("""
                select target_installation_id,delivery_outcome from metadata_release_promotion where target_id=? and idempotency_key=?
                """, initial.id(), idempotency);
        assertThat(pending).containsEntry("delivery_outcome", null);
        assertThat(pending.get("target_installation_id")).isInstanceOf(Long.class);
        Long receiverInstallation = (Long) pending.get("target_installation_id");
        String beforeBinding = installationContentDigest(receiverInstallation);
        assertThat(fixture.bindRecoveredInstallation(receiverInstallation).installationId()).isEqualTo(receiverInstallation);
        assertThat(installationContentDigest(receiverInstallation)).isNotEqualTo(beforeBinding);
        var rebound = fixture.replace(initial, initial.versionNo(), fixture.saveReceiverKey(fixture.issueReceiverKey().rawApiKey()));
        assertThat(fixture.sourceJdbc().queryForObject("select status from credential_binding where id=?", String.class, binding))
                .isEqualTo("ACTIVE");
        var scope = CredentialScope.app(source.appId());
        var oldRoot = fixture.vault().get(source.securityContext(), scope, oldCredential);
        var rotate = new RotateCredentialCommand(scope, oldCredential, oldRoot.versionNo(),
                new CredentialMaterial.ApiKey(fixture.issueReceiverKey().rawApiKey()), null);
        assertThatThrownBy(() -> fixture.vault().rotate(source.securityContext(), rotate)).hasMessage("CREDENTIAL_MATERIAL_PINNED");

        fixture.sourceJdbc().execute("""
                create function fixture_fail_release_drain() returns trigger language plpgsql as $$
                begin
                    if new.id = TG_ARGV[0]::bigint and new.status = 'UNBOUND' then
                        raise exception 'fixture temporary cleanup failure';
                    end if;
                    return new;
                end;
                $$
                """);
        fixture.sourceJdbc().execute("""
                create trigger fixture_fail_release_drain before update on credential_binding
                for each row execute function fixture_fail_release_drain('%d')
                """.formatted(binding));
        ReleaseTransportPort.Receipt recovered;
        int beforeRecovery = relay.calls().size();
        try {
            recovered = fixture.promotions().push(source, bundle, rebound.id(), idempotency);
            assertThat(recovered.installationId()).isEqualTo(pending.get("target_installation_id"));
            assertThat(fixture.sourceJdbc().queryForObject("select status from credential_binding where id=?", String.class, binding))
                    .isEqualTo("ACTIVE");
        } finally {
            fixture.sourceJdbc().execute("drop trigger fixture_fail_release_drain on credential_binding");
            fixture.sourceJdbc().execute("drop function fixture_fail_release_drain()");
        }
        var recoveryCalls = relay.calls();
        assertThat(recoveryCalls.subList(beforeRecovery, recoveryCalls.size())).allSatisfy(call -> {
            assertThat(call.authenticatedWith(key.rawApiKey())).isTrue();
            assertThat(call.path()).doesNotEndWith("/v2/bundles");
        }).anyMatch(call -> call.path().contains("/attachments/"));
        assertThat(fixture.targetJdbc().queryForObject("""
                select count(*) from metadata_release_attachment where installation_id=? and state='AVAILABLE'
                """, Long.class, recovered.installationId())).isOne();
        assertThat(fixture.promotions().push(source, bundle, rebound.id(), idempotency)).isEqualTo(recovered);
        assertThat(relay.calls()).hasSameSizeAs(recoveryCalls);
        assertThat(fixture.sourceJdbc().queryForObject("select status from credential_binding where id=?", String.class, binding))
                .isEqualTo("UNBOUND");
        assertThat(fixture.vault().rotate(source.securityContext(), rotate).currentVersion()).isEqualTo(2L);
        try (var anotherOrigin = fixture.siblingReceiver()) {
            assertThatThrownBy(() -> fixture.promotions().createTarget(source, "retired-key-destination",
                    initial.targetEnvironmentId(), anotherOrigin.origin(), oldCredential))
                    .isInstanceOfSatisfying(ApplicationException.class, denied ->
                            assertThat(denied.errorCode()).isEqualTo("METADATA_RELEASE_CREDENTIAL_DESTINATION_MISMATCH"));
            assertThat(anotherOrigin.calls()).isEmpty();
        }
    }

    @Test
    @Order(10)
    void nextOwnedOperationRetiresAnExpiredStagedBinding() throws Exception {
        var source = fixture.sourceAccess();
        var original = fixture.targetRecord();
        String stagedKey = fixture.issueReceiverKey().rawApiKey();
        Long stagedCredential = fixture.saveReceiverKey(stagedKey);
        var dispatched = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var relay = fixture.receiver();
        relay.overrideIdentities(call -> {
            if (call.authenticatedWith(stagedKey)) {
                dispatched.countDown();
                await(release);
            }
            return null;
        });
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var candidate = executor.submit(() -> fixture.createTarget(source, "candidate-expires", "target-test", stagedCredential));
            try {
                assertThat(dispatched.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(fixture.sourceJdbc().update("""
                        update metadata_release_target_credential
                        set created_at=now()-interval '3 minutes',expires_at=now()-interval '1 minute'
                        where app_id=? and selected_credential_id=? and state='STAGED'
                        """, source.appId(), stagedCredential)).isOne();
                var valid = fixture.createTarget(source, "after-candidate-expiry", "target-test", fixture.credentialFor(original));
                assertThat(valid.id()).isPositive();
                assertThat(fixture.sourceJdbc().queryForMap("""
                        select s.state,b.status from metadata_release_target_credential s join credential_binding b on b.id=s.binding_id
                        where s.app_id=? and s.selected_credential_id=?
                        """, source.appId(), stagedCredential)).containsEntry("state", "FAILED").containsEntry("status", "UNBOUND");
            } finally {
                release.countDown();
            }
            assertThatThrownBy(() -> candidate.get(10, TimeUnit.SECONDS)).hasRootCauseInstanceOf(ApplicationException.class);
        } finally {
            release.countDown();
            relay.overrideIdentities(call -> null);
        }
        assertThat(fixture.promotions().targets(source)).noneMatch(target -> target.targetCode().equals("candidate-expires"));
    }

    @Test
    @Order(11)
    void discardedPredecessorCandidateCannotClaimTheActiveReceiversCredential() {
        var source = fixture.sourceAccess();
        var key = fixture.issueReceiverKey();
        Long credential = fixture.saveReceiverKey(key.rawApiKey());
        try (var discardedOrigin = fixture.siblingReceiver()) {
            var active = fixture.createTarget(source, "established-after-failed", "target-test", credential);
            insertPredecessorCandidate(active, credential, discardedOrigin.origin(), false);
            Long bundle = fixture.publishSourceReport();
            assertThat(fixture.promotions().push(source, bundle, active.id(), "active-after-failed-before-wire").state())
                    .isEqualTo(InstallationState.RECEIVED);
            assertThatThrownBy(() -> fixture.promotions().createTarget(source, "discarded-predecessor-origin",
                    active.targetEnvironmentId(), discardedOrigin.origin(), credential))
                    .isInstanceOf(ApplicationException.class);
            assertThat(discardedOrigin.calls()).isEmpty();
        }
    }

    @Test
    @Order(12)
    void conflictingDurablePredecessorAdmissionsDenyBothOriginsBeforeWire() {
        var source = fixture.sourceAccess();
        var key = fixture.issueReceiverKey();
        Long credential = fixture.saveReceiverKey(key.rawApiKey());
        try (var other = fixture.siblingReceiver()) {
            var active = fixture.createTarget(source, "established-with-conflicting-history", "target-test", credential);
            insertPredecessorCandidate(active, credential, other.origin(), true);
            int before = fixture.receiver().calls().size();
            assertThatThrownBy(() -> fixture.promotions().createTarget(source, "ambiguous-earlier-origin",
                    active.targetEnvironmentId(), other.origin(), credential))
                    .isInstanceOf(ApplicationException.class);
            assertThatThrownBy(() -> fixture.promotions().push(source, fixture.publishSourceReport(),
                    active.id(), "ambiguous-established-origin")).isInstanceOf(ApplicationException.class);
            assertThat(fixture.receiver().calls()).hasSize(before);
            assertThat(other.calls()).isEmpty();
        }
    }

    private void insertPredecessorCandidate(TargetRecord active, Long credential, java.net.URI origin, boolean admitted) {
        var source = fixture.sourceAccess();
        Long slot = io.saasforge.common.id.MybatisPlusIdGenerator.nextId();
        fixture.sourceJdbc().update("""
                insert into metadata_release_target_credential
                    (id,app_id,target_id,target_code,target_environment_id,target_app_code,service_base_url,security_revision,
                     selected_credential_id,selected_material_version,state,actor_id,operation_tenant_id,session_id,created_at,expires_at)
                values (?,?,?,'prior-candidate',?,?,?,0,?,1,'FAILED',?,?,?,now()-interval '3 minutes',now()-interval '1 minute')
                """, slot, active.appId(), slot, active.targetEnvironmentId(), active.targetAppCode(), origin.toASCIIString(),
                credential, source.actor().id(), source.operationTenantId(), source.securityContext().sessionId());
        if (admitted) {
            fixture.sourceJdbc().update("""
                    insert into metadata_release_credential_dispatch
                        (id,app_id,operation_tenant_id,requested_by,target_id,slot_id,operation,endpoint,dispatched_at)
                    values (?,?,?,?,?,?,'IDENTITY',?,now()-interval '2 minutes')
                    """, slot, active.appId(), source.operationTenantId(), source.actor().id(), slot, slot,
                    origin.resolve("/api/v1/metadata-releases/receiver/identity").toASCIIString());
        }
    }

    private String installationContentDigest(Long installation) {
        return fixture.targetJdbc().queryForObject("""
                select content_digest from metadata_release_installation where app_id=? and id=?
                """, String.class, TwoEnvironmentReportPromotionFixture.TARGET_APP_ID, installation);
    }

    private String bindingStatus(Long binding) {
        return fixture.sourceJdbc().queryForObject("select status from credential_binding where id=?", String.class, binding);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @Order(13)
    void variantKeyIsNotAnOriginalPublicationReceipt(boolean loseConflict) throws Exception {
        var source = fixture.sourceAccess();
        var receiverKey = fixture.issueReceiverKey();
        String rawKey = receiverKey.rawApiKey();
        String suffix = loseConflict ? "lost" : "known";
        var target = fixture.createTarget(source, "variant-collision-" + suffix, "target-test", fixture.saveReceiverKey(rawKey));
        Long bundle = fixture.attachmentBundle();
        String originalKey = "original-manifest-" + suffix + ":binding:900";
        var original = fixture.promotions().push(source, bundle, target.id(), originalKey);
        assertThat(fixture.bindRecoveredInstallation(original.installationId()).newVariant()).isFalse();
        assertThat(fixture.install(original.installationId())).isEqualTo(InstallationState.READY);
        var variant = fixture.changeTargetDataSourceBinding(original.installationId());
        assertThat(variant.newVariant()).isTrue();
        assertThat(variant.installationId()).isNotEqualTo(original.installationId());
        String collision = fixture.targetJdbc().queryForObject("""
                select variant.request_key
                from metadata_release_installation variant
                join metadata_release_installation original on original.app_id=variant.app_id
                    and original.id=variant.supersedes_installation_id
                    and original.bundle_id=variant.bundle_id and original.requested_by_id=variant.requested_by_id
                    and original.operation_tenant_id=variant.operation_tenant_id
                where variant.app_id=? and variant.id=? and original.id=?
                """, String.class, TwoEnvironmentReportPromotionFixture.TARGET_APP_ID, variant.installationId(), original.installationId());

        var relay = fixture.receiver();
        int before = relay.calls().size();
        if (loseConflict) relay.dropResponses(call -> collision.equals(call.idempotencyKey()));
        try {
            String expectedError = loseConflict ? "METADATA_RELEASE_TARGET_REJECTED" : "METADATA_RELEASE_IDEMPOTENCY_CONFLICT";
            assertThatThrownBy(() -> fixture.promotions().push(source, bundle, target.id(), collision))
                    .isInstanceOfSatisfying(ApplicationException.class, rejected ->
                            assertThat(rejected.errorCode()).isEqualTo(expectedError));
        } finally {
            relay.dropResponses(call -> false);
        }
        var attempts = relay.calls();
        assertThat(attempts.subList(before, attempts.size()))
                .filteredOn(call -> collision.equals(call.idempotencyKey())).hasSize(1);
        assertThat(attempts.subList(before, attempts.size())).noneMatch(call -> call.path().contains("/attachments/"));
        assertThat(fixture.sourceJdbc().queryForMap("""
                select target_installation_id,delivery_outcome from metadata_release_promotion
                where app_id=? and target_id=? and idempotency_key=?
                """, source.appId(), target.id(), collision))
                .containsEntry("target_installation_id", null)
                .containsEntry("delivery_outcome", loseConflict ? null : "CONFLICT");

        int beforeRetry = relay.calls().size();
        assertThatThrownBy(() -> fixture.promotions().push(source, bundle, target.id(), collision))
                .isInstanceOf(ApplicationException.class);
        var retried = relay.calls();
        if (loseConflict) {
            assertThat(retried.subList(beforeRetry, retried.size()))
                    .allMatch(call -> "GET".equals(call.method()))
                    .filteredOn(call -> call.path().contains("/v2/receipts/")).hasSize(1);
        } else {
            assertThat(retried).hasSize(beforeRetry);
        }

        assertThat(fixture.targetJdbc().queryForObject("""
                select count(*) from metadata_release_attachment where app_id=? and installation_id=?
                """, Long.class, TwoEnvironmentReportPromotionFixture.TARGET_APP_ID, variant.installationId())).isZero();
        for (boolean guarded : List.of(false, true)) {
            var missing = fixture.receiverReceipt(rawKey, collision, guarded);
            assertThat(missing.statusCode()).isEqualTo(400);
            assertThat(missing.body()).contains("METADATA_RELEASE_RECEIPT_NOT_FOUND");
            var recovered = fixture.receiverReceipt(rawKey, originalKey, guarded);
            assertThat(recovered.statusCode()).isEqualTo(200);
            assertThat(recovered.body()).contains(original.installationId().toString());
            if (guarded) assertThat(recovered.body()).contains(original.proof().bundleDigest());
        }
    }

    @Test
    @Order(14)
    void concurrentPromotionSendsOnceAndRechecksTheSessionBeforeEachRequest() throws Exception {
        var relay = fixture.receiver();
        var source = fixture.sourceAccess();
        var target = fixture.targetRecord();
        Long bundle = fixture.publishSourceReport();
        String key = "managed-release-concurrent-send";
        var firstReceived = new CountDownLatch(1);
        var allowFirstReceipt = new CountDownLatch(1);
        relay.dropResponses(call -> {
            if (key.equals(call.idempotencyKey())) {
                assertThat(fixture.sourceJdbc().queryForObject("""
                        select id from metadata_release_target where app_id=? and id=? for update nowait
                        """, Long.class, source.appId(), target.id())).isEqualTo(target.id());
                firstReceived.countDown();
                await(allowFirstReceipt);
            }
            return false;
        });
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> fixture.promotions().push(source, bundle, target.id(), key));
            try {
                assertThat(firstReceived.await(10, TimeUnit.SECONDS)).isTrue();
                var concurrent = fixture.promotions().push(source, bundle, target.id(), key);
                allowFirstReceipt.countDown();
                assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(concurrent);
                assertThat(relay.calls()).filteredOn(call -> key.equals(call.idempotencyKey())).hasSize(1);
            } finally {
                allowFirstReceipt.countDown();
            }
        } finally {
            relay.dropResponses(call -> false);
        }

        int beforeRevocation = relay.calls().size();
        relay.overrideIdentities(call -> {
            fixture.revokeSourceSession();
            return null;
        });
        try {
            var response = fixture.pushOverHttp(bundle, target.id(), "session-revoked-between-requests");
            assertThat(response.statusCode()).isEqualTo(401);
            assertThat(response.body()).contains("METADATA_RELEASE_CREDENTIAL_SESSION_UNAVAILABLE")
                    .doesNotContain("refresh session revoked");
        } finally {
            relay.overrideIdentities(call -> null);
        }
        var afterRevocation = relay.calls().subList(beforeRevocation, relay.calls().size());
        assertThat(afterRevocation).singleElement().satisfies(call -> assertThat(call.path()).endsWith("/identity"));
    }

    private String wireArtifactDigest(Long installationId) {
        return fixture.targetJdbc().queryForObject("""
                select artifact_digest from metadata_release_attachment where installation_id=? and state='AVAILABLE'
                """, String.class, installationId);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) throw new AssertionError("Timed out waiting for fixture release");
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Fixture interrupted");
        }
    }
}
