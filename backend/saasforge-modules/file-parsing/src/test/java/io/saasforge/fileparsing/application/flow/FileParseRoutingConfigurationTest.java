package io.saasforge.fileparsing.application.flow;

import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.stage.FileParseExecutionPolicyRegistry;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.port.FileParseRoutingProvider;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseRoutingConfigurationTest {
    private static final Map<String, Object> PROVIDER = Map.of("providerCode", "fixture", "providerVersion", "1");
    private final JsonMapper mapper = new JsonMapper();
    private final Catalog catalog = new Catalog();
    private final FileParseRoutingConfiguration routing = new FileParseRoutingConfiguration(List.of(catalog),
            () -> null, () -> null, new FileParseExecutionPolicyRegistry(List.of()),
            FileParseProjectionTransformRegistry.builtins(mapper), mapper);

    @Test
    void resolvesTheExactPinnedReleaseAfterActivationChanges() {
        var pinned = routing.pinForSubmission(entry(11L), 7L).orElseThrow();
        catalog.active = "v2";
        assertThat(pinned).containsEntry("appId", "11").containsEntry("version", "v1");
        var scope = new FileParseExecutionScope(7L, 11L, 21L);
        assertThat(routing.readBoundRelease(scope, PROVIDER, pinned).release().reference().version()).isEqualTo("v1");
        assertThat(routing.pinForSubmission(entry(11L), 7L).orElseThrow()).containsEntry("version", "v2");
    }

    @Test
    void deniesCrossAppBindingAndReleaseContentDrift() {
        var pinned = routing.pinForSubmission(entry(11L), 7L).orElseThrow();
        assertThatThrownBy(() -> routing.readBoundRelease(new FileParseExecutionScope(8L, 12L, 21L), PROVIDER, pinned))
                .isInstanceOf(FileParseStageExecutionException.class).hasMessage("FILE_PARSE_ROUTING_RELEASE_BINDING_INVALID");
        catalog.drift = true;
        assertThatThrownBy(() -> routing.readBoundRelease(new FileParseExecutionScope(7L, 11L, 21L), PROVIDER, pinned))
                .isInstanceOf(FileParseStageExecutionException.class).hasMessage("FILE_PARSE_ROUTING_RELEASE_UNAVAILABLE");
    }

    private static FileParseProfileVersion entry(Long appId) {
        var version = mock(FileParseProfileVersion.class);
        when(version.appId()).thenReturn(appId);
        when(version.stageConfig()).thenReturn(List.of(new StageDefinition(FileParseStageCode.ROUTE,
                "document.route", "1", "local-only-v1", 1, false, PROVIDER)));
        return version;
    }

    private final class Catalog implements FileParseRoutingProvider {
        private String active = "v1";
        private boolean drift;
        @Override public String code() { return "fixture"; }
        @Override public String version() { return "1"; }

        @Override public ReleaseRef currentRelease(Long appId, Long tenantId) {
            return new ReleaseRef(appId, active, "a".repeat(64));
        }

        @Override public Release readRelease(Long appId, Long tenantId, String version) {
            return new Release(new ReleaseRef(appId, version, (drift ? "b" : "a").repeat(64)),
                    List.of(new Route("route", "target", 1, Granularity.GROUP, mapper.createObjectNode())));
        }

        @Override public Match match(FileParseExecutionScope scope, ReleaseRef release, JsonNode evidence) {
            throw new UnsupportedOperationException();
        }
    }
}
