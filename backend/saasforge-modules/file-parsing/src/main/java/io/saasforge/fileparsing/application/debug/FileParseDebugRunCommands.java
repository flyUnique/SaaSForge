package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode;
import java.util.List;
import java.util.Objects;

/** Client selections only. No actor, scope, frozen facts, execution identity or server policy. */
public final class FileParseDebugRunCommands {
    private FileParseDebugRunCommands() { }
    public record CaseSelection(Long revisionId, List<FileParseDebugPlanFactory.TargetChoice> targets) {
        public CaseSelection {
            if (revisionId == null || revisionId < 1) throw new IllegalArgumentException("DEBUG_REVISION_REQUIRED");
            targets = List.copyOf(targets).stream().sorted(java.util.Comparator.comparing(FileParseDebugPlanFactory.TargetChoice::side)).toList();
            if (targets.isEmpty() || targets.size() > 2 || targets.stream().map(FileParseDebugPlanFactory.TargetChoice::side).distinct().count() != targets.size()
                    || targets.stream().noneMatch(choice -> choice.side() == FileParseDebugPlan.Side.CANDIDATE))
                throw new IllegalArgumentException("DEBUG_CANDIDATE_REQUIRED");
        }
    }
    public record Submit(String idempotencyKey, Mode mode, List<CaseSelection> cases) {
        public Submit {
            key(idempotencyKey); Objects.requireNonNull(mode); cases = List.copyOf(cases);
            if (cases.isEmpty() || cases.size() > 100 || cases.stream().map(CaseSelection::revisionId).distinct().count() != cases.size())
                throw new IllegalArgumentException("DEBUG_RUN_CASE_LIMIT");
            if (mode == Mode.PARSE_COMPARE && cases.stream().anyMatch(value -> value.targets().size() != 2))
                throw new IllegalArgumentException("DEBUG_COMPARE_REQUIRES_BOTH_SIDES");
        }
    }
    public record Resume(String idempotencyKey) { public Resume { key(idempotencyKey); } }
    private static void key(String value) {
        if (value == null || value.isBlank() || value.length() > 200 || value.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("DEBUG_IDEMPOTENCY_KEY_REQUIRED");
    }
}
