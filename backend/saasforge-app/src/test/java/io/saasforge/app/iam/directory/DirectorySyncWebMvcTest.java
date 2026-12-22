package io.saasforge.app.iam.directory;
import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.iam.application.directory.DirectoryIdentityManagementService;
import io.saasforge.iam.application.directory.DirectoryIdentityQueryService;
import io.saasforge.iam.application.directory.DirectorySyncApplicationService;
import io.saasforge.iam.core.directory.DirectoryResultPage;
import io.saasforge.iam.port.directory.DirectorySourceRegistry;
import io.saasforge.security.PermissionDecision;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;
import java.util.List;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@WebMvcTest(controllers = DirectorySyncController.class, properties = "saasforge.auth.token-secret=directory-mvc-test-signing-key-long-enough")
class DirectorySyncWebMvcTest extends AbstractWebMvcSliceTest {
    @MockitoBean private DirectorySyncApplicationService sync;
    @MockitoBean private DirectoryIdentityManagementService bindings;
    @MockitoBean private DirectoryIdentityQueryService query;
    @MockitoBean private DirectorySourceRegistry sources;

    @Test void rejectsClientScopeAndActorOverrides() throws Exception {
        mockMvc.perform(get("/api/v1/iam/identity-sync/runs").queryParam("appId", "2").header("Authorization", bearer()))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/iam/identity-sync/runs").header("Authorization", bearer())
                .contentType(MediaType.APPLICATION_JSON).content("{\"sourceCode\":\"employees\",\"requestId\":\"request\",\"createdBy\":\"2\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(sync, bindings, sources);
    }
    @Test void returnsPagedInternalIdsAndCountsAsStrings() throws Exception {
        when(query.users(any(), any(), anyLong(), anyInt())).thenReturn(new DirectoryResultPage<>(
                List.of(new DirectoryIdentityQueryService.UserCandidate(9007199254740993L, "existing", "Local user")), 9007199254740993L));
        mockMvc.perform(get("/api/v1/iam/identity-sync/user-candidates").header("Authorization", bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].userId").value("9007199254740993"))
                .andExpect(jsonPath("$.data.total").value("9007199254740993"));
    }
    @Test void preservesNegativeExternalUuidAndPositiveBigintStringDuringBinding() throws Exception {
        var key = new io.saasforge.iam.core.directory.DirectorySourceKey("employees", "company-a");
        var now = java.time.Instant.parse("2026-10-14T00:00:00Z");
        var actor = io.saasforge.metadata.installation.MetadataMaintenanceActor.system("test:directory-binding-transport");
        var identity = io.saasforge.iam.core.directory.IamExternalIdentity.observed(9007199254740995L, 1L, key,
                new io.saasforge.iam.core.directory.DirectoryUserSnapshot("-101", "ding-a", null, "Fixture", null, null, null, false),
                9007199254740993L, null, actor, now);
        when(sources.source("employees")).thenReturn(new io.saasforge.iam.core.directory.DirectorySourceDefinition(key, "员工", java.util.Set.of("app-one"), 100));
        when(bindings.bind(any(), org.mockito.ArgumentMatchers.eq(key), org.mockito.ArgumentMatchers.eq("-101"),
                org.mockito.ArgumentMatchers.eq(9007199254740993L))).thenReturn(identity);
        mockMvc.perform(post("/api/v1/iam/identity-sync/bindings").header("Authorization", bearer())
                .contentType(MediaType.APPLICATION_JSON).content("{\"sourceCode\":\"employees\",\"externalUuid\":\"-101\",\"localUserId\":\"9007199254740993\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").value("9007199254740995"));
        org.mockito.Mockito.verify(bindings).bind(any(), org.mockito.ArgumentMatchers.eq(key), org.mockito.ArgumentMatchers.eq("-101"),
                org.mockito.ArgumentMatchers.eq(9007199254740993L));
    }
    @Test void rejectsApiKeyAndMissingActionPermission() throws Exception {
        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyContext());
        mockMvc.perform(get("/api/v1/iam/identity-sync/sources").header("Authorization", "ApiKey test-only"))
                .andExpect(status().isForbidden());
        when(authorizationPort.authorize(any(), any())).thenReturn(PermissionDecision.denied("FORBIDDEN", "Permission denied"));
        mockMvc.perform(get("/api/v1/iam/identity-sync/sources").header("Authorization", bearer()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(sync, bindings, query);
    }
}
