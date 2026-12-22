package io.saasforge.document.application;

import io.saasforge.document.port.DocumentTemplateRevisionRepository;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileVisibility;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DocumentTemplateFileMutationGuardTest {
    @Test
    void publishedSourceCannotBeDeletedOrReplacedAndRevisionLookupUsesBindingApp() {
        var revisions = mock(DocumentTemplateRevisionRepository.class);
        var guard = new DocumentTemplateFileMutationGuard(revisions);
        when(revisions.count(2L, 31L)).thenReturn(1L);
        for (var action : java.util.List.of(FileAccessAction.DELETE, FileAccessAction.REPLACE)) {
            assertThatThrownBy(() -> guard.requireMutable(null, binding(2L), action))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("must be retained");
            assertThatCode(() -> guard.requireMutable(null, binding(3L), action)).doesNotThrowAnyException();
        }
        verify(revisions, org.mockito.Mockito.times(2)).count(2L, 31L);
        verify(revisions, org.mockito.Mockito.times(2)).count(3L, 31L);
    }

    private static FileBinding binding(Long appId) {
        return new FileBinding(1L, 7L, appId, 9L, DocumentTemplateFiles.BIZ_TYPE, "31",
                DocumentTemplateFiles.BIZ_ROLE_SOURCE_FILE, FileVisibility.INTERNAL, 0,
                FileActorType.SYS_USER, 11L, Instant.EPOCH, null, null, null, null, null);
    }
}
