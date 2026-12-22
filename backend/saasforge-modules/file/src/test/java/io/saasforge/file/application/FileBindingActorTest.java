package io.saasforge.file.application;

import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileVisibility;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileBindingActorTest {
    @Test
    void rejectsUnregisteredSystemBindingWithoutExecutionSource() {
        assertThatThrownBy(() -> new FileBinding(1L, 10L, 2L, 30L, "artifact", "40", "result", FileVisibility.COMPLIANCE, 0, FileActorType.SYSTEM, null, Instant.EPOCH, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("execution");
    }
}
