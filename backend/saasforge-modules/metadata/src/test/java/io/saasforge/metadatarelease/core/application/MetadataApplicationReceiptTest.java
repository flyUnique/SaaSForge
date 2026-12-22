package io.saasforge.metadatarelease.core.application;

import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Receipt;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MetadataApplicationReceiptTest {
    @Test
    void aFormalApplicationReceiptMustRetainItsActualActorAndReason() {
        assertThatThrownBy(() -> new Receipt(2,11L, 21L, Operation.APPLY, null,
                "a".repeat(64), List.of(), Instant.EPOCH, null, "Published after review"))
                .hasMessage("METADATA_APPLICATION_ID_INVALID");
        assertThatThrownBy(() -> new Receipt(2,11L, 21L, Operation.APPLY, null,
                "a".repeat(64), List.of(), Instant.EPOCH, 31L, null))
                .hasMessage("METADATA_APPLICATION_VALUE_INVALID");
    }
}
