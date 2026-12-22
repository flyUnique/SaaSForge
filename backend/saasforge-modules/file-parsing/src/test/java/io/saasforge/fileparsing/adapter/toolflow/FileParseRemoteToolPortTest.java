package io.saasforge.fileparsing.adapter.toolflow;

import io.saasforge.fileparsing.core.toolflow.proof.AcceptedArtifactRef;
import io.saasforge.fileparsing.core.toolflow.remote.FileParseToolCompletion;
import io.saasforge.fileparsing.core.toolflow.remote.VerifiedRemoteExecution;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.FileParseRemoteTool;
import io.saasforge.fileparsing.port.toolflow.FileParseRemoteToolPort;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import io.saasforge.common.json.JsonContractSupport;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseRemoteToolPortTest {
    private final FileParseRemoteTool tool = new FileParseRemoteTool() {
        public FileParseToolDescriptor descriptor() { throw new AssertionError("dispatch cannot substitute its registered descriptor"); }
        public VerifiedRemoteExecution.Producer producer() { return VerifiedRemoteExecution.Producer.MANAGED_FUNCTION; }
        public FileParseToolResult project(FileParseToolInput input, FileParseToolCompletion completion, Map<String, AcceptedArtifactRef> files) {
            throw new AssertionError("projection belongs to the separately verified owning return");
        }
    };

    @Test void remoteSoftwareRequiresAnExplicitCurrentNativePortAndKeepsTheExactDeclaredInput() {
        var input = new FileParseToolInput(Map.of("businessId", 42), Map.of(), List.of());
        var effects = new AtomicInteger(); var fences = new AtomicInteger();
        FileParseRemoteToolPort port = (selected, declared) -> {
            assertThat(selected).isSameAs(tool); assertThat(declared).isSameAs(input);
            effects.incrementAndGet(); return FileParseToolResult.success(JsonContractSupport.strictMapper().readTree("{\"ok\":true}"));
        };
        assertThatThrownBy(() -> tool.execute(input, new FileParseToolExecutionContext.Pure())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tool.execute(input, new FileParseToolExecutionContext.Native(Map.of(), fences::incrementAndGet)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(effects).hasValue(0);
        var result = tool.execute(input, new FileParseToolExecutionContext.Native(Map.of(FileParseRemoteToolPort.class, port), fences::incrementAndGet));
        assertThat(result.value().path("ok").booleanValue()).isTrue(); assertThat(effects).hasValue(1); assertThat(fences.get()).isPositive();
    }

    @Test void aStaleOwnerCannotReachTheRemotePort() {
        var effects = new AtomicInteger();
        FileParseRemoteToolPort port = (selected, input) -> { effects.incrementAndGet(); throw new AssertionError("stale dispatch"); };
        var context = new FileParseToolExecutionContext.Native(Map.of(FileParseRemoteToolPort.class, port), () -> { throw new IllegalStateException("stale owner"); });
        assertThatThrownBy(() -> tool.execute(new FileParseToolInput(Map.of(), Map.of(), List.of()), context)).hasMessage("stale owner");
        assertThat(effects).hasValue(0);
    }
}
