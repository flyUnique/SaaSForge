package io.saasforge.app.metadatachange.web;

import io.saasforge.app.iam.application.IamInitializationHistoryService;
import io.saasforge.app.iam.web.IamInitializationHistoryController;
import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.metadatachange.core.MetadataComparison;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.core.MetadataRevisionDetail;
import io.saasforge.metadatachange.core.MetadataRevisionPage;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = IamInitializationHistoryController.class,
        properties = {"saasforge.auth.token-secret=metadata-version-test-secret-with-enough-length", "saasforge.auth.token-ttl=30m"})
class IamInitializationHistoryWebMvcTest extends AbstractWebMvcSliceTest {
    @MockitoBean IamInitializationHistoryService service;
    @Test void wrapperKeepsOriginalCallerAndSharesNativeHistoryJson() throws Exception {
        long templateId = 2102946655291572200L;
        long revisionId = 2102946655291572226L;
        var identity = new MetadataIdentity(MetadataScope.APP, 3L, "IAM_INITIALIZATION_TEMPLATE", Long.toString(templateId));
        var revision = new MetadataRevision(revisionId, identity, 3, null, null,
                new MetadataSnapshotCodec().project(1, Map.of("description", "Native")), null,
                null, null, null, null, "PUBLISHED", true, "source-digest", "RESOURCE_APPLICATION_SERVICE_REQUIRED");
        when(service.list(any(), eq(templateId), eq(2), eq(1))).thenReturn(new MetadataRevisionPage(List.of(revision), 3, revisionId + 1));
        when(service.get(any(), eq(templateId), eq(revisionId))).thenReturn(new MetadataRevisionDetail(revision, revisionId + 1));
        when(service.compare(any(), eq(templateId), eq(revisionId), eq(revisionId + 1))).thenReturn(new MetadataComparison(revisionId, revisionId + 1, true, List.of()));
        String path = "/api/v1/iam/tenant-app-initialization/templates/" + templateId + "/history";
        mockMvc.perform(get(path).param("pageNo", "2").param("pageSize", "1").param("appId", "999").header("Authorization", bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].id").value(Long.toString(revisionId)))
                .andExpect(jsonPath("$.data.items[0].identity.appId").value("3"))
                .andExpect(jsonPath("$.data.items[0].current").value(false)).andExpect(jsonPath("$.data.items[0].canRestore").value(false));
        mockMvc.perform(get(path + "/" + revisionId).header("Authorization", bearer())).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.contentRevision").value("source-digest")).andExpect(jsonPath("$.data.versionNo").value("3"));
        mockMvc.perform(get(path + "/compare").param("leftId", Long.toString(revisionId)).param("rightId", Long.toString(revisionId + 1)).header("Authorization", bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.leftId").value(Long.toString(revisionId)));
        verify(service).list(org.mockito.ArgumentMatchers.argThat(context -> context.appId().equals(1L)), eq(templateId), eq(2), eq(1));
    }
    @Test void customerIsRejectedAtTheWrapperBoundary() throws Exception {
        mockMvc.perform(get("/api/v1/iam/tenant-app-initialization/templates/99/history").header("Authorization", bearer(customerContext())))
                .andExpect(status().isForbidden());
    }
}
