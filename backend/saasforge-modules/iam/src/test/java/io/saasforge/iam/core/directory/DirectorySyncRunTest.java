package io.saasforge.iam.core.directory;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.AppContext;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatCode;

class DirectorySyncRunTest {
    @Test void rejectsItemWriteAfterLeaseFenceChanges() {
        var now = Instant.parse("2026-10-14T00:00:00Z");
        var app = new AppContext(1L, "admin-a", "Admin", 0L);
        var run = new DirectorySyncRun(11L, new DirectorySourceKey("employees", "company-a"), 1L, 2L,
                "request", 21L, MetadataMaintenanceActor.system("schedule:31:trigger:41"), now,
                "async-job:21:attempt:2", DirectorySyncRunStatus.RUNNING, 2, null, false, DirectorySyncCounts.empty(),
                now, null, now.plusSeconds(90), 2L, null, 4L);
        assertThatThrownBy(() -> run.requireFence(new DirectorySyncExecution(11L, 21L, 1, app, 2L, 1L), now))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> run.requireFence(new DirectorySyncExecution(11L, 21L, 2, app, 3L, 2L), now))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> run.requireFence(new DirectorySyncExecution(11L, 21L, 2, app, 2L, 2L), now.plusSeconds(90)))
                .isInstanceOf(IllegalStateException.class);
        assertThatCode(() -> run.requireFence(new DirectorySyncExecution(11L, 21L, 2, app, 2L, 2L), now))
                .doesNotThrowAnyException();
    }
}
