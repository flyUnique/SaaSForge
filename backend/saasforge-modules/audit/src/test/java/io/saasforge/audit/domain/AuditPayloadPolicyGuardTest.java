package io.saasforge.audit.domain;

import io.saasforge.audit.event.AuditPayloadPersistencePolicy;
import io.saasforge.audit.event.AuditPayloadSensitivity;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuditPayloadPolicyGuardTest {
    @Test void consolidatedActionFieldsRejectUnboundedOrMistypedValues() {
        for (Map<String, Object> payload : java.util.List.<Map<String, Object>>of(Map.of("sessionId", "99"), Map.of("sessionId", 0L), Map.of("versionNo", -1), Map.of("versionNo", 1.5), Map.of("versionNo", Map.of("value", 1)))) {
            assertThatThrownBy(() -> AuditPayloadPolicyGuard.validate("STATUS_CHANGED", "MESSAGE_EVENT_RULE", AuditPayloadSensitivity.INTERNAL,
                    AuditPayloadPersistencePolicy.FULL_INTERNAL, payload)).isInstanceOf(IllegalArgumentException.class);
        }
        for (String reason : java.util.List.of("a".repeat(1001), "provider\nraw body", "https://provider.example/raw")) {
            assertThatThrownBy(() -> AuditPayloadPolicyGuard.validate("ROLLOUT_PAUSED", "METADATA_RELEASE", AuditPayloadSensitivity.INTERNAL,
                    AuditPayloadPersistencePolicy.FULL_INTERNAL, Map.of("reason", reason))).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void consolidatedActionsHaveOnlyTheirExactSafeFieldContract() {
        var payload = Map.<String, Object>of("versionNo", 3L, "ownerScope", "APP", "ownerAppId", 2L,
                "previousStatus", "ENABLED", "nextStatus", "DISABLED", "publishedRevisionId", 100L, "sessionId", 99L);
        assertThat(AuditPayloadPolicyGuard.validate("STATUS_CHANGED", "MESSAGE_EVENT_RULE", AuditPayloadSensitivity.INTERNAL,
                AuditPayloadPersistencePolicy.FULL_INTERNAL, payload)).isEqualTo(payload);
        assertThatThrownBy(() -> AuditPayloadPolicyGuard.validate("STATUS_CHANGED", "UNRELATED", AuditPayloadSensitivity.INTERNAL,
                AuditPayloadPersistencePolicy.FULL_INTERNAL, payload)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AuditPayloadPolicyGuard.validate("UNRELATED", "MESSAGE_EVENT_RULE", AuditPayloadSensitivity.INTERNAL,
                AuditPayloadPersistencePolicy.FULL_INTERNAL, payload)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AuditPayloadPolicyGuard.validate("STATUS_CHANGED", "MESSAGE_EVENT_RULE", AuditPayloadSensitivity.INTERNAL,
                AuditPayloadPersistencePolicy.FULL_INTERNAL, Map.of("content", "private content"))).isInstanceOf(IllegalArgumentException.class);
        assertThat(AuditPayloadPolicyGuard.validate("ROLLOUT_PAUSED", "METADATA_RELEASE", AuditPayloadSensitivity.INTERNAL,
                AuditPayloadPersistencePolicy.FULL_INTERNAL, Map.of("reason", "Hold for operational review", "sessionId", 99L)))
                .containsEntry("reason", "Hold for operational review");
    }


    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"reserve_internal_upload", "complete_internal_upload", "metadata_binding"})
    void boundedInternalFileUploadActionsHaveAnExplicitAuditContract(String sourceAction) {
        var payload = Map.<String, Object>of("fileCode", "FILE-001", "sourceAction", sourceAction,
                "bizType", "METADATA_RELEASE_ATTACHMENT", "bizId", "101", "executionReference", "metadata-attachment:101");
        assertThat(AuditPayloadPolicyGuard.validate("file.asset.accessed", "file_asset", AuditPayloadSensitivity.SECRET_REF,
                AuditPayloadPersistencePolicy.SUMMARY_ONLY, payload)).isEqualTo(payload);
    }

    @Test
    void fileSecretReferencesPreserveExactOwnerTenantIds() {
        for (String ownerTenantId : java.util.List.of("1", "9007199254740999", "9223372036854775807")) {
            Map<String, Object> payload = Map.of("fileCode", "FILE-001", "sourceAction", "download",
                    "fileOwnerTenantId", ownerTenantId);
            assertThat(AuditPayloadPolicyGuard.validate("file.asset.downloaded", "file_asset",
                    AuditPayloadSensitivity.SECRET_REF, AuditPayloadPersistencePolicy.SUMMARY_ONLY, payload))
                    .containsEntry("fileOwnerTenantId", ownerTenantId);
        }
    }

    @Test
    void fileOwnerTenantReferenceRequiresCanonicalPositiveLongString() {
        for (Object invalid : java.util.List.of(9L, 9, 9.0, "0", "-1", "+1", "01", " 9", "9 ",
                "9.0", "1e3", "9223372036854775808", "owner-9", Map.of("id", "9"), java.util.List.of("9"))) {
            Map<String, Object> payload = Map.of("fileCode", "FILE-001", "sourceAction", "download",
                    "fileOwnerTenantId", invalid);
            assertThatThrownBy(() -> AuditPayloadPolicyGuard.validate("file.asset.downloaded", "file_asset",
                    AuditPayloadSensitivity.SECRET_REF, AuditPayloadPersistencePolicy.SUMMARY_ONLY, payload))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("file owner tenant reference must be a positive Long string");
        }
    }

    @Test
    void fileOwnerTenantReferenceCannotExpandOtherSecretReferenceContracts() {
        for (String action : java.util.List.of("file.asset.downloaded", "document.rendered")) {
            for (String resourceType : java.util.List.of("file_asset", "document")) {
                if (action.equals("file.asset.downloaded") && resourceType.equals("file_asset")) continue;
                assertThatThrownBy(() -> AuditPayloadPolicyGuard.validate(action, resourceType,
                        AuditPayloadSensitivity.SECRET_REF, AuditPayloadPersistencePolicy.SUMMARY_ONLY,
                        Map.of("fileOwnerTenantId", "9007199254740999")))
                        .isInstanceOf(IllegalArgumentException.class)
                        .hasMessageContaining("File audit SECRET_REF payload field is not allowed");
            }
        }
    }

    @Test void publicationAuditHasBoundedExplicitReasonContractAndRoundTripsIds() throws Exception {
        var payload = publicationRequest();
        assertThat(AuditPayloadPolicyGuard.validate("metadata.publication.requested", "METADATA_PUBLICATION",
                AuditPayloadSensitivity.INTERNAL, AuditPayloadPersistencePolicy.FULL_INTERNAL, payload)).containsEntry("reason", "审批通过后发布");
        var mapper = new tools.jackson.databind.json.JsonMapper();
        java.util.Map<String, Object> roundTrip = mapper.readValue(mapper.writeValueAsString(payload), new tools.jackson.core.type.TypeReference<java.util.Map<String, Object>>() { });
        assertThat(AuditPayloadPolicyGuard.validate("metadata.publication.requested", "METADATA_PUBLICATION",
                AuditPayloadSensitivity.INTERNAL, AuditPayloadPersistencePolicy.FULL_INTERNAL, roundTrip)).containsEntry("reason", "审批通过后发布");
        payload.put("reason", "a".repeat(1001));
        assertThatThrownBy(() -> AuditPayloadPolicyGuard.validate("metadata.publication.requested", "METADATA_PUBLICATION",
                AuditPayloadSensitivity.INTERNAL, AuditPayloadPersistencePolicy.FULL_INTERNAL, payload)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void publicationAuditRejectsArbitrarySnapshotsAndInconsistentResultFacts() {
        var payload = publicationRequest();
        payload.put("snapshot", "full configuration");
        assertThatThrownBy(() -> AuditPayloadPolicyGuard.validate("metadata.publication.requested", "METADATA_PUBLICATION",
                AuditPayloadSensitivity.INTERNAL, AuditPayloadPersistencePolicy.FULL_INTERNAL, payload)).isInstanceOf(IllegalArgumentException.class);
        payload.remove("snapshot");
        payload.put("callOutcome", "FAILURE");
        payload.put("failureCode", "PUBLISH_DENIED");
        assertThat(AuditPayloadPolicyGuard.validate("metadata.publication.completed", "METADATA_PUBLICATION",
                AuditPayloadSensitivity.INTERNAL, AuditPayloadPersistencePolicy.FULL_INTERNAL, payload)).containsEntry("callOutcome", "FAILURE");
        payload.put("resultRevisionId", 81L);
        assertThatThrownBy(() -> AuditPayloadPolicyGuard.validate("metadata.publication.completed", "METADATA_PUBLICATION",
                AuditPayloadSensitivity.INTERNAL, AuditPayloadPersistencePolicy.FULL_INTERNAL, payload)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void publicationRevisionReferenceCannotCarryRawConfigurationOrUrls() {
        for (String invalid : java.util.List.of("{\"secret\":\"value\"}", "https://example.com/config", "plain configuration body")) {
            var payload = publicationRequest(); payload.put("contentRevision", invalid);
            assertThatThrownBy(() -> AuditPayloadPolicyGuard.validate("metadata.publication.requested", "METADATA_PUBLICATION",
                    AuditPayloadSensitivity.INTERNAL, AuditPayloadPersistencePolicy.FULL_INTERNAL, payload)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    private static java.util.LinkedHashMap<String, Object> publicationRequest() {
        var payload = new java.util.LinkedHashMap<String, Object>();
        payload.put("operationId", "operation-1"); payload.put("targetScope", "APP"); payload.put("targetAppId", 2L);
        payload.put("resourceType", "WORKFLOW_TEMPLATE"); payload.put("resourceKey", "9007199254740999"); payload.put("revisionId", 81L);
        payload.put("contentRevision", "9007199254740999"); payload.put("publicationAction", "PUBLISH"); payload.put("reason", "审批通过后发布");
        return payload;
    }

    @Test
    void summaryPayloadAllowsCanonicalHexDigestEvenWhenDigestLooksNumeric() {
        String numericLookingDigest = "05" + "0".repeat(62);

        Map<String, Object> validated = AuditPayloadPolicyGuard.validate(
                "agent.thread.created",
                "agent_thread",
                AuditPayloadSensitivity.INTERNAL,
                AuditPayloadPersistencePolicy.SUMMARY_ONLY,
                Map.of(
                        "digest", numericLookingDigest,
                        "contentDigest", numericLookingDigest
                )
        );

        assertThat(validated)
                .containsEntry("digest", numericLookingDigest)
                .containsEntry("contentDigest", numericLookingDigest);
    }

    @Test
    void summaryPayloadStillRejectsCanonicalHexUnderPlainContentField() {
        String digest = "a".repeat(64);

        assertThatThrownBy(() -> AuditPayloadPolicyGuard.validate(
                "agent.thread.created",
                "agent_thread",
                AuditPayloadSensitivity.INTERNAL,
                AuditPayloadPersistencePolicy.SUMMARY_ONLY,
                Map.of("content", digest)
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("prohibited audit payload field: payload.content");
    }
    @Test
    void genericSummaryAcceptsActionOutcomeCodesAndExactLongIds() {
        Map<String, Object> summary = Map.of("sourceAction", "CREATE_DATASET", "auditOutcome", "DENIED",
                "versionId", "2105404636205678594", "versionIds", java.util.List.of("2105404636205678594"));
        assertThat(AuditPayloadPolicyGuard.validate("resource.created", "resource", AuditPayloadSensitivity.INTERNAL,
                AuditPayloadPersistencePolicy.SUMMARY_ONLY, summary)).isEqualTo(summary);
    }

    @Test
    void summaryIdsCannotHideSensitiveFieldsOrNonCanonicalNumericReferences() {
        for (var summary : java.util.List.of(Map.<String, Object>of("accountId", "2105404636205678594"),
                Map.<String, Object>of("versionId", "9223372036854775808"),
                Map.<String, Object>of("versionId", "02105404636205678594"))) {
            assertThatThrownBy(() -> AuditPayloadPolicyGuard.validate("resource.created", "resource",
                    AuditPayloadSensitivity.INTERNAL, AuditPayloadPersistencePolicy.SUMMARY_ONLY, summary))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
