package io.saasforge.sandbox.adapter.file;

import io.saasforge.file.application.CreateInternalArtifactCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileStorageWriteUnknownException;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.file.application.InternalFileDescriptor;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxArtifactArchiveWitness;
import io.saasforge.sandbox.port.SandboxArtifactOutputRequest;
import io.saasforge.sandbox.port.SandboxArtifactReference;
import io.saasforge.sandbox.port.SandboxArtifactSource;
import io.saasforge.sandbox.port.SandboxArtifactStagingRequest;
import io.saasforge.sandbox.port.SandboxWorkspaceArtifactRepository;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;
import io.saasforge.security.SecurityContext;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.TransientDataAccessResourceException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class FileSandboxArtifactAdapterTest {

    private static final SandboxRuntimeScope SCOPE = new SandboxRuntimeScope(10L, 2L);
    private static final Instant NOW = Instant.parse("2026-08-25T10:00:00Z");

    @Test
    void stagesInputBeforeAnyProcessOperationExistsWithTheRealSandboxAndAppAsSource() {
        for (long appId : new long[] {2L, 3L}) {
            var internalArtifacts = mock(InternalArtifactApplicationService.class);
            var artifacts = mock(SandboxWorkspaceArtifactRepository.class);
            var adapter = new FileSandboxArtifactAdapter(internalArtifacts, mock(FileApplicationService.class),
                    artifacts, () -> 501L, Clock.fixed(NOW, ZoneOffset.UTC),
                    id -> new io.saasforge.security.AppContext(id, "app-" + id, "App", 0L));
            when(internalArtifacts.createDirect(any())).thenReturn(
                    new InternalFileDescriptor("input-501", "request.json", "application/json", 3L, digest()));

            var reference = adapter.stageInput(new SandboxRuntimeScope(10L, appId), new SandboxArtifactStagingRequest(
                    7001L, "INPUT", new SandboxWorkspacePath("workspace/request.json"), "request.json",
                    "application/json", 3L, digest(), new BytesSource(new byte[] {1, 2, 3}, digest()), "staging-input-7001"));

            assertThat(reference.role()).isEqualTo("INPUT");
            verify(internalArtifacts).createDirect(argThat(command -> command.tenantId().equals(10L)
                    && command.appContext().appId().equals(appId)
                    && command.executionReference().equals("sandbox-input:7001")
                    && command.targetBinding().equals(new ExpectedFileBinding("SANDBOX_WORKSPACE_ARTIFACT", "7001", "INPUT"))));
            verify(artifacts).insert(argThat(row -> row.scope().sourceAppId().equals(appId)
                    && row.scope().tenantId().equals(10L) && row.operationId() == null));
        }
    }

    @Test
    void outputArchiveUsesGenericSandboxReferenceWithoutFileParsingBinding() {
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        FileApplicationService files = mock(FileApplicationService.class);
        SandboxWorkspaceArtifactRepository artifacts = mock(SandboxWorkspaceArtifactRepository.class);
        FileSandboxArtifactAdapter adapter = new FileSandboxArtifactAdapter(
                internalArtifacts,
                files,
                artifacts,
                () -> 501L,
                Clock.fixed(NOW, ZoneOffset.UTC),
                appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App " + appId, 0L)
        );
        when(internalArtifacts.createDirect(any())).thenReturn(new InternalFileDescriptor(
                "file-501",
                "internal-file-501.log",
                "text/plain",
                3L,
                digest()
        ));

        SandboxArtifactReference reference = adapter.archiveOutput(SCOPE, outputRequest());

        assertThat(reference.fileCode()).isEqualTo("file-501");
        verify(internalArtifacts).createDirect(argThat(command ->
                command.executionReference().equals("sandbox-operation:9001")
                        && command.targetBinding().equals(new ExpectedFileBinding(
                        "SANDBOX_WORKSPACE_ARTIFACT",
                        "7001",
                        "STDOUT"
                ))));
        verifyNoInteractions(files);
        ArgumentCaptor<SandboxWorkspaceArtifactRepository.SandboxWorkspaceArtifactRecord> record =
                ArgumentCaptor.forClass(SandboxWorkspaceArtifactRepository.SandboxWorkspaceArtifactRecord.class);
        verify(artifacts).insert(record.capture());
        assertThat(record.getValue()).extracting(
                        SandboxWorkspaceArtifactRepository.SandboxWorkspaceArtifactRecord::id,
                        SandboxWorkspaceArtifactRepository.SandboxWorkspaceArtifactRecord::sandboxId,
                        SandboxWorkspaceArtifactRepository.SandboxWorkspaceArtifactRecord::operationId,
                        SandboxWorkspaceArtifactRepository.SandboxWorkspaceArtifactRecord::role,
                        SandboxWorkspaceArtifactRepository.SandboxWorkspaceArtifactRecord::fileCode)
                .containsExactly(501L, 7001L, 9001L, "STDOUT", "file-501");
    }

    @Test
    void failedLocalRecoveryKeepsOriginalFailureWithASafeSuppressedReason() {
        var internal = mock(InternalArtifactApplicationService.class);
        var files = mock(FileApplicationService.class);
        var adapter = new FileSandboxArtifactAdapter(internal, files, mock(SandboxWorkspaceArtifactRepository.class),
                () -> 501L, Clock.fixed(NOW, ZoneOffset.UTC),
                id -> new io.saasforge.security.AppContext(id, "app-" + id, "App", 0L));
        when(files.usesScopedStorageDispatch()).thenReturn(true);
        var witness = new SandboxArtifactArchiveWitness(mock(SecurityContext.class), 3L, NOW.plusSeconds(15), 9000L, List.of(9001L));
        var output = new SandboxArtifactOutputRequest(7001L, 9001L, "OUTPUT", new SandboxWorkspacePath("workspace/out"),
                "out", "application/octet-stream", 3L, digest(), new BytesSource(new byte[]{1, 2, 3}, digest()),
                "original:archive-output:workspace/out", witness);
        var failed = new TransientDataAccessResourceException("original rollback");
        when(internal.createOwnedDirectAndPublish(any(), any())).thenThrow(failed);
        when(internal.recoverConfirmedOwnedDirectAndPublish(any(), any()))
                .thenThrow(new IllegalStateException("private database details"));

        assertThat(catchThrowable(() -> adapter.archiveOutput(SCOPE, output))).isSameAs(failed);
        assertThat(failed.getSuppressed()).singleElement().satisfies(reason -> {
            assertThat(reason).hasMessage("Confirmed Sandbox output publication recovery did not complete");
            assertThat(reason.getCause()).isNull();
        });
        verify(internal).createOwnedDirectAndPublish(any(), any());
        verify(internal).recoverConfirmedOwnedDirectAndPublish(argThat(command ->
                command.idempotencyKey().equals(output.idempotencyKey())
                        && command.executionReference().equals("sandbox-operation:9001")
                        && command.storageProof() instanceof SandboxFileArchiveRecoveryProof proof
                        && proof.terminationOperationId() == null && proof.archive().witness().equals(witness)), any());
        verifyNoMoreInteractions(internal);
    }

    @Test
    void unknownObjectWriteKeepsOriginalFailureWithoutARecoveryAttempt() {
        var internal = mock(InternalArtifactApplicationService.class);
        var files = mock(FileApplicationService.class);
        var adapter = new FileSandboxArtifactAdapter(internal, files, mock(SandboxWorkspaceArtifactRepository.class),
                () -> 501L, Clock.fixed(NOW, ZoneOffset.UTC),
                id -> new io.saasforge.security.AppContext(id, "app-" + id, "App", 0L));
        when(files.usesScopedStorageDispatch()).thenReturn(true);
        var witness = new SandboxArtifactArchiveWitness(mock(SecurityContext.class), 3L, NOW.plusSeconds(15), 9000L, List.of(9001L));
        var output = new SandboxArtifactOutputRequest(7001L, 9001L, "OUTPUT", new SandboxWorkspacePath("workspace/out"),
                "out", "application/octet-stream", 3L, digest(), new BytesSource(new byte[]{1, 2, 3}, digest()),
                "original:archive-output:workspace/out", witness);
        var unknown = new FileStorageWriteUnknownException();
        when(internal.createOwnedDirectAndPublish(any(), any())).thenThrow(unknown);

        assertThat(catchThrowable(() -> adapter.archiveOutput(SCOPE, output))).isSameAs(unknown);
        verify(internal).createOwnedDirectAndPublish(any(), any());
        verifyNoMoreInteractions(internal);
    }

    @Test
    void sandboxPolicyOwnsItsWorkspaceArtifactRoles() {
        SandboxInternalArtifactBindingPolicy policy = new SandboxInternalArtifactBindingPolicy();

        assertThat(policy.bizType()).isEqualTo("SANDBOX_WORKSPACE_ARTIFACT");
        assertThat(policy.creatableRoles()).containsExactlyInAnyOrder(
                "INPUT", "OUTPUT", "STDOUT", "STDERR", "SNAPSHOT", "DIAGNOSTIC"
        );
        assertThat(policy.deletableRoles()).containsExactlyInAnyOrder(
                "INPUT", "OUTPUT", "STDOUT", "STDERR", "SNAPSHOT", "DIAGNOSTIC"
        );
    }

    private static SandboxArtifactOutputRequest outputRequest() {
        return new SandboxArtifactOutputRequest(
                7001L,
                9001L,
                "STDOUT",
                new SandboxWorkspacePath("logs/stdout.log"),
                "stdout.log",
                "text/plain",
                3L,
                digest(),
                new BytesSource(new byte[]{1, 2, 3}, digest()),
                "sandbox-artifact-9001-stdout"
        );
    }

    private static String digest() {
        return "sha256:" + "a".repeat(64);
    }

    private record BytesSource(byte[] content, String digest) implements SandboxArtifactSource {

        private BytesSource {
            content = content.clone();
        }

        @Override
        public InputStream openStream() {
            return new ByteArrayInputStream(content);
        }

        @Override
        public long sizeBytes() {
            return content.length;
        }

        @Override
        public String digest() {
            return digest;
        }

        @Override
        public void close() throws IOException {
        }

        @Override
        public byte[] content() {
            return content.clone();
        }
    }
}
