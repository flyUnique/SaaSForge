package io.saasforge.fileparsing.core.profile;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;

class FileParseProfileSnapshotsTest {
    private final JsonMapper mapper = new JsonMapper();

    @Test void retiredSettingsCannotBeDiscardedToMakeDifferentPublishedContentMatch() {
        var current = mapper.createObjectNode();
        current.putObject("retentionPolicy").put("intermediateDays", 7);
        var original = current.deepCopy();
        ((ObjectNode) original.get("retentionPolicy")).put("candidatePayloadDaysAfterTerminal", 30);
        assertThat(FileParseProfileSnapshots.matchesPublishedContent(original, CanonicalJson.sha256Hex(original), current)).isFalse();
        assertThat(original.at("/retentionPolicy/candidatePayloadDaysAfterTerminal").intValue()).isEqualTo(30);
    }

    @Test void exactPublishedContentRequiresItsActualDigest() {
        var current = mapper.createObjectNode().put("profileCode", "current");
        assertThat(FileParseProfileSnapshots.matchesPublishedContent(current, CanonicalJson.sha256Hex(current), current.deepCopy())).isTrue();
        assertThat(FileParseProfileSnapshots.matchesPublishedContent(current, "0".repeat(64), current)).isFalse();
    }
}
