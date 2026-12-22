package io.saasforge.iam.core.directory;
import io.saasforge.security.AppContext;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
class DirectoryEventContextTest {
    @Test void carriesActualSystemExecutionSeparatelyFromOperationScope() {
        var execution = new DirectorySyncExecution(11L, 21L, 2, new AppContext(2L, "admin-b", "Admin B", 3L), 4L, 5L);
        assertThat(execution.eventContext().values()).containsEntry("actorType", "SYSTEM")
                .containsEntry("executionReference", "async-job:21:attempt:2")
                .containsEntry("sourceAppId", "2").containsEntry("tenantId", "4").doesNotContainKey("actorId");
    }
}
