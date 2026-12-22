package io.saasforge.dataexchange.application.query;

import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class QueryPreviewResultTest {
    @Test
    void preservesNullCellsInAnImmutableSnapshot() {
        var largeId = new BigInteger("18446744073709551615");
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("large_id", largeId);
        row.put("note", null);
        List<Map<String, Object>> rows = new ArrayList<>(List.of(row));

        var result = new QueryPreviewResult(List.of(
                new QueryPreviewColumn("large_id", "integer", false),
                new QueryPreviewColumn("note", "string", false)), rows);

        row.put("note", "changed after preview");
        rows.clear();
        assertThat(result.rows()).hasSize(1);
        assertThat(result.rows().getFirst()).containsEntry("large_id", largeId).containsEntry("note", null);
        assertThatThrownBy(() -> result.rows().getFirst().put("note", "changed"))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> result.rows().clear()).isInstanceOf(UnsupportedOperationException.class);
    }
}
