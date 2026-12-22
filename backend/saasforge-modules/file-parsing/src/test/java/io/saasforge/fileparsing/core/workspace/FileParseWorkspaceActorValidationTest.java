package io.saasforge.fileparsing.core.workspace;

import tools.jackson.databind.node.JsonNodeFactory;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseWorkspaceActorValidationTest {

    private static final Instant NOW = Instant.parse("2026-09-01T06:00:00Z");

    @Test
    void workspaceRecordsRejectSystemActorsWithAnId() {
        assertThatThrownBy(() -> artifact("SYSTEM", 8L, "receipt-1")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> relation("SYSTEM", 8L, "receipt-1")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> group("SYSTEM", 8L, "receipt-1")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> groupItem("SYSTEM", 8L, "receipt-1")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> candidate("SYSTEM", 8L, "receipt-1")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> issue("SYSTEM", 8L, "receipt-1")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> checkpoint("SYSTEM", 8L, "receipt-1")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void workspaceRecordsRequireKnownActorsAndTrustedActorReferences() {
        assertThatThrownBy(() -> artifact("SYS_USER", null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("SYS_USER");
        assertThatThrownBy(() -> artifact("CUSTOMER", 0L, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("CUSTOMER");
        assertThatThrownBy(() -> artifact("EXTERNAL", 8L, "receipt-1"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("actorType");
        assertThatThrownBy(() -> artifact("SYSTEM", null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("executionReference");
        assertThatCode(() -> artifact("SYSTEM", null, "receipt-1")).doesNotThrowAnyException();
        assertThatCode(() -> artifact("SYS_USER", 8L, null)).doesNotThrowAnyException();
    }

    private static FileParseArtifact artifact(String actorType, Long actorId, String actorRef) {
        return new FileParseArtifact(
                1L, 1L, 1L, 1L, null, null, FileParseArtifactRole.INPUT,
                "FILE-1", "image/png", 1L,
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                null, null, null, null, false, false, Map.of(), actorType, actorId, actorRef, NOW
        );
    }

    private static FileParseArtifactRelation relation(String actorType, Long actorId, String actorRef) {
        return new FileParseArtifactRelation(
                1L, 1L, 1L, 1L, 2L, 3L, FileParseArtifactRelationType.EVIDENCE_OF,
                0, actorType, actorId, actorRef, NOW
        );
    }

    private static FileParseGroup group(String actorType, Long actorId, String actorRef) {
        return new FileParseGroup(
                1L, 1L, 1L, 1L, "group-1", "document", 0, FileParseGroupState.DRAFT,
                BigDecimal.ONE, Map.of(), 0L,
                actorType, actorId, actorRef, NOW, actorType, actorId, actorRef, NOW
        );
    }

    private static FileParseGroupItem groupItem(String actorType, Long actorId, String actorRef) {
        return new FileParseGroupItem(
                1L, 1L, 1L, 1L, 2L, 3L, 0, FileParseGroupItemRole.PAGE,
                actorType, actorId, actorRef, NOW
        );
    }

    private static FileParseCandidateItem candidate(String actorType, Long actorId, String actorRef) {
        return new FileParseCandidateItem(
                1L, 1L, 1L, 1L, 2L, null, null, "candidate-1", "v1", JsonNodeFactory.instance.objectNode(),
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                100, 0, 0, FileParseCandidateItemState.DRAFT, Map.of(), 0L,
                actorType, actorId, actorRef, NOW, actorType, actorId, actorRef, NOW, null
        );
    }

    private static FileParseIssue issue(String actorType, Long actorId, String actorRef) {
        return new FileParseIssue(
                1L, 1L, 1L, 1L, null, null, null, null, "BLOCKING_ISSUE",
                FileParseIssueSeverity.BLOCKING, true, false, "safe message", null,
                actorType, actorId, actorRef, NOW
        );
    }

    private static FileParseCheckpoint checkpoint(String actorType, Long actorId, String actorRef) {
        return new FileParseCheckpoint(
                1L, 1L, 1L, 1L, 2L, io.saasforge.fileparsing.core.stage.FileParseStageCode.PREPROCESS,
                1, 1, FileParseCheckpointType.GROUP_CONFIRMATION, FileParseCheckpointState.OPEN,
                JsonNodeFactory.instance.objectNode(), Map.of(), 0L, null, actorType, actorId, actorRef, NOW,
                null, null, null, null
        );
    }
}
