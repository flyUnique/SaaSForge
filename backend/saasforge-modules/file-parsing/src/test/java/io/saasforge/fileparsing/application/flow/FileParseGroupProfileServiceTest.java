package io.saasforge.fileparsing.application.flow;

import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.flow.FileParseUnitProfileBinding;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseDocumentProfilePort.RequestGroups;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.when;

class FileParseGroupProfileServiceTest {
    private final FileParseExecutionScope scope = new FileParseExecutionScope(7L, 11L, 9L);
    private final FileParseProfileRepository profiles = mock(FileParseProfileRepository.class);
    private final FileParseExecutionUnitRepository units = mock(FileParseExecutionUnitRepository.class, CALLS_REAL_METHODS);
    private final FileParseGroupProfileService service = new FileParseGroupProfileService(profiles, units);

    @Test void onePageLoadsEachCurrentProfileOnceAcrossRequestsButChecksEveryFrozenHandler() {
        var other = new FileParseExecutionScope(7L, 11L, 10L);
        var target = version(31L, "target");
        when(profiles.findVersionById(11L, 31L)).thenReturn(Optional.of(target));
        doReturn(List.of(new FileParseUnitProfileBinding(scope, 21L, 31L, "target")))
                .when(units).findProfileBindings(scope);
        doReturn(List.of()).when(units).findProfileBindings(other);
        doReturn(List.of(new FileParseUnitProfileBinding(scope, 21L, 31L, "target")))
                .when(units).findProfileBindings(7L, 11L, List.of(9L, 10L));
        var queries = List.of(new RequestGroups(scope, List.of(21L), 30L),
                new RequestGroups(other, java.util.Collections.singletonList(null), 31L));
        var result = service.resolveForRequests(7L, 11L, queries);
        assertThat(result.get(scope).get(21L)).isSameAs(target);
        assertThat(result.get(other).get(null)).isSameAs(target);
        verify(profiles, times(1)).findVersionById(11L, 31L);
        verify(units).findProfileBindings(7L, 11L, List.of(9L, 10L));
        verify(units, never()).findProfileBindings(scope);
        verify(units, never()).findProfileBindings(other);

        doReturn(List.of(new FileParseUnitProfileBinding(scope, 21L, 31L, "target"),
                new FileParseUnitProfileBinding(other, 22L, 31L, "wrong")))
                .when(units).findProfileBindings(7L, 11L, List.of(9L, 10L));
        assertThatThrownBy(() -> service.resolveForRequests(7L, 11L,
                List.of(queries.getFirst(), new RequestGroups(other, List.of(22L), 30L))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("frozen target");
    }

    @Test void unexpectedBatchBindingsFailBeforeAnyProfileRead() {
        for (var foreign : List.of(new FileParseExecutionScope(8L, 11L, 9L),
                new FileParseExecutionScope(7L, 12L, 9L), new FileParseExecutionScope(7L, 11L, 999L))) {
            doReturn(List.of(new FileParseUnitProfileBinding(foreign, 21L, 31L, "target")))
                    .when(units).findProfileBindings(7L, 11L, List.of(9L));
            assertThatThrownBy(() -> service.resolveForRequests(7L, 11L,
                    List.of(new RequestGroups(scope, List.of(21L), 30L))))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("another execution scope");
        }
        org.mockito.Mockito.verifyNoInteractions(profiles);
    }

    @Test void emptyAndDuplicateRequestBatchesCannotTriggerAnUnboundedRead() {
        assertThat(service.resolveForRequests(7L, 11L, List.of())).isEmpty();
        var query = new RequestGroups(scope, List.of(), 30L);
        assertThat(service.resolveForRequests(7L, 11L, List.of(query)).get(scope)).isEmpty();
        assertThatThrownBy(() -> service.resolveForRequests(7L, 11L, List.of(query, query)))
                .isInstanceOf(IllegalArgumentException.class);
        org.mockito.Mockito.verifyNoInteractions(units, profiles);
    }

    @Test void deferredAssemblyForwardsThePageBatchWithoutDegradingToPerRequestResolution() {
        var delegate = mock(io.saasforge.fileparsing.port.FileParseDocumentProfilePort.class);
        var queries = List.of(new RequestGroups(scope, List.of(21L), 30L));
        var expected = Map.of(scope, Map.of(21L, version(31L, "target")));
        when(delegate.resolveForRequests(7L, 11L, queries)).thenReturn(expected);
        assertThat(new DelegatingFileParseDocumentProfiles(() -> delegate).resolveForRequests(7L, 11L, queries))
                .isSameAs(expected);
        verify(delegate).resolveForRequests(7L, 11L, queries);
        verify(delegate, never()).resolveForGroups(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test void pageProfileReuseNeverSurvivesToTheNextCallAndForeignScopesAreRejectedFirst() {
        var target = version(31L, "target");
        when(profiles.findVersionById(11L, 31L)).thenReturn(Optional.of(target));
        doReturn(List.of(new FileParseUnitProfileBinding(scope, 21L, 31L, "target")))
                .when(units).findProfileBindings(scope);
        var queries = List.of(new RequestGroups(scope, List.of(21L), 30L));
        assertThat(service.resolveForRequests(7L, 11L, queries).get(scope).get(21L)).isSameAs(target);
        when(target.status()).thenReturn(FileParseProfileVersion.Status.RETIRED);
        assertThatThrownBy(() -> service.resolveForRequests(7L, 11L, queries))
                .isInstanceOf(IllegalStateException.class);
        verify(profiles, times(2)).findVersionById(11L, 31L);
        for (var foreign : List.of(new FileParseExecutionScope(8L, 11L, 9L), new FileParseExecutionScope(7L, 12L, 9L))) {
            assertThatThrownBy(() -> service.resolveForRequests(7L, 11L,
                    List.of(new RequestGroups(foreign, List.of(21L), 30L))))
                    .isInstanceOf(IllegalArgumentException.class);
            verify(units, never()).findProfileBindings(foreign);
        }
    }

    @Test void groupUsesItsFrozenTargetAndUnroutedGroupUsesRequestProfile() {
        var root = version(30L, "root"); var target = version(31L, "target");
        when(profiles.findVersionById(11L, 30L)).thenReturn(Optional.of(root));
        when(profiles.findVersionById(11L, 31L)).thenReturn(Optional.of(target));
        when(units.findByRequest(scope)).thenReturn(List.of(unit("p1", 21L, 31L, "target")));
        assertThat(service.resolve(scope, 21L, 30L)).isSameAs(target);
        assertThat(service.resolve(scope, 22L, 30L)).isSameAs(root);
    }

    @Test void aGroupCannotBindMultipleBusinessProfilesOrReuseAnotherAppsPlan() {
        when(units.findByRequest(scope)).thenReturn(List.of(unit("p1", 21L, 31L, "target"), unit("p2", 21L, 32L, "other")));
        assertThatThrownBy(() -> service.resolve(scope, 21L, 30L)).isInstanceOf(IllegalStateException.class);
        var foreign = unit("p1", 21L, 31L, "target");
        when(units.findByRequest(new FileParseExecutionScope(7L, 12L, 9L))).thenReturn(List.of(foreign));
        assertThatThrownBy(() -> service.resolve(new FileParseExecutionScope(7L, 12L, 9L), 21L, 30L))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void aRetiredOrMismatchedTargetCannotBeUsedForLaterBusinessValidation() {
        var target = version(31L, "target"); when(target.status()).thenReturn(FileParseProfileVersion.Status.RETIRED);
        when(profiles.findVersionById(11L, 31L)).thenReturn(Optional.of(target));
        when(units.findByRequest(scope)).thenReturn(List.of(unit("p1", 21L, 31L, "target")));
        assertThatThrownBy(() -> service.resolve(scope, 21L, 30L)).isInstanceOf(IllegalStateException.class);
    }
    @Test void twoHundredGroupsUseOneLightweightReadAndOneLookupPerDistinctProfileIncludingNullRoot() {
        var snapshots = java.util.stream.LongStream.range(21, 221)
                .mapToObj(group -> unit("p" + group, group, group % 2 == 0 ? 31L : 32L,
                        group % 2 == 0 ? "target-a" : "target-b")).toList();
        var bindings = snapshots.stream().map(unit -> new FileParseUnitProfileBinding(unit.scope(),
                unit.plan().groupId(), unit.plan().profileVersionId(), unit.plan().businessHandlerCode())).toList();
        when(units.findByRequest(scope)).thenReturn(snapshots);
        doReturn(bindings).when(units).findProfileBindings(scope);
        var root = version(30L, "root"); var first = version(31L, "target-a"); var second = version(32L, "target-b");
        when(profiles.findVersionById(11L, 30L)).thenReturn(Optional.of(root));
        when(profiles.findVersionById(11L, 31L)).thenReturn(Optional.of(first));
        when(profiles.findVersionById(11L, 32L)).thenReturn(Optional.of(second));
        var groups = new java.util.ArrayList<Long>(); groups.add(null);
        groups.addAll(java.util.stream.LongStream.range(21, 221).boxed().toList()); groups.add(21L);
        var resolved = service.resolveForGroups(scope, groups, 30L);
        assertThat(resolved).hasSize(201);
        assertThat(resolved.get(null)).isSameAs(root);
        assertThat(resolved.get(22L)).isSameAs(first);
        assertThat(resolved.get(21L)).isSameAs(second);
        assertThatThrownBy(() -> resolved.put(999L, root)).isInstanceOf(UnsupportedOperationException.class);
        verify(units, times(1)).findProfileBindings(scope);
        verify(units, never()).findByRequest(scope);
        verify(profiles, times(1)).findVersionById(11L, 30L);
        verify(profiles, times(1)).findVersionById(11L, 31L);
        verify(profiles, times(1)).findVersionById(11L, 32L);
    }

    @Test void batchResolutionReloadsCurrentProfileStateRatherThanCachingAcrossRequests() {
        var target = version(31L, "target");
        when(profiles.findVersionById(11L, 31L)).thenReturn(Optional.of(target));
        when(units.findByRequest(scope)).thenReturn(List.of(unit("p", 21L, 31L, "target")));
        doReturn(List.of(new FileParseUnitProfileBinding(scope, 21L, 31L, "target"))).when(units).findProfileBindings(scope);
        assertThat(service.resolveForGroups(scope, List.of(21L), 30L).get(21L)).isSameAs(target);
        when(target.status()).thenReturn(FileParseProfileVersion.Status.RETIRED);
        assertThatThrownBy(() -> service.resolveForGroups(scope, List.of(21L), 30L))
                .isInstanceOf(IllegalStateException.class);
        verify(profiles, times(2)).findVersionById(11L, 31L);
    }

    @Test void sharedProfileLookupStillChecksEachGroupsFrozenHandlerAndDetectsHandlerConflicts() {
        var target = version(31L, "target");
        when(profiles.findVersionById(11L, 31L)).thenReturn(Optional.of(target));
        when(units.findByRequest(scope)).thenReturn(List.of(unit("a", 21L, 31L, "target"), unit("b", 22L, 31L, "wrong")));
        assertThatThrownBy(() -> service.resolveForGroups(scope, List.of(21L, 22L), 30L))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("frozen target");
        when(units.findByRequest(scope)).thenReturn(List.of(unit("a", 21L, 31L, "target"), unit("b", 21L, 31L, "wrong")));
        assertThatThrownBy(() -> service.resolveForGroups(scope, List.of(21L), 30L))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("multiple business profiles");
    }

    private FileParseProfileVersion version(Long id, String handler) {
        var profile = mock(FileParseProfileVersion.class); when(profile.profileVersionId()).thenReturn(id);
        when(profile.appId()).thenReturn(11L); when(profile.businessHandlerCode()).thenReturn(handler);
        when(profile.status()).thenReturn(FileParseProfileVersion.Status.PUBLISHED); return profile;
    }
    private FileParseUnitSnapshot unit(String code, Long group, Long profile, String handler) {
        var plan = new FileParseUnitPlan(code, group, List.of(101L), profile, handler, "ocr", "1", Map.of(), "digest-" + code, null, FileParseUnitKind.ROOT, null);
        return new FileParseUnitSnapshot(101L, scope, plan, FileParseUnitSnapshot.State.PENDING, 1, 0, null, null, null, List.of(), null, true);
    }
}
