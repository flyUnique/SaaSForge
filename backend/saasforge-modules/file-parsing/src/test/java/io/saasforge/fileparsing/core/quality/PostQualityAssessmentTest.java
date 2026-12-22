package io.saasforge.fileparsing.core.quality;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PostQualityAssessmentTest {
    @Test void repairReferencesAcceptTheSameCanonicalIdentityAsFrozenUnits() {
        String code = "_segment:" + "p".repeat(151);
        var plan = new io.saasforge.fileparsing.core.flow.FileParseUnitPlan(code, 21L, List.of(101L), 31L,
                "handler", "ocr", "1", java.util.Map.of(), "input", null,
                io.saasforge.fileparsing.core.flow.FileParseUnitKind.ROOT, null);
        var assessment = new FileParseQualityAssessment(FileParseQualityAssessment.Decision.REPAIR_REQUIRED,
                List.of(new FileParseQualityAssessment.Repair(plan.unitCode(), "FIELD_INCONSISTENT")));
        assessment.requireAllowedRoots(Set.of(plan.unitCode()));
        assertThat(assessment.repairs()).singleElement().extracting(FileParseQualityAssessment.Repair::unitCode).isEqualTo(code);
    }

    @Test void repairDecisionMustNameRootsAndCannotBeAnEmptyAccept() {
        assertThatThrownBy(() -> new FileParseQualityAssessment(
                FileParseQualityAssessment.Decision.REPAIR_REQUIRED, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void acceptAndRejectCannotSmuggleRepairInstructions() {
        for (var decision : List.of(FileParseQualityAssessment.Decision.ACCEPT, FileParseQualityAssessment.Decision.REJECT)) {
            assertThatThrownBy(() -> new FileParseQualityAssessment(decision, List.of(repair("page-1"))))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void repairUnitsAreDistinctAndMachineReasonsAreBounded() {
        assertThatThrownBy(() -> new FileParseQualityAssessment(FileParseQualityAssessment.Decision.REPAIR_REQUIRED,
                List.of(repair("page-1"), repair("page-1")))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FileParseQualityAssessment.Repair("page-1", "private content\n"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FileParseQualityAssessment.Repair("page-1", "A".repeat(129)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void aHandlerCannotSelectAnotherGroupsRoot() {
        var assessment = new FileParseQualityAssessment(FileParseQualityAssessment.Decision.REPAIR_REQUIRED,
                List.of(repair("page-2")));
        assertThatThrownBy(() -> assessment.requireAllowedRoots(Set.of("page-1")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void assessmentFreezesItsRepairList() {
        var repairs = new ArrayList<>(List.of(repair("page-1")));
        var assessment = new FileParseQualityAssessment(FileParseQualityAssessment.Decision.REPAIR_REQUIRED, repairs);
        repairs.clear();
        assertThat(assessment.repairs()).hasSize(1);
        assertThatThrownBy(() -> assessment.repairs().clear()).isInstanceOf(UnsupportedOperationException.class);
        assessment.requireAllowedRoots(Set.of("page-1"));
    }

    private static FileParseQualityAssessment.Repair repair(String code) {
        return new FileParseQualityAssessment.Repair(code, "FIELD_INCONSISTENT");
    }
}
