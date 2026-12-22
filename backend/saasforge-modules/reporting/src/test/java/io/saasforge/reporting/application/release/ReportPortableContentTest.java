package io.saasforge.reporting.application.release;

import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportPortableContentTest {
    @Test
    void preservesParentPresentationAndDisabledStateWithoutTargetIdsOrActors() throws Exception {
        var content = new ReportMetadataReleaseService.ParentContent("monthly_sales", "月度销售", "资源说明", false);
        var mapper = JsonMapper.builder().findAndAddModules().build();
        String encoded = mapper.writeValueAsString(content);
        assertThat(encoded).contains("月度销售", "资源说明", "\"enabled\":false")
                .doesNotContain("appId", "definitionId", "createdBy", "updatedBy");
        assertThat(mapper.readValue(encoded, ReportMetadataReleaseService.ParentContent.class)).isEqualTo(content);
        assertThatThrownBy(() -> new ReportMetadataReleaseService.ParentContent("monthly_sales", " ", null, true))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
