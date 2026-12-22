package io.saasforge.workflow.core;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.workflow.adapter.persistence.mybatis.instance.WorkflowInstanceEntity;
import io.saasforge.workflow.adapter.persistence.mybatis.instance.WorkflowInstanceEntityConverter;
import io.saasforge.workflow.adapter.persistence.mybatis.template.WorkflowTemplateEntity;
import io.saasforge.workflow.adapter.persistence.mybatis.template.WorkflowTemplateEntityConverter;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowOwnerTypeTest {

    private final ObjectMapper json = new tools.jackson.databind.json.JsonMapper();

    @Test
    void preservesApplicationResponsibilityCodesAsJsonStrings() throws Exception {
        WorkflowOwnerType owner = json.readValue("\"APP_REVIEWER\"", WorkflowOwnerType.class);

        assertThat(owner.name()).isEqualTo("APP_REVIEWER");
        assertThat(owner.toString()).isEqualTo("APP_REVIEWER");
        assertThat(owner).isEqualTo(WorkflowOwnerType.valueOf("APP_REVIEWER"));
        assertThat(json.writeValueAsString(owner)).isEqualTo("\"APP_REVIEWER\"");
        assertThat(json.readValue(json.writeValueAsString(owner), WorkflowOwnerType.class)).isEqualTo(owner);
    }

    @Test
    void keepsBuiltInResponsibilityCodesOnTheirExistingStringWire() throws Exception {
        assertThat(json.writeValueAsString(WorkflowOwnerType.CUSTOMER)).isEqualTo("\"CUSTOMER\"");
        assertThat(json.writeValueAsString(WorkflowOwnerType.PLATFORM)).isEqualTo("\"PLATFORM\"");
        assertThat(json.writeValueAsString(WorkflowOwnerType.EXTERNAL)).isEqualTo("\"EXTERNAL\"");
        assertThat(json.readValue("\"PLATFORM\"", WorkflowOwnerType.class)).isEqualTo(WorkflowOwnerType.PLATFORM);
    }

    @Test
    void rejectsMalformedOrOverlongCodesWithoutNormalization() throws Exception {
        assertThat(WorkflowOwnerType.valueOf("A" + "B".repeat(29)).name()).hasSize(30);
        for (String invalid : List.of("", "APP_REVIEWER ", " APP_REVIEWER", "app_reviewer", "APP-REVIEWER",
                "APP.REVIEWER", "1_REVIEWER", "APP/REVIEWER", "A" + "B".repeat(30))) {
            assertThatThrownBy(() -> WorkflowOwnerType.valueOf(invalid)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> json.readValue(json.writeValueAsString(invalid), WorkflowOwnerType.class))
                    .isInstanceOf(tools.jackson.core.JacksonException.class);
        }
        assertThatThrownBy(() -> WorkflowOwnerType.valueOf(null)).isInstanceOf(IllegalArgumentException.class);
    }


}
