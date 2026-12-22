package io.saasforge.dataexchange.application.release;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExchangeCandidateBindingsTest {
    private static final NativeMetadataOwner OWNER = new NativeMetadataOwner(MetadataScope.TENANT, 11L, 7L);
    private static final NativeInstallationReference PLAN = new NativeInstallationReference(901L, 3, "a".repeat(64));

    @Test
    void independentArtifactMaterialsShareOnlyTheInstallationAndPlanAndKeepTheirOwnExactDigest() {
        var query = ref(OWNER, ExchangeResourceType.QUERY, 102L, 202L, new NativeInstallationReference(901L, 3, "f".repeat(64)));
        var provider = ref(OWNER, ExchangeResourceType.DATA_SOURCE, 101L, 201L, PLAN);
        var bindings = new ExchangeCandidateBindings(query, false, source(provider, 301L), null, null, null);
        assertThat(bindings.dataSource().candidate().preparation().materialDigest()).isEqualTo(PLAN.materialDigest());
        assertThat(bindings.ref().preparation().materialDigest()).isEqualTo("f".repeat(64));
        var changedProvider = ref(OWNER, ExchangeResourceType.DATA_SOURCE, 101L, 201L,
                new NativeInstallationReference(901L, 3, "e".repeat(64)));
        assertThat(new ExchangeCandidateBindings(query, false, source(changedProvider, 301L), null, null, null).digest())
                .isNotEqualTo(bindings.digest());
    }

    @Test
    void freezesCompleteDataSourceConfigurationAndIndependentEnabledIntent() {
        var ref = ref(OWNER, ExchangeResourceType.DATA_SOURCE, 101L, 201L, PLAN);
        var target = source(ref, 301L);
        var binding = new ExchangeCandidateBindings(ref, false, target, null, null, null);
        assertThat(binding.digest()).hasSize(64);
        assertThat(binding.digest()).isNotEqualTo(new ExchangeCandidateBindings(ref, true, target, null, null, null).digest());
        assertThat(binding.digest()).isNotEqualTo(new ExchangeCandidateBindings(ref, false, source(ref, 302L), null, null, null).digest());
        var differentPlan = ref(OWNER, ExchangeResourceType.DATA_SOURCE, 101L, 201L,
                new NativeInstallationReference(901L, 4, "a".repeat(64)));
        assertThat(binding.digest()).isNotEqualTo(new ExchangeCandidateBindings(differentPlan, false, source(differentPlan, 301L), null, null, null).digest());
    }

    @Test
    void rejectsWrongProviderOwnerAndDifferentInstallationInsteadOfTreatingCandidatesAsPublished() {
        var query = ref(OWNER, ExchangeResourceType.QUERY, 102L, 202L, PLAN);
        var source = ref(OWNER, ExchangeResourceType.DATA_SOURCE, 101L, 201L, PLAN);
        assertThat(new ExchangeCandidateBindings(query, false, source(source, 301L), null, null, null).dataSource().candidate()).isEqualTo(source);
        var otherTenant = ref(new NativeMetadataOwner(MetadataScope.TENANT, 11L, 8L), ExchangeResourceType.DATA_SOURCE, 101L, 201L, PLAN);
        assertThatThrownBy(() -> new ExchangeCandidateBindings(query, false, source(otherTenant, 301L), null, null, null))
                .hasMessage("EXCHANGE_INSTALLATION_BINDING_OWNER_INVALID");
        var otherPlan = ref(OWNER, ExchangeResourceType.DATA_SOURCE, 101L, 201L,
                new NativeInstallationReference(901L, 4, "a".repeat(64)));
        assertThatThrownBy(() -> new ExchangeCandidateBindings(query, false, source(otherPlan, 301L), null, null, null))
                .hasMessage("EXCHANGE_INSTALLATION_BINDING_PLAN_INVALID");
    }

    @Test
    void templateBindingsIncludeExactQueryFileAndRegisteredHandlerContract() {
        var template = ref(OWNER, ExchangeResourceType.TEMPLATE, 103L, 203L, PLAN);
        var queryRef = ref(OWNER, ExchangeResourceType.QUERY, 102L, 202L, PLAN);
        var query = new ExchangeCandidateBindings.QueryTarget(OWNER, 102L, 202L, "b".repeat(64), "c".repeat(64), queryRef);
        var workbook = new ExchangeCandidateBindings.Workbook(11L, 7L, "file-1", "d".repeat(64), 311,
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        var handler = new ExchangeCandidateBindings.Handler("registered-handler", "e".repeat(64));
        var binding = new ExchangeCandidateBindings(template, true, null, query, workbook, handler);
        var changedFile = new ExchangeCandidateBindings.Workbook(11L, 7L, "file-2", "d".repeat(64), 311, workbook.contentType());
        assertThat(binding.digest()).isNotEqualTo(new ExchangeCandidateBindings(template, true, null, query, changedFile, handler).digest());
        assertThat(binding.digest()).isNotEqualTo(new ExchangeCandidateBindings(template, true, null, query, workbook,
                new ExchangeCandidateBindings.Handler(handler.code(), "f".repeat(64))).digest());
        assertThatThrownBy(() -> new ExchangeCandidateBindings(template, true, null, query,
                new ExchangeCandidateBindings.Workbook(11L, 8L, "file-1", "d".repeat(64), 311, workbook.contentType()), handler))
                .hasMessage("EXCHANGE_INSTALLATION_FILE_OWNER_INVALID");
        assertThatThrownBy(() -> new ExchangeCandidateBindings(template, true, source(null, 301L), query, workbook, handler))
                .hasMessage("EXCHANGE_INSTALLATION_BINDING_TYPE_INVALID");
    }

    private static ExchangeCandidateBindings.DataSourceTarget source(ExchangeCandidateRef candidate, Long revision) {
        return new ExchangeCandidateBindings.DataSourceTarget(candidate == null ? OWNER : candidate.owner(), 101L, 201L,
                "b".repeat(64), revision, "c".repeat(64), "d".repeat(64), false, candidate);
    }

    private static ExchangeCandidateRef ref(NativeMetadataOwner owner, ExchangeResourceType type, Long resource, Long version,
                                           NativeInstallationReference plan) {
        return new ExchangeCandidateRef(owner, type, resource, version, plan, 9L, type.name());
    }
}
