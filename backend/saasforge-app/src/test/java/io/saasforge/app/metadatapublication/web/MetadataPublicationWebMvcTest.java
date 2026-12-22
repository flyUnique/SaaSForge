package io.saasforge.app.metadatapublication.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Action;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Capability;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.State;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = MetadataPublicationController.class, properties = {
        "saasforge.auth.token-secret=metadata-publication-test-secret-with-enough-length", "saasforge.auth.token-ttl=30m"})
class MetadataPublicationWebMvcTest extends AbstractWebMvcSliceTest {
    @MockitoBean MetadataPublicationService publications;
    private static final Long VERSION = 2102946655291572226L;
    private static final String PATH = "/api/v1/metadata-changes/WORKFLOW_TEMPLATE/review/versions/" + VERSION + "/publication";
    private static final State STATE = new State(VERSION, "content:1", List.of(new Capability(Action.PUBLISH, "发布", true, null)));

    @Test void exactVersionAndTenantScopeComeFromTrustedSession() throws Exception {
        var identity = new MetadataIdentity(MetadataScope.TENANT, 1L, 1L, "WORKFLOW_TEMPLATE", "review");
        when(publications.state(any(), eq(identity), eq(VERSION))).thenReturn(STATE);
        mockMvc.perform(get(PATH).param("metadataScope", "TENANT").param("appId", "999").param("tenantId", "888")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.revisionId").value(VERSION.toString()))
                .andExpect(jsonPath("$.data.actions[0].action").value("PUBLISH"));
        verify(publications).state(any(), eq(identity), eq(VERSION));
    }

    @Test void delegatesConfirmedActionWithOpaqueContentRevision() throws Exception {
        var identity = new MetadataIdentity(MetadataScope.APP, 1L, "WORKFLOW_TEMPLATE", "review");
        when(publications.execute(any(), eq(identity), eq(VERSION), eq(Action.PUBLISH), eq("content:1"), eq("校验完成")))
                .thenReturn(STATE);
        mockMvc.perform(post(PATH).param("metadataScope", "APP").header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"action":"PUBLISH","expectedContentRevision":"content:1","reason":"校验完成"}
                                """))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.contentRevision").value("content:1"));
    }

    @Test void rejectsInjectedActorsScopesAndUnknownActions() throws Exception {
        for (String body : List.of(
                "{\"action\":\"PUBLISH\",\"expectedContentRevision\":\"1\",\"reason\":\"test\",\"actorId\":\"1001\"}",
                "{\"action\":\"PUBLISH\",\"expectedContentRevision\":\"1\",\"reason\":\"test\",\"appId\":\"2\"}",
                "{\"action\":\"IGNORE_CHECKS\",\"expectedContentRevision\":\"1\",\"reason\":\"test\"}")) {
            mockMvc.perform(post(PATH).param("metadataScope", "APP").header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(publications);
    }

    @Test void authenticatedSystemUserIsRequired() throws Exception {
        mockMvc.perform(get(PATH).param("metadataScope", "APP")).andExpect(status().isUnauthorized());
        mockMvc.perform(get(PATH).param("metadataScope", "APP").header("Authorization", bearer(customerContext())))
                .andExpect(status().isForbidden());
        verifyNoInteractions(publications);
    }
}
