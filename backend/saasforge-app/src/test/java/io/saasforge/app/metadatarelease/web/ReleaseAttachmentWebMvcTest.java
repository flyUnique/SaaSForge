package io.saasforge.app.metadatarelease.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.metadatarelease.core.ReleaseAttachmentService;
import io.saasforge.metadatarelease.core.model.PortableAttachment;
import io.saasforge.metadatarelease.core.model.TargetFileReference;
import io.saasforge.security.PermissionDecision;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers=ReleaseAttachmentController.class, properties={"saasforge.auth.token-secret=attachment-web-fixture-with-enough-length","saasforge.auth.token-ttl=30m","saasforge.env=attachment-test"})
class ReleaseAttachmentWebMvcTest extends AbstractWebMvcSliceTest {
    @MockitoBean private ReleaseAttachmentService attachments;
    private final String digest = "a".repeat(64);
    private String path() { return "/api/v1/metadata-releases/receiver/v2/installations/9007199254740993/attachments/"+digest+"/source"; }

    @Test void streamsRawBodyThroughAuthorizedReceiverAndReturnsStringNativeIds() throws Exception {
        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyContext());
        when(attachments.receive(any(),eq(9007199254740993L),eq(digest),eq("source"),any())).thenAnswer(call -> {
            var input = (java.io.InputStream) call.getArgument(4);
            assertThat(input).isInstanceOf(jakarta.servlet.ServletInputStream.class);
            assertThat(input.readAllBytes()).containsExactly(1,2,3,4);
            return new TargetFileReference(9007199254740995L,"TARGET_FILE",1L,1L,
                    new PortableAttachment("source","SOURCE_DOCUMENT","test.pdf","application/pdf",4,"b".repeat(64)));
        });
        mockMvc.perform(post(path()).header("X-Metadata-Release-Protocol","2.1")
                        .header("X-Metadata-Release-Environment","YXR0YWNobWVudC10ZXN0").header("X-Metadata-Release-App","YXBwLW9uZQ")
                        .header("Authorization","ApiKey receiver-key").contentType(MediaType.APPLICATION_OCTET_STREAM).content(new byte[]{1,2,3,4}))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.fileId").value("9007199254740995"))
                .andExpect(jsonPath("$.data.artifactDigest").value(digest)).andExpect(jsonPath("$.data.state").value("AVAILABLE"));
    }

    @Test void bearerAndMissingReceiveCapabilityCannotSendAttachmentBytes() throws Exception {
        mockMvc.perform(post(path()).header("Authorization",bearer()).contentType(MediaType.APPLICATION_OCTET_STREAM).content(new byte[]{1}))
                .andExpect(status().isForbidden());
        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyContext());
        when(authorizationPort.authorize(any(),any())).thenReturn(PermissionDecision.denied("MISSING_ATTACHMENT_PERMISSION","Denied"));
        mockMvc.perform(post(path()).header("X-Metadata-Release-Protocol","2.1")
                        .header("X-Metadata-Release-Environment","YXR0YWNobWVudC10ZXN0").header("X-Metadata-Release-App","YXBwLW9uZQ")
                        .header("Authorization","ApiKey receiver-key").contentType(MediaType.APPLICATION_OCTET_STREAM).content(new byte[]{1}))
                .andExpect(status().isForbidden());
        verifyNoInteractions(attachments);
    }

    @Test void rejectsSourceUrlJsonAndInvalidDigestBeforeCallingTransfer() throws Exception {
        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyContext());
        mockMvc.perform(post(path()).header("X-Metadata-Release-Protocol","2.1")
                        .header("X-Metadata-Release-Environment","YXR0YWNobWVudC10ZXN0").header("X-Metadata-Release-App","YXBwLW9uZQ")
                        .header("Authorization","ApiKey receiver-key").contentType(MediaType.APPLICATION_JSON).content("{\"url\":\"https://source/private\"}"))
                .andExpect(status().isUnsupportedMediaType());
        mockMvc.perform(post(path().replace(digest,"invalid")).header("Authorization","ApiKey receiver-key").contentType(MediaType.APPLICATION_OCTET_STREAM).content(new byte[]{1}))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(attachments);
    }
}
