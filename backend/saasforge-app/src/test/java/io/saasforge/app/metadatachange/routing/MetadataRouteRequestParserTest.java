package io.saasforge.app.metadatachange.routing;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.app.metadatachange.routing.MetadataRouteWebModels.ActionRequest;
import io.saasforge.app.metadatachange.routing.MetadataRouteWebModels.ExplainRequest;
import io.saasforge.app.metadatachange.routing.MetadataRouteWebModels.RollbackRequest;
import io.saasforge.app.metadatachange.routing.MetadataRouteWebModels.SaveRequest;
import io.saasforge.app.metadatachange.routing.MetadataRouteWebModels.FullAudienceRequest;
import io.saasforge.error.ApplicationException;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MetadataRouteRequestParserTest {
    private final ObjectMapper json = new tools.jackson.databind.json.JsonMapper();
    private final MetadataRouteRequestParser parser = new MetadataRouteRequestParser(json);

    @Test void fractionalBasisPointsCannotBeTruncatedIntoAllowedRange() {
        for (double value : new double[] {-0.5, 1.5, 10000.9}) {
            ObjectNode body = validSave();
            ((ObjectNode) body.path("policy").path("rules").get(0).path("candidates").get(0)).put("basisPoints", value);
            assertThatThrownBy(() -> parser.parse(body, SaveRequest.class)).isInstanceOf(ApplicationException.class);
        }
    }
    @Test void basisPointsRequireAnExplicitJsonInteger() {
        for (int variant = 0; variant < 4; variant++) {
            ObjectNode body = validSave();
            ObjectNode candidate = (ObjectNode) body.path("policy").path("rules").get(0).path("candidates").get(0);
            switch (variant) {
                case 0 -> candidate.put("basisPoints", "1000");
                case 1 -> candidate.putNull("basisPoints");
                case 2 -> candidate.remove("basisPoints");
                default -> candidate.put("basisPoints", true);
            }
            assertThatThrownBy(() -> parser.parse(body, SaveRequest.class)).isInstanceOf(ApplicationException.class);
        }
    }
    @Test void fractionalCasAndRollbackReferencesAreRejected() {
        var action = json.createObjectNode().put("expectedVersion", 1.9).put("reason", "activate");
        assertThatThrownBy(() -> parser.parse(action, ActionRequest.class)).isInstanceOf(ApplicationException.class);
        var rollback = json.createObjectNode().put("expectedVersion", "2").put("targetRevision", 1.9).put("reason", "rollback");
        assertThatThrownBy(() -> parser.parse(rollback, RollbackRequest.class)).isInstanceOf(ApplicationException.class);
    }
    @Test void enumOrdinalsDoNotChooseFollowFixedOrPredicateOperators() {
        var explain = json.createObjectNode().put("mode", 0);
        assertThatThrownBy(() -> parser.parse(explain, ExplainRequest.class)).isInstanceOf(ApplicationException.class);
        ObjectNode body = validSave();
        ((ObjectNode) body.path("policy")).set("excluded", json.createObjectNode().put("kind", 2).put("dimension", "tenant").put("operator", 0)
                .set("children", json.createArrayNode()));
        ((ObjectNode) body.path("policy").path("excluded")).set("values", json.createArrayNode().add("17"));
        assertThatThrownBy(() -> parser.parse(body, SaveRequest.class)).isInstanceOf(ApplicationException.class);
    }
    @Test void canonicalLongStringsAndIntegralBasisPointsRemainAccepted() {
        var parsed = parser.parse(validSave(), SaveRequest.class);
        assertThat(parsed.expectedVersion()).isEqualTo(9007199254740993L);
        assertThat(parsed.policy().rules().getFirst().candidates().getFirst().basisPoints()).isEqualTo(1000);
        var rollback = parser.parse(json.createObjectNode().put("expectedVersion", "9007199254740993").put("targetRevision", "9007199254740992").put("reason", "rollback"), RollbackRequest.class);
        assertThat(rollback.targetRevision()).isEqualTo(9007199254740992L);
    }
    @Test void integerLongsLeadingZeroAndOverflowAreRejected() {
        for (Object value : new Object[] {1, "01", "9223372036854775808", "-1"}) {
            var body = validSave();body.set("expectedVersion",json.valueToTree(value));
            assertThatThrownBy(() -> parser.parse(body,SaveRequest.class)).isInstanceOf(ApplicationException.class);
        }
    }
    @Test void preparedReferencesRoundTripThroughTheCurrentTypedNativeRevisionCodec() {
        var body=preparedFullAudience();
        assertThat(body.at("/candidate/preparation/candidate/revision/kind").asText()).isEqualTo("STATE_DIGEST");
        var parsed=parser.parse(body,FullAudienceRequest.class);
        assertThat(parsed.candidate().preparation().candidate().revision()).isInstanceOf(io.saasforge.metadata.installation.NativeMetadataRevision.StateDigest.class);
        assertThat(parsed.candidate().version()).isEqualTo("31");
    }
    @Test void preparedNativeRevisionRejectsMissingKindsExtraFieldsNumbersAndInvalidValues() {
        for(int variant=0;variant<7;variant++) {
            var body=preparedFullAudience();
            var revision=(ObjectNode)body.at("/candidate/preparation/candidate/revision");
            switch(variant) {
                case 0 -> revision.remove("kind");
                case 1 -> revision.put("actorId","91");
                case 2 -> revision.put("kind","UNKNOWN");
                case 3 -> revision.put("value",1);
                case 4 -> {revision.put("kind","COUNTER");revision.put("value","01");}
                case 5 -> {revision.put("kind","COUNTER");revision.put("value","9223372036854775808");}
                default -> revision.put("value","invalid-digest");
            }
            assertThatThrownBy(()->parser.parse(body,FullAudienceRequest.class)).as("variant %s",variant).isInstanceOf(ApplicationException.class);
        }
    }
    private ObjectNode preparedFullAudience() {
        var source=new io.saasforge.metadatarelease.core.model.ArtifactRef(
                new io.saasforge.metadatarelease.core.model.ArtifactKey("REPORT_VERSION","APP","source-app",null,"sales"),"dev","1","a".repeat(64));
        var preparation=io.saasforge.app.metadatarelease.PreparationTestData.installed(1L,701L,4L,source,21L,31L,"b".repeat(64)).preparation();
        var candidate=new io.saasforge.metadatarelease.core.routing.RouteModels.VersionReference(
                io.saasforge.metadatarelease.core.routing.RouteModels.Origin.PREPARED,"31",preparation);
        var wire=io.saasforge.app.web.config.WebJsonMapper.copyOf(json,new io.saasforge.app.web.config.WebDateTimeProperties());
        var body=json.createObjectNode().put("expectedVersion","0").put("dimension","tenant").put("salt","salt").put("reason","full audience");
        body.putNull("stableVersion");body.putNull("health");body.set("candidate",wire.valueToTree(candidate));
        return body;
    }
    private ObjectNode validSave() {
        var body = json.createObjectNode().put("expectedVersion", "9007199254740993").put("reason", "save");
        var policy = body.putObject("policy").put("bucketDimension", "tenant").put("bucketDimension", "tenant").put("salt", "salt");
        policy.putNull("stableVersion"); policy.putNull("health"); policy.putNull("excluded");
        var rule = policy.putArray("rules").addObject().put("key", "all"); rule.putNull("condition");
        var candidate = rule.putArray("candidates").addObject().put("basisPoints",1000);
        candidate.putObject("reference").put("origin","NATIVE").put("version","23").putNull("preparation");
        return body;
    }
}
