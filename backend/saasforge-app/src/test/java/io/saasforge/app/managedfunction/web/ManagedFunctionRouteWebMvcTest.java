package io.saasforge.app.managedfunction.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.managedfunction.application.ManagedFunctionRouteConflictException;
import io.saasforge.managedfunction.application.ManagedFunctionRoutePublisher;
import io.saasforge.managedfunction.application.ManagedFunctionRouteSource;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.managedfunction.application.ManagedFunctionRouteValidator.TargetDraft;
import io.saasforge.managedfunction.application.ManagedFunctionRouteView;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.security.PermissionDecision;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doNothing;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ManagedFunctionRouteController.class)
class ManagedFunctionRouteWebMvcTest extends AbstractWebMvcSliceTest {

    private static final Instant NOW = Instant.parse("2026-07-25T10:00:00Z");

    @MockitoBean
    private ManagedFunctionRoutePublisher publisher;

    @MockitoBean
    private ManagedFunctionRouteSource routeSource;

    @Test
    void listsRoutesForCurrentApp() throws Exception {
        when(routeSource.list(1L)).thenReturn(List.of(globalRoute("v1", 3L)));

        mockMvc.perform(get("/api/v1/managed-functions/routes")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].functionCode").value("demo.echo"))
                .andExpect(jsonPath("$.data[0].metadataScope").value("GLOBAL"))
                .andExpect(jsonPath("$.data[0].routeConfigVersion").value("v1"))
                .andExpect(jsonPath("$.data[0].versionNo").value("3"))
                .andExpect(jsonPath("$.data[0].updatedAt").exists());

        verify(routeSource).list(1L);
    }

    @Test
    void getsRouteDetailWithStringTimeoutForFrontendEditing() throws Exception {
        when(routeSource.find(1L, "external.site-operation"))
                .thenReturn(Optional.of(globalRoute("external.site-operation", "v1", 0L)));

        mockMvc.perform(get("/api/v1/managed-functions/routes/external.site-operation")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.functionCode").value("external.site-operation"))
                .andExpect(jsonPath("$.data.targets[0].platform").value("GENERIC"))
                .andExpect(jsonPath("$.data.targets[0].sessionRouting.type").value("NONE"))
                .andExpect(jsonPath("$.data.targets[0].timeout").value("PT30S"));

        verify(routeSource).find(1L, "external.site-operation");
    }

    @Test
    void rejectsReadWithoutPermission() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));

        mockMvc.perform(get("/api/v1/managed-functions/routes")
                        .header("Authorization", bearer()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));
    }

    @Test
    void rejectsInvalidPublishRequest() throws Exception {
        mockMvc.perform(put("/api/v1/managed-functions/routes/demo.echo")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "routeConfigVersion": "v2",
                                  "expectedVersionNo": "3",
                                  "targets": [
                                    {
                                      "code": "local",
                                      "transport": "LOCAL",
                                      "invocationMode": "SYNC",
                                      "weight": 1,
                                      "enabled": true,
                                      "timeout": "not-a-duration"
                                    }
                                  ]
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
    }

    @Test
    void publishesReplacementUsingCurrentAppAndUser() throws Exception {
        when(publisher.publish(any(Long.class),
                any(),
                any(),
                any(MetadataScope.class),
                any(),
                any(),
                any(Long.class),
                any(Long.class)))
                .thenReturn(globalRoute("v2", 4L));
        ArgumentCaptor<List<TargetDraft>> targets = ArgumentCaptor.forClass(List.class);

        mockMvc.perform(put("/api/v1/managed-functions/routes/demo.echo")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "functionCode": "demo.renamed",
                                  "metadataScope": "GLOBAL",
                                  "routeConfigVersion": "v2",
                                  "expectedVersionNo": "3",
                                  "targets": [
                                    {
                                      "code": "direct-http",
                                      "platform": "ALIYUN_FC",
                                      "transport": "DIRECT_HTTP",
                                      "invocationMode": "SYNC",
                                      "weight": 1,
                                      "enabled": true,
                                      "controlPlaneProfileCode": "aliyun-sandbox",
                                      "region": "cn-hongkong",
                                      "functionName": "sandbox-runtime",
                                      "endpoint": "https://functions.example/invoke",
                                      "sessionRouting": {
                                        "type": "COOKIE",
                                        "keyName": "FC_INSTANCE_KEY"
                                      },
                                      "timeout": "60s"
                                    }
                                  ]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.functionCode").value("demo.echo"))
                .andExpect(jsonPath("$.data.metadataScope").value("GLOBAL"))
                .andExpect(jsonPath("$.data.routeConfigVersion").value("v2"))
                .andExpect(jsonPath("$.data.versionNo").value("4"))
                .andExpect(jsonPath("$.data.targets[0].timeout").value("PT30S"));

        verify(publisher).publish(
                org.mockito.ArgumentMatchers.eq(1L),
                org.mockito.ArgumentMatchers.eq("demo.echo"),
                org.mockito.ArgumentMatchers.eq("demo.renamed"),
                org.mockito.ArgumentMatchers.eq(MetadataScope.GLOBAL),
                org.mockito.ArgumentMatchers.eq("v2"),
                targets.capture(),
                org.mockito.ArgumentMatchers.eq(3L),
                org.mockito.ArgumentMatchers.eq(1001L)
        );
        assertThat(targets.getValue()).singleElement()
                .satisfies(target -> {
                    assertThat(target.timeout()).isEqualTo(Duration.ofSeconds(60));
                    assertThat(target.controlPlaneProfileCode()).isEqualTo("aliyun-sandbox");
                    assertThat(target.sessionRouting().type().name()).isEqualTo("COOKIE");
                    assertThat(target.sessionRouting().keyName()).isEqualTo("FC_INSTANCE_KEY");
                });
    }

    @Test
    void mapsVersionConflictToConflictResponse() throws Exception {
        when(publisher.publish(any(Long.class),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(Long.class),
                any(Long.class)))
                .thenThrow(new ManagedFunctionRouteConflictException("demo.echo"));

        mockMvc.perform(put("/api/v1/managed-functions/routes/demo.echo")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPublishRequest()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MANAGED_FUNCTION_ROUTE_VERSION_CONFLICT"));
    }

    @Test
    void rejectsOmittedPublishScope() throws Exception {
        var input = new tools.jackson.databind.json.JsonMapper().readTree(validPublishRequest());
        ((tools.jackson.databind.node.ObjectNode) input).remove("metadataScope");
        mockMvc.perform(put("/api/v1/managed-functions/routes/demo.echo")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(input.toString()))
                .andExpect(status().isBadRequest());
        org.mockito.Mockito.verifyNoInteractions(publisher);
    }

    @Test
    void deletesRouteUsingExpectedVersionNo() throws Exception {
        doNothing().when(publisher).delete(1L, "demo.echo", 3L);

        mockMvc.perform(delete("/api/v1/managed-functions/routes/demo.echo")
                        .param("expectedVersionNo", "3")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk());

        verify(publisher).delete(1L, "demo.echo", 3L);
    }

    private static String validPublishRequest() {
        return """
                {
                  "metadataScope": "GLOBAL",
                  "routeConfigVersion": "v2",
                  "expectedVersionNo": "3",
                  "targets": [
                    {
                      "code": "local",
                      "platform": "GENERIC",
                      "transport": "LOCAL",
                      "sessionRouting": {"type": "NONE", "keyName": null},
                      "invocationMode": "SYNC",
                      "weight": 1,
                      "enabled": true,
                      "timeout": "PT30S"
                    }
                  ]
                }
                """;
    }

    private static ManagedFunctionRouteView route(String version, long versionNo) {
        return new ManagedFunctionRouteView(io.saasforge.metadata.MetadataScope.APP,
                1L,
                "demo.echo",
                version,
                NOW,
                versionNo,
                List.of(new ManagedFunctionTargetSnapshot(
                        "local",
                        io.saasforge.managedfunction.domain.ManagedFunctionPlatform.GENERIC,
                        ManagedFunctionTransport.LOCAL,
                        InvocationMode.SYNC,
                        1,
                        true,
                        null,
                        null,
                        null,
                        null,
                        null,
                        io.saasforge.managedfunction.application.ManagedFunctionSessionRouting.none(),
                        Duration.ofSeconds(30),
                        version
                )));
    }

    private static ManagedFunctionRouteView globalRoute(String version, long versionNo) {
        return globalRoute("demo.echo", version, versionNo);
    }

    private static ManagedFunctionRouteView globalRoute(String functionCode, String version, long versionNo) {
        return new ManagedFunctionRouteView(MetadataScope.GLOBAL,
                null,
                functionCode,
                version,
                NOW,
                versionNo,
                List.of(new ManagedFunctionTargetSnapshot(
                        "local",
                        io.saasforge.managedfunction.domain.ManagedFunctionPlatform.GENERIC,
                        ManagedFunctionTransport.LOCAL,
                        InvocationMode.SYNC,
                        1,
                        true,
                        null,
                        null,
                        null,
                        null,
                        null,
                        io.saasforge.managedfunction.application.ManagedFunctionSessionRouting.none(),
                        Duration.ofSeconds(30),
                        version
                )));
    }
}
