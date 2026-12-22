package io.saasforge.metadatarelease.core.application;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey;
import io.saasforge.metadatarelease.core.application.MetadataFinalStateValidator.CurrentDependency;
import io.saasforge.metadatarelease.core.application.MetadataFinalStateValidator.Selection;
import io.saasforge.metadatarelease.core.application.MetadataFinalStateValidator.SelectionMode;
import org.junit.jupiter.api.Test;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MetadataApplicationFinalStateTest {
    private final MetadataFinalStateValidator validator = new MetadataFinalStateValidator();
    private final NativeMetadataOwner owner = new NativeMetadataOwner(MetadataScope.APP, 1L, null);

    @Test void twoChartsRequiringDifferentCurrentVersionsOfOneDatasetAreRejectedBeforeWriting() {
        var first = selection("BI_DATASET_VERSION", "sales", "1", 101L, SelectionMode.CURRENT);
        var second = selection("BI_DATASET_VERSION", "sales", "2", 102L, SelectionMode.PINNED);
        var chartA = selection("BI_CHART", "chart-a", "1", 201L, SelectionMode.CURRENT);
        var chartB = selection("BI_CHART", "chart-b", "1", 202L, SelectionMode.CURRENT);
        var report = validator.validate(List.of(first,second,chartA,chartB),List.of(
                new CurrentDependency(chartA.source(),first.source()),new CurrentDependency(chartB.source(),second.source())));
        assertThat(report.valid()).isFalse();
        assertThat(report.issues()).extracting(issue -> issue.code()).contains("METADATA_APPLICATION_CURRENT_DEPENDENCY_CONFLICT");
    }

    @Test void exactPinnedDependenciesRemainDistinctAndCannotSilentlyBecomeTheLastVersion() {
        var first = selection("EXCHANGE_QUERY_VERSION", "query", "1", 101L, SelectionMode.PINNED);
        var second = selection("EXCHANGE_QUERY_VERSION", "query", "2", 102L, SelectionMode.CURRENT);
        assertThat(validator.validate(List.of(first,second),List.of()).valid()).isTrue();
        assertThat(validator.validate(List.of(first,second),List.of(new CurrentDependency(second.source(),first.source()))).valid()).isFalse();
    }

    @Test void conflictingCurrentWritersAndMissingExactDependenciesAreRejected() {
        var first = selection("BI_DATASET_VERSION", "sales", "1", 101L, SelectionMode.CURRENT);
        var second = selection("BI_DATASET_VERSION", "sales", "2", 102L, SelectionMode.CURRENT);
        assertThat(validator.validate(List.of(first,second),List.of()).issues()).extracting(issue -> issue.code())
                .contains("METADATA_APPLICATION_MULTIPLE_CURRENT_VERSIONS");
        assertThat(validator.validate(List.of(first),List.of(new CurrentDependency(first.source(),second.source()))).issues())
                .extracting(issue -> issue.code()).contains("METADATA_APPLICATION_DEPENDENCY_MISSING");
    }

    @Test void explicitlyReusedSameNativeVersionIsOneCurrentHeadWithoutLosingEitherSourceIdentity() {
        var first = selection("EXCHANGE_QUERY_VERSION", "query", "1", 101L, SelectionMode.CURRENT);
        var second = new Selection(ref("EXCHANGE_QUERY_VERSION", "query", "2"),first.key(),SelectionMode.CURRENT,101L,first.semanticDigest());
        assertThat(validator.validate(List.of(first,second),List.of(new CurrentDependency(second.source(),first.source()))).valid()).isTrue();
    }

    private Selection selection(String type,String code,String version,Long nativeVersion,SelectionMode mode) {
        return new Selection(ref(type,code,version),new ResourceKey(type,owner,code),mode,nativeVersion,
                String.format("%064x",nativeVersion));
    }
    private ArtifactRef ref(String type,String code,String version) {
        return new ArtifactRef(new ArtifactKey(type,"APP","app-a",null,code),"source",version,String.format("%064x",Long.parseLong(version)));
    }
}
