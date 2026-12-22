package io.saasforge.contract.domain;

import io.saasforge.contract.domain.ContractTemplateDefinition.DocumentPin;
import io.saasforge.contract.domain.ContractTemplateDefinition.NativeIdentities;
import io.saasforge.contract.domain.ContractTemplateDefinition.Policy;
import io.saasforge.contract.domain.ContractTemplateDefinition.TargetOption;
import io.saasforge.contract.domain.ContractTemplateDefinition.TargetOptions;
import io.saasforge.esign.domain.EsignSignAction;
import io.saasforge.esign.domain.EsignSignFieldPositionType;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.esign.domain.EsignSignerType;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ContractTemplateDefinitionTest {
    @Test void nativeSnapshotsHaveStableExactJsonNumbersAcrossPersistence() {
        var input = Map.<String, Object>of("integer", 2, "large", 9007199254740993L,
                "decimal", new java.math.BigDecimal("1.2500"));
        var restored = Map.<String, Object>of("integer", java.math.BigInteger.valueOf(2),
                "large", new java.math.BigInteger("9007199254740993"), "decimal", new java.math.BigDecimal("1.25"));
        assertThat(ContractSigningDomainSupport.immutableSnapshot(input))
                .isEqualTo(ContractSigningDomainSupport.immutableSnapshot(restored));
    }

    @Test void completeDefinitionRewritesOnlyGenuineTargetIdentitiesAndKeepsIndependentPreviewEmpty() {
        var nested = new ArrayList<Object>(List.of("initial")); var sample = new LinkedHashMap<String, Object>(); sample.put("name", nested);
        var signerType = EsignSignerType.values()[0]; var action = EsignSignAction.values()[0]; var mode = EsignSignMode.values()[0];
        var signer = new ContractSignerDefinition("signer", Set.of(signerType), "Signer", "BUSINESS_PARTY", 1, true);
        var field = new ContractSignFieldDefinition("field", "signer", Map.of(signerType, action), EsignSignFieldPositionType.COORDINATE,
                1, "10", "20", "30", "40", null, null, null, null, null, ContractSignFieldDefinition.CoordinateOrigin.PDF_BOTTOM_LEFT);
        var options = new TargetOptions(List.of(new TargetOption(901L, true)), List.of(new TargetOption(902L, true)), List.of(new TargetOption(903L, false)));
        var definition = new ContractTemplateDefinition("CONTRACT_ONE", "Contract", "generic-scene", "Description", "Version name",
                new DocumentPin(83L, 801L, 802L, 803L), Map.of("properties", Map.of("name", Map.of("type", "array"))),
                List.of(signer), List.of(field), sample, "Complete change", new Policy(mode, 30, true), options);
        nested.add("changed");
        var ids = new NativeIdentities(83L, 1001L, 1002L, 7, 1003L, List.of(1004L), List.of(1005L), List.of(1006L));
        var version = definition.withNativeIdentities(ids, 42L, Instant.parse("2026-10-05T00:00:00Z"));
        assertThat(version.id()).isEqualTo(1002L); assertThat(version.appId()).isEqualTo(83L); assertThat(version.templateId()).isEqualTo(1001L);
        assertThat(version.documentRevisionId()).isEqualTo(802L); assertThat(version.documentMappingId()).isEqualTo(803L);
        assertThat(version.versionNo()).isEqualTo(7); assertThat(version.signerSchema()).containsExactly(signer); assertThat(version.signFieldSchema()).containsExactly(field);
        assertThat(version.sampleData().get("name")).isEqualTo(List.of("initial")); assertThat(version.signingPolicy().id()).isEqualTo(1003L);
        assertThat(version.signingPolicy().templateVersionId()).isEqualTo(1002L); assertThat(version.signingPolicy().signDeadlineDays()).isEqualTo(30);
        assertThat(version.signingOptions().entities().getFirst().id()).isEqualTo(1004L); assertThat(version.signingOptions().entities().getFirst().signingEntityId()).isEqualTo(901L);
        assertThat(version.signingOptions().signers().getFirst().signingAuthorizationId()).isEqualTo(902L);
        assertThat(version.signingOptions().seals().getFirst().sealProfileId()).isEqualTo(903L); assertThat(version.signingOptions().seals().getFirst().defaultOption()).isFalse();
        assertThat(version.status()).isEqualTo(ContractTemplateVersionStatus.DRAFT); assertThat(version.rowVersionNo()).isZero();
        assertThat(version.previewInputHash()).isNull(); assertThat(version.previewPdfChecksum()).isNull(); assertThat(version.previewPageCount()).isNull();
        assertThat(version.validationStatus()).isEqualTo("NOT_VALIDATED"); assertThat(version.createdBy()).isEqualTo(42L);
        assertThatThrownBy(() -> definition.withNativeIdentities(new NativeIdentities(2L, 1001L, 1002L, 7, 1003L, List.of(1004L), List.of(1005L), List.of(1006L)), 42L, Instant.now()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> definition.withNativeIdentities(new NativeIdentities(83L, 1001L, 1002L, 7, 1003L, List.of(), List.of(1005L), List.of(1006L)), 42L, Instant.now()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
