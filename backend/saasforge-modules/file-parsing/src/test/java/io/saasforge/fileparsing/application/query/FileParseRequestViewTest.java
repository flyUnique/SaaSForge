package io.saasforge.fileparsing.application.query;

import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseRequestViewTest {

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    void rejectsMissingExplicitPrimaryInput(String inputFileCode) {
        assertThatThrownBy(() -> view(inputFileCode))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("inputFileCode");
    }

    @Test
    void retainsExplicitPrimaryInput() {
        assertThat(view("F001").inputFileCode()).isEqualTo("F001");
    }

    private static FileParseRequestView view(String inputFileCode) {
        return new FileParseRequestView(
                301L, "invoice", "INVOICE", "INV-1", inputFileCode, FileParseRequestStatus.PROCESSING,
                1, 0, 0, 0, 0, 0, null, null, Map.of(), List.of(), List.of(), List.of(), List.of(),
                null, false, false, 401L, Instant.parse("2026-10-10T00:00:00Z"), null, null, 0L);
    }
}
