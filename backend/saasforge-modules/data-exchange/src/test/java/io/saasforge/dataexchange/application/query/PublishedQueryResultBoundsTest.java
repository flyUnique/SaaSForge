package io.saasforge.dataexchange.application.query;

import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PublishedQueryResultBoundsTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    @Test
    void preservesInsertionOrderAndNormalizesEverySupportedScalarCarrier() {
        Timestamp timestamp = Timestamp.from(Instant.parse("2026-08-10T01:02:03Z"));
        LinkedHashMap<String, Object> row = new LinkedHashMap<>();
        row.put("string_value", "Platform Console");
        row.put("boolean_value", true);
        row.put("byte_value", (byte) 1);
        row.put("short_value", (short) 2);
        row.put("int_value", 3);
        row.put("long_value", 4L);
        row.put("big_integer_value", new BigInteger("5"));
        row.put("decimal_value", new BigDecimal("12.50"));
        row.put("float_value", 1.25F);
        row.put("double_value", 2.5D);
        row.put("date_value", java.sql.Date.valueOf("2026-08-10"));
        row.put("time_value", Time.valueOf("12:34:56"));
        row.put("timestamp_value", timestamp);
        row.put("null_value", null);

        PublishedQueryResult result = result(columns(
                column("string_value", "string"),
                column("boolean_value", "boolean"),
                column("byte_value", "integer"),
                column("short_value", "integer"),
                column("int_value", "integer"),
                column("long_value", "integer"),
                column("big_integer_value", "integer"),
                column("decimal_value", "number"),
                column("float_value", "number"),
                column("double_value", "number"),
                column("date_value", "date"),
                column("time_value", "time"),
                column("timestamp_value", "datetime"),
                column("null_value", "string")
        ), List.of(row));

        assertThat(result.rows().getFirst().keySet()).containsExactlyElementsOf(row.keySet());
        assertThat(result.rows().getFirst())
                .containsEntry("byte_value", 1L)
                .containsEntry("short_value", 2L)
                .containsEntry("int_value", 3L)
                .containsEntry("long_value", 4L)
                .containsEntry("big_integer_value", new BigInteger("5"))
                .containsEntry("decimal_value", new BigDecimal("12.50"))
                .containsEntry("float_value", new BigDecimal("1.25"))
                .containsEntry("double_value", new BigDecimal("2.5"))
                .containsEntry("date_value", LocalDate.parse("2026-08-10"))
                .containsEntry("time_value", LocalTime.parse("12:34:56"))
                .containsEntry("timestamp_value", timestamp.toInstant())
                .containsEntry("null_value", null);
    }

    @Test
    void acceptsExactlySixtyFourColumnsAndRejectsSixtyFive() {
        List<PublishedQueryColumn> columns = new ArrayList<>();
        LinkedHashMap<String, Object> row = new LinkedHashMap<>();
        for (int index = 0; index < 64; index++) {
            columns.add(column("c" + index, "integer"));
            row.put("c" + index, index);
        }

        assertThat(result(columns, List.of(row)).columns()).hasSize(64);

        columns.add(column("c64", "integer"));
        row.put("c64", 64);
        assertBoundedFailure(
                () -> result(columns, List.of(row)),
                "PUBLISHED_QUERY_RESULT_COLUMN_LIMIT_EXCEEDED",
                "published query result exceeds 64 columns"
        );
    }

    @Test
    void acceptsExactlyTenThousandRowsAndRejectsTenThousandAndOne() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int index = 0; index < 10_000; index++) {
            rows.add(row("value", index));
        }

        assertThat(result(columns(column("value", "integer")), rows).rows()).hasSize(10_000);

        rows.add(row("value", 10_000));
        assertBoundedFailure(
                () -> result(columns(column("value", "integer")), rows),
                "PUBLISHED_QUERY_RESULT_ROW_LIMIT_EXCEEDED",
                "published query result exceeds 10000 rows"
        );
    }

    @Test
    void acceptsExactlyFourThousandNinetySixCharactersAndRejectsOneMore() {
        assertThat(result(
                columns(column("value", "string")),
                List.of(row("value", "x".repeat(4_096)))
        ).rows()).hasSize(1);

        assertBoundedFailure(
                () -> result(
                        columns(column("value", "string")),
                        List.of(row("value", "x".repeat(4_097)))
                ),
                "PUBLISHED_QUERY_RESULT_STRING_LIMIT_EXCEEDED",
                "published query string value exceeds 4096 characters"
        );
    }

    @Test
    void encodedUtf8AccountingAcceptsExactlySixteenMebibytesAndRejectsOneMoreByte() {
        String fullCell = "x".repeat(4_096);
        assertThat(fullCell.getBytes(StandardCharsets.UTF_8)).hasSize(4_096);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int index = 0; index < 4_096; index++) {
            rows.add(row("value", fullCell));
        }

        assertThat(result(columns(column("value", "string")), rows).rows()).hasSize(4_096);

        rows.add(row("value", "x"));
        assertBoundedFailure(
                () -> result(columns(column("value", "string")), rows),
                "PUBLISHED_QUERY_RESULT_BYTE_LIMIT_EXCEEDED",
                "published query result exceeds 16 MiB encoded size"
        );
    }

    @Test
    void rejectsObjectJsonBinaryNonFiniteAndUnknownValues() throws Exception {
        List<Object> unsupported = List.of(
                Map.of("nested", 1),
                List.of(1),
                OBJECT_MAPPER.readTree("{\"nested\":1}"),
                new byte[]{1, 2, 3},
                new Object()
        );

        for (Object value : unsupported) {
            assertBoundedFailure(
                    () -> result(columns(column("value", "string")), List.of(row("value", value))),
                    "PUBLISHED_QUERY_RESULT_UNSUPPORTED_VALUE",
                    "published query result contains unsupported scalar value"
            );
        }
        for (Number value : List.of(Double.NaN, Double.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertBoundedFailure(
                    () -> result(columns(column("value", "number")), List.of(row("value", value))),
                    "PUBLISHED_QUERY_RESULT_TYPE_MISMATCH",
                    "published query scalar does not match declared type"
            );
        }
    }

    @Test
    void rejectsSensitiveUndeclaredMissingAndDuplicateColumns() {
        assertBoundedFailure(
                () -> result(
                        List.of(new PublishedQueryColumn("secret", "string", true)),
                        List.of(row("secret", "hidden"))
                ),
                "PUBLISHED_QUERY_RESULT_SENSITIVE_COLUMN",
                "published query result contains a sensitive column"
        );
        assertBoundedFailure(
                () -> result(
                        columns(column("declared", "string")),
                        List.of(row("undeclared", "hidden"))
                ),
                "PUBLISHED_QUERY_RESULT_UNDECLARED_COLUMN",
                "published query result contains an undeclared column"
        );
        assertBoundedFailure(
                () -> result(
                        columns(column("declared", "string")),
                        List.of(Map.of())
                ),
                "PUBLISHED_QUERY_RESULT_MISSING_COLUMN",
                "published query result is missing a declared column"
        );
        assertBoundedFailure(
                () -> result(
                        columns(column("duplicate", "string"), column("duplicate", "string")),
                        List.of(row("duplicate", "value"))
                ),
                "PUBLISHED_QUERY_RESULT_DUPLICATE_COLUMN",
                "published query result contains duplicate columns"
        );
    }

    private static PublishedQueryResult result(
            List<PublishedQueryColumn> columns,
            List<Map<String, Object>> rows
    ) {
        return PublishedQueryResult.bounded(columns, rows);
    }

    private static void assertBoundedFailure(
            org.assertj.core.api.ThrowableAssert.ThrowingCallable callable,
            String code,
            String message
    ) {
        assertThatThrownBy(callable)
                .isInstanceOf(PublishedQueryResultException.class)
                .hasMessage(message)
                .extracting(exception -> ((PublishedQueryResultException) exception).code())
                .isEqualTo(code);
    }

    private static List<PublishedQueryColumn> columns(PublishedQueryColumn... columns) {
        return List.of(columns);
    }

    private static PublishedQueryColumn column(String name, String type) {
        return new PublishedQueryColumn(name, type, false);
    }

    private static Map<String, Object> row(String name, Object value) {
        LinkedHashMap<String, Object> result = new LinkedHashMap<>();
        result.put(name, value);
        return result;
    }
}
