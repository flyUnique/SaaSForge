package io.saasforge.ocr.adapter.retention;

import io.saasforge.ocr.adapter.persistence.mybatis.OcrRecognitionMapper;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OcrAsyncJobRetentionGuardTest {

    @Test
    void blocksJobsStillReferencedByRecognitionMetadata() {
        OcrRecognitionMapper mapper = mock(OcrRecognitionMapper.class);
        when(mapper.findReferencedAsyncJobIds(7L, Set.of(61L, 62L))).thenReturn(List.of(62L));

        Set<Long> blocked = new OcrAsyncJobRetentionGuard(mapper).blockedResourceIds(
                7L, Set.of(61L, 62L), Instant.parse("2026-08-09T08:00:00Z")
        );

        assertThat(blocked).containsExactly(62L);
    }
}
