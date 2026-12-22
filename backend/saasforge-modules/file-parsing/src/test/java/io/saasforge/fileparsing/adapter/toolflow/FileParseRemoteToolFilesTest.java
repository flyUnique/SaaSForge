package io.saasforge.fileparsing.adapter.toolflow;

import io.saasforge.file.application.FinalizeInternalArtifactCommand;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.file.application.InternalFileDescriptor;
import io.saasforge.file.application.VerifiedInternalArtifactUpload;
import io.saasforge.fileparsing.adapter.toolflow.remote.FileParseRemoteToolFiles;
import io.saasforge.fileparsing.core.stage.CompletedArtifactRef;
import io.saasforge.fileparsing.core.stage.FileParseResourceProfile;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPublicationContext;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowArtifactAuthorityPort;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;

class FileParseRemoteToolFilesTest {
    @Test void checksStorageOutsideTheFenceAndCompletesOnlyInsideTheCurrentOwnerTransaction() {
        var artifacts = mock(InternalArtifactApplicationService.class);
        var lease = mock(FileParseFlowNodeLease.class);
        when(lease.executionRef()).thenReturn("real-execution");
        var context = new FileParseFlowPublicationContext(new FileParseExecutionScope(7L, 21L, 100L), 300L, 1, "real-execution");
        var locked = new AtomicBoolean(); var current = new AtomicBoolean(true);
        var authority = new FileParseFlowArtifactAuthorityPort() {
            public FileParseFlowPublicationContext requireCurrent(FileParseFlowNodeLease value) {
                assertThat(value).isSameAs(lease); if (!current.get()) throw new IllegalStateException("stale"); return context;
            }
            public <T> T transact(FileParseFlowNodeLease value, Function<FileParseFlowPublicationContext,T> action) {
                requireCurrent(value); locked.set(true); try { return action.apply(context); } finally { locked.set(false); }
            }
        };
        var verified = mock(VerifiedInternalArtifactUpload.class);
        var descriptor = new InternalFileDescriptor("remote-output", "internal-output.json", "application/json", 2L, "a".repeat(64));
        when(artifacts.verifyUpload(any())).thenAnswer(call -> {
            assertThat(locked).isFalse(); assertThat(call.getArgument(0, FinalizeInternalArtifactCommand.class).sourceAppId()).isEqualTo(21L);
            assertThat(call.getArgument(0, FinalizeInternalArtifactCommand.class).executionReference()).isEqualTo("real-execution");
            return verified;
        });
        when(artifacts.finalizeVerifiedUpload(verified)).thenAnswer(call -> { assertThat(locked).isTrue(); return descriptor; });
        var files = new FileParseRemoteToolFiles(artifacts, authority, Clock.fixed(Instant.parse("2026-11-01T00:00:00Z"), ZoneOffset.UTC));
        var output = new CompletedArtifactRef("remote-output", "EXTRACTED_JSON", "application/json", 2L, "a".repeat(64));
        assertThat(files.complete(lease, output)).isEqualTo(descriptor);
        current.set(false);
        assertThatThrownBy(() -> files.complete(lease, output)).hasMessage("stale");
    }

    @Test void validatesOutputSlotsBeforeAllocatingAnyFilesAndNeverOverbooksTheTotalByteBudget() {
        var artifacts = mock(InternalArtifactApplicationService.class);
        var files = new FileParseRemoteToolFiles(artifacts, mock(FileParseFlowArtifactAuthorityPort.class), Clock.systemUTC());
        var limits = new FileParseResourceProfile(20, 64, 20 * 1024 * 1024, 60);
        var slots = files.slots(java.util.Map.of(FileParseArtifactRole.PREPROCESS_PAGE,"image/png",FileParseArtifactRole.EVIDENCE,"application/pdf"), limits);
        assertThat(slots).hasSize(21);
        assertThat(slots.stream().filter(slot->slot.role().equals("EVIDENCE")).findFirst().orElseThrow().types()).containsExactly("application/pdf");
        assertThatThrownBy(()->files.slots(java.util.Map.of(FileParseArtifactRole.EXTRACTED_JSON,"application/pdf"),limits)).isInstanceOf(IllegalArgumentException.class);
        assertThat(slots.stream().mapToLong(s -> s.maximumBytes()).sum()).isLessThanOrEqualTo(limits.maximumBytes());
        assertThat(slots.stream().map(s -> s.slotCode()).distinct().count()).isEqualTo(slots.size());
        assertThatThrownBy(() -> files.slots(java.util.Map.of(FileParseArtifactRole.INPUT,"application/json"), limits)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(artifacts);
    }
}
