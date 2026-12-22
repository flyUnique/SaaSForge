package io.saasforge.sandbox.e2b;

import com.google.protobuf.ByteString;
import io.saasforge.sandbox.provider.SandboxContentDigests;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import process.ProcessOuterClass;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

class E2bFileCommandClientTest {
    @TempDir Path directory;

    @Test
    void multiChunkTransferMovesOnlyChunkBytesAcrossOfficialProcessBoundary() throws Exception {
        E2bProcessConnectClient process = mock(E2bProcessConnectClient.class);
        AtomicLong sent = new AtomicLong();
        AtomicLong received = new AtomicLong();
        doAnswer(invocation -> {
            List<String> command = new ArrayList<>();
            command.add(invocation.getArgument(1));
            command.addAll(invocation.<List<String>>getArgument(2));
            Process local = new ProcessBuilder(command).start();
            byte[] request = invocation.getArgument(3);
            sent.addAndGet(request.length);
            var mapper = new tools.jackson.databind.json.JsonMapper();
            var document = (tools.jackson.databind.node.ObjectNode) mapper.readTree(request);
            assertThat(document.path("path").asText()).isEqualTo("/workspace/large.bin");
            document.put("path", directory.resolve("large.bin").toString());
            try (var input = local.getOutputStream()) { input.write(mapper.writeValueAsBytes(document)); }
            byte[] response = local.getInputStream().readAllBytes();
            received.addAndGet(response.length);
            int code = local.waitFor();
            return List.of(
                    ProcessOuterClass.ProcessEvent.newBuilder().setData(ProcessOuterClass.ProcessEvent.DataEvent.newBuilder()
                            .setStdout(ByteString.copyFrom(response))).build(),
                    ProcessOuterClass.ProcessEvent.newBuilder().setEnd(ProcessOuterClass.ProcessEvent.EndEvent.newBuilder()
                            .setExited(true).setExitCode(code)).build());
        }).when(process).run(any(), any(), any(), any(), any());
        E2bFileCommandClient client = new E2bFileCommandClient(process);
        var endpoint = new E2bConnectRpcTransport.Endpoint(URI.create("https://49983-test.e2b.dev"), "test", "token", "traffic");
        Path file = directory.resolve("large.bin");
        SandboxWorkspacePath path = new SandboxWorkspacePath("large.bin");
        byte[] content = new byte[4 * 512 * 1024];
        Arrays.fill(content, (byte) 77);
        String digest = SandboxContentDigests.sha256(content);
        for (int offset = 0; offset < content.length; offset += 512 * 1024) {
            byte[] chunk = Arrays.copyOfRange(content, offset, offset + 512 * 1024);
            client.write(endpoint, path, chunk, offset, offset + chunk.length == content.length,
                    digest, Instant.now().plusSeconds(30));
        }
        assertThat(Files.readAllBytes(file)).isEqualTo(content);
        assertThat(sent.get()).isLessThan(content.length * 2L);
        assertThat(received.get()).isLessThan(1024L);
        sent.set(0);
        received.set(0);
        assertThat(client.stat(endpoint, path, Instant.now().plusSeconds(30)).digest()).isEqualTo(digest);
        for (int offset = 0; offset < content.length; offset += 512 * 1024) {
            assertThat(client.read(endpoint, path, offset, 512 * 1024, Instant.now().plusSeconds(30)).bytes())
                    .isEqualTo(Arrays.copyOfRange(content, offset, offset + 512 * 1024));
        }
        assertThat(sent.get()).isLessThan(4096L);
        assertThat(received.get()).isLessThan(content.length * 2L);
    }
}
