package io.saasforge.file.port;

import io.saasforge.file.domain.FileBinding;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileRepositoryContractTest {
    @Test
    void activeBindingCompositionExcludesUnboundAssociations() {
        var repository = mock(FileRepository.class, CALLS_REAL_METHODS);
        var active = mock(FileBinding.class);
        var unbound = mock(FileBinding.class);
        when(unbound.unboundAt()).thenReturn(Instant.parse("2026-10-01T00:00:00Z"));
        when(repository.findBindingsByFileId(1L, 2L, 3L)).thenReturn(List.of(active, unbound));

        assertThat(repository.findActiveBindingsByFileId(1L, 2L, 3L)).containsExactly(active);
    }
}
