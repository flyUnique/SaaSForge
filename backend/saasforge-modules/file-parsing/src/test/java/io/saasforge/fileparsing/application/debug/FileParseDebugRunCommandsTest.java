package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode;
import io.saasforge.fileparsing.core.debug.FileParseDebugTarget;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;

class FileParseDebugRunCommandsTest {
    private final FileParseDebugPlanFactory.TargetChoice candidate=new FileParseDebugPlanFactory.TargetChoice(
            FileParseDebugPlan.Side.CANDIDATE,FileParseDebugTarget.Kind.PUBLISHED,2L,0,null,List.of());
    @Test void boundsAndSideSemanticsAreValidatedBeforeAnyIo() {
        var one=new FileParseDebugRunCommands.CaseSelection(1L,List.of(candidate));
        assertThat(new FileParseDebugRunCommands.Submit("one",Mode.RULE_REPLAY,List.of(one)).cases()).hasSize(1);
        assertThatThrownBy(() -> new FileParseDebugRunCommands.Submit("one",Mode.PARSE_COMPARE,List.of(one))).hasMessageContaining("BOTH_SIDES");
        assertThatThrownBy(() -> new FileParseDebugRunCommands.Submit("one",Mode.RULE_REPLAY,List.of())).hasMessageContaining("CASE_LIMIT");
        assertThatThrownBy(() -> new FileParseDebugRunCommands.Submit("one",Mode.RULE_REPLAY,List.of(one,one))).hasMessageContaining("CASE_LIMIT");
        assertThatThrownBy(() -> new FileParseDebugRunCommands.Submit("one",Mode.RULE_REPLAY,
                java.util.stream.LongStream.rangeClosed(1,101).mapToObj(id -> new FileParseDebugRunCommands.CaseSelection(id,List.of(candidate))).toList())).hasMessageContaining("CASE_LIMIT");
        assertThatThrownBy(() -> new FileParseDebugRunCommands.Resume("x".repeat(201))).hasMessageContaining("IDEMPOTENCY");
    }
}
