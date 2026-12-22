package io.saasforge.fileparsing.core.business;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseCandidateJsonSnapshotTest {
    private static final FileParseCandidateIdentity IDENTITY = new FileParseCandidateIdentity(
            7L, 21L, 31L, null, 41L, 51L, "SYNTHETIC", "candidate-null", "synthetic-input",
            List.of(), List.of());

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void snapshotsPreserveLegalTopLevelAndNestedJsonNullAndExactDecimal(boolean reviewed) {
        Map<String, Object> candidate = new LinkedHashMap<>();
        candidate.put("note", null);
        candidate.put("amount", new BigDecimal("123456.00"));
        candidate.put("tags", Arrays.asList("a", null, "b"));
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("memo", null);
        candidate.put("details", details);

        assertThatCode(() -> snapshot(reviewed, candidate)).doesNotThrowAnyException();
        var saved = snapshot(reviewed, candidate);
        assertThat(saved).containsKey("note").containsEntry("note", null);
        assertThat(saved.get("amount")).isInstanceOf(BigDecimal.class).isEqualTo(new BigDecimal("123456.00"));
        assertThat(saved.get("tags")).isEqualTo(Arrays.asList("a", null, "b"));
        assertThat(((Map<?, ?>) saved.get("details")).containsKey("memo")).isTrue();
        assertThat(((Map<?, ?>) saved.get("details")).get("memo")).isNull();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void snapshotsDetachNestedContainersAndRemainDeeplyImmutable(boolean reviewed) {
        var tags = new ArrayList<Object>(Arrays.asList("a", null));
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("memo", "original");
        Map<String, Object> candidate = new LinkedHashMap<>();
        candidate.put("tags", tags);
        candidate.put("details", details);
        var saved = snapshot(reviewed, candidate);

        tags.add("later");
        details.put("memo", "later");
        candidate.put("extra", "later");
        assertThat(saved.get("tags")).isEqualTo(Arrays.asList("a", null));
        assertThat(((Map<?, ?>) saved.get("details")).get("memo")).isEqualTo("original");
        assertThat(saved).doesNotContainKey("extra");
        assertThatThrownBy(saved::clear).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> ((List<?>) saved.get("tags")).clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> ((Map<?, ?>) saved.get("details")).clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void snapshotsRejectValuesOutsideTheJsonContract(boolean reviewed) {
        assertThatThrownBy(() -> snapshot(reviewed, Map.of("value", new Object())))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void snapshotsRejectNonFiniteNumbers(boolean reviewed) {
        assertThatThrownBy(() -> snapshot(reviewed, Map.of("value", Double.NaN)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aNullRootCandidateRetainsItsExistingEmptyObjectContract(boolean reviewed) {
        assertThat(snapshot(reviewed, null)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void snapshotsStillRequireAnExplicitCandidateIdentity(boolean reviewed) {
        assertThatThrownBy(() -> {
            if (reviewed) new FileParseReviewedCandidate(null, Map.of(), List.of());
            else new FileParseCandidateView(null, Map.of(), List.of(), 100);
        }).isInstanceOf(NullPointerException.class).hasMessage("identity must not be null");
    }

    private static Map<String, Object> snapshot(boolean reviewed, Map<String, Object> candidate) {
        return reviewed ? new FileParseReviewedCandidate(IDENTITY, candidate, List.of()).candidate()
                : new FileParseCandidateView(IDENTITY, candidate, List.of(), 100).candidate();
    }
}
