package io.saasforge.contract.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ContractSigningIdentityTest {

    private static final Instant NOW = Instant.parse("2026-08-09T08:00:00Z");

    @Test
    void authorizationIsEffectiveOnlyInsideItsActiveWindow() {
        ContractSigningAuthorization authorization = ContractSigningAuthorization.create(
                1401L,
                1L,
                1101L,
                1201L,
                ContractSigningCapacity.OPERATOR,
                Instant.parse("2026-08-01T00:00:00Z"),
                Instant.parse("2026-09-01T00:00:00Z"),
                NOW
        );

        assertThat(authorization.isEffective(Instant.parse("2026-08-01T00:00:00Z"))).isTrue();
        assertThat(authorization.isEffective(Instant.parse("2026-08-15T00:00:00Z"))).isTrue();
        assertThat(authorization.isEffective(Instant.parse("2026-09-01T00:00:00Z"))).isFalse();
        assertThat(authorization.disable(NOW.plusSeconds(1)).isEffective(NOW.plusSeconds(2))).isFalse();
    }

    @Test
    void entityCodeIsNormalizedAndSnapshotContainsNoProviderFields() {
        ContractSigningEntity entity = ContractSigningEntity.create(
                1101L,
                1L,
                " saasforge_hk ",
                " Platform Console Limited ",
                " CR-1001 ",
                " HK ",
                " Central ",
                NOW
        );

        assertThat(entity.entityCode()).isEqualTo("SAASFORGE_HK");
        assertThat(entity.entityName()).isEqualTo("Platform Console Limited");
        assertThat(entity.snapshot()).containsEntry("registrationNo", "CR-1001");
        assertThat(entity.snapshot().keySet()).noneMatch(key -> key.toLowerCase().startsWith("provider"));
        assertThatThrownBy(() -> entity.snapshot().put("entityName", "Changed"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void invalidAuthorizationWindowIsRejected() {
        assertThatThrownBy(() -> ContractSigningAuthorization.create(
                1401L,
                1L,
                1101L,
                1201L,
                ContractSigningCapacity.OPERATOR,
                Instant.parse("2026-09-01T00:00:00Z"),
                Instant.parse("2026-09-01T00:00:00Z"),
                NOW
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("effectiveTo must be after effectiveFrom");
    }

    @Test
    void disableIsAOneWayVersionedTransition() {
        ContractSigningEntity active = entity();

        ContractSigningEntity disabled = active.disable(NOW.plusSeconds(1));

        assertThat(disabled.status()).isEqualTo(ContractSigningIdentityStatus.DISABLED);
        assertThat(disabled.versionNo()).isEqualTo(1L);
        assertThat(disabled.updatedAt()).isEqualTo(NOW.plusSeconds(1));
        assertThatThrownBy(() -> disabled.disable(NOW.plusSeconds(2)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already disabled");
    }

    @Test
    void blankBusinessNamesAreRejected() {
        assertThatThrownBy(() -> ContractSigningEntity.create(
                1101L, 1L, "SAASFORGE", " ", null, null, null, NOW
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("entityName must not be blank");
        assertThatThrownBy(() -> ContractSignerProfile.create(
                1201L, 1L, "ALICE", " ", null, null, NOW
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("signerName must not be blank");
        assertThatThrownBy(() -> ContractSealProfile.create(
                1301L, 1L, 1101L, "COMPANY", " ", "COMPANY_SEAL", NOW
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sealName must not be blank");
    }

    @Test
    void selectionDeepCopiesSnapshotsAndNeverAcceptsProviderFields() {
        List<String> roles = new ArrayList<>(List.of("OPERATOR"));
        Map<String, Object> signerSnapshot = new HashMap<>();
        signerSnapshot.put("roles", roles);

        ContractSigningSelection selection = new ContractSigningSelection(
                1101L,
                1201L,
                1401L,
                1301L,
                entity().snapshot(),
                signerSnapshot,
                seal().snapshot()
        );
        roles.add("LEGAL_REPRESENTATIVE");

        assertThat(selection.signerSnapshot().get("roles"))
                .isEqualTo(List.of("OPERATOR"));
        assertThatThrownBy(() -> selection.signerSnapshot().put("signerName", "Changed"))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> new ContractSigningSelection(
                1101L,
                1201L,
                1401L,
                null,
                Map.of("providerOrganizationId", "provider-org-1"),
                Map.of(),
                Map.of()
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("provider fields are not allowed");
    }

    @Test
    void sensitiveStringRepresentationsAreRedacted() {
        ContractSigningEntity entity = entity();
        ContractSignerProfile signer = ContractSignerProfile.create(
                1201L,
                1L,
                "ALICE",
                "Alice",
                "85290000000",
                "alice@example.com",
                NOW
        );
        ContractSigningSelection selection = new ContractSigningSelection(
                1101L,
                1201L,
                1401L,
                1301L,
                entity.snapshot(),
                signer.snapshot(),
                seal().snapshot()
        );

        assertThat(entity.toString())
                .contains("registrationNo=<redacted>", "registeredAddress=<redacted>")
                .doesNotContain("CR-1001", "Central");
        assertThat(signer.toString())
                .contains("mobile=<redacted>", "email=<redacted>")
                .doesNotContain("85290000000", "alice@example.com");
        assertThat(selection.toString())
                .contains("snapshots=<redacted>")
                .doesNotContain("Platform Console Limited", "Alice");
    }

    private static ContractSigningEntity entity() {
        return ContractSigningEntity.create(
                1101L,
                1L,
                "SAASFORGE_HK",
                "Platform Console Limited",
                "CR-1001",
                "HK",
                "Central",
                NOW
        );
    }

    private static ContractSealProfile seal() {
        return ContractSealProfile.create(
                1301L,
                1L,
                1101L,
                "COMPANY_SEAL",
                "Company Seal",
                "COMPANY_SEAL",
                NOW
        );
    }
}
