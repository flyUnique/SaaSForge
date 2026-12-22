package io.saasforge.fileparsing.application.toolflow.query;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.AuthorizedFlowBody;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowOwnerQuery;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowPage;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowPageQuery;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseFlowViewsTest {
    @Test void pagingDefaultsAndBoundsAreSharedByEveryFlowResource() {
        assertThat(FlowPageQuery.of(null, null)).isEqualTo(new FlowPageQuery(1, 20));
        assertThat(new FlowPageQuery(Integer.MAX_VALUE, 100).offset()).isEqualTo(214748364600L);
        for (int size : new int[]{0, -1, 101}) {
            assertThatThrownBy(() -> new FlowPageQuery(1, size)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new FlowPageQuery(0, 20)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void anOwnerNeverMixesProductionAndGoldenCoordinatesOrCarriesAppOverrides() {
        assertThat(FlowOwnerQuery.production(100L, 200L).requestId()).isEqualTo(100L);
        assertThat(FlowOwnerQuery.debug(700L, 710L, 200L).runCaseId()).isEqualTo(710L);
        assertThatThrownBy(() -> new FlowOwnerQuery(FlowOwnerQuery.Kind.PRODUCTION, 100L, 700L, 710L, 200L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FlowOwnerQuery.debug(700L, null, 200L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FlowOwnerQuery.production(0L, 200L)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void safePageIsImmutableAndCannotClaimMoreItemsThanItsServerBound() {
        var values = new ArrayList<>(List.of("safe"));
        var page = new FlowPage<>(values, 1, 1, 20);
        values.add("later");
        assertThat(page.items()).containsExactly("safe");
        assertThatThrownBy(() -> new FlowPage<>(List.of("a", "b"), 2, 1, 1)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void bodyIsSeparateBoundedJsonAndNeverLeaksThroughItsDiagnosticString() {
        var json = JsonContractSupport.strictMapper();
        var value = (tools.jackson.databind.node.ObjectNode) json.readTree("{\"private\":\"fixture body\"}");
        var body = AuthorizedFlowBody.json(value);
        value.put("private", "changed");
        assertThat(body.value().path("private").asString()).isEqualTo("fixture body");
        assertThat(body.toString()).doesNotContain("fixture body", "private");
        assertThatThrownBy(() -> AuthorizedFlowBody.json(json.readTree("{\"value\":\"" + "x".repeat(262144) + "\"}")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
