package io.saasforge.app.metadatachange.routing;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.routing.RouteChecks;
import io.saasforge.metadatarelease.core.routing.RouteModels;
import io.saasforge.metadatarelease.core.routing.RouteObservationService;
import io.saasforge.metadatarelease.core.routing.RouteService;
import io.saasforge.security.PermissionDecision;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers=MetadataRouteController.class,properties={"saasforge.auth.token-secret=metadata-route-test-secret-with-enough-length","saasforge.auth.token-ttl=30m"})
class MetadataRouteWebMvcTest extends AbstractWebMvcSliceTest {
    @MockitoBean RouteService routes;
    @MockitoBean RouteObservationService observations;
    private static final String BASE="/api/v1/metadata-version-routes/TEST/same";
    private static final MetadataIdentity APP=new MetadataIdentity(MetadataScope.APP,1L,"TEST","same");
    private static final RouteModels.Descriptor DESCRIPTOR=new RouteModels.Descriptor("TEST","Test",true,List.of(),List.of(),Set.of(MetadataScope.APP,MetadataScope.TENANT,MetadataScope.GLOBAL));

    @Test void explainsTypedVersionUsingTrustedOwnerAndLosslessRevision() throws Exception {
        when(routes.resolve(any(),eq(APP),eq(RouteModels.Mode.FOLLOW),eq(null))).thenReturn(new RouteModels.Decision(APP,
                new RouteModels.ExactVersion(RouteModels.VersionReference.nativeVersion("2102946655291572226"),"content:7","a".repeat(64),List.of(),Map.of(),Map.of()),9007199254740993L,RouteModels.Mode.FOLLOW,"pilot","CANDIDATE",34));
        mockMvc.perform(post(BASE+"/explain").param("metadataScope","APP").header("Authorization",bearer()).contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"FOLLOW\",\"reference\":null}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.identity.appId").value("1"))
                .andExpect(jsonPath("$.data.version.reference.origin").value("NATIVE"))
                .andExpect(jsonPath("$.data.version.reference.version").value("2102946655291572226"))
                .andExpect(jsonPath("$.data.policyRevision").value("9007199254740993"));
    }
    @ParameterizedTest @ValueSource(strings={"APP","TENANT","GLOBAL"})
    void scopesAreExplicitAndConstructedOnlyFromTrustedContext(String scope) throws Exception {
        var identity=new MetadataIdentity(MetadataScope.valueOf(scope),scope.equals("GLOBAL")?null:1L,scope.equals("TENANT")?1L:null,"TEST","same");
        when(routes.get(any(),eq(identity))).thenReturn(new RouteModels.View(DESCRIPTOR,null));
        mockMvc.perform(get(BASE).param("metadataScope",scope).header("Authorization",bearer())).andExpect(status().isOk());
        verify(routes).get(any(),eq(identity));
    }
    @ParameterizedTest @ValueSource(strings={"appId","tenantId","actorId","attributes","tenantIds","includeFutureTenants"})
    void clientCannotOverrideAuthorityOrTheServerFrozenAudience(String field) throws Exception {
        var body=objectMapper.readTree(fullAudience());((tools.jackson.databind.node.ObjectNode)body).put(field,"999");
        mockMvc.perform(post(BASE+"/full-audience").param("metadataScope","APP").header("Authorization",bearer()).contentType(MediaType.APPLICATION_JSON).content(body.toString()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("METADATA_ROUTE_INVALID"));
        verifyNoInteractions(routes,observations);
    }
    @Test void fullAudienceRequiresExplicitCasAndPassesTheCompleteTypedCandidate() throws Exception {
        mockMvc.perform(post(BASE+"/full-audience").param("metadataScope","APP").header("Authorization",bearer()).contentType(MediaType.APPLICATION_JSON).content(fullAudience())).andExpect(status().isOk());
        verify(routes).saveFullAudience(any(),eq(APP),eq(9007199254740993L),eq(null),eq(RouteModels.VersionReference.nativeVersion("9223372036854775807")),eq("tenant"),eq("salt"),eq(null),eq("freeze audience"));
    }
    @Test void fullAudiencePreservesTheInstalledPreparationIncludingNativeOwnerAndCandidate() throws Exception {
        var source=new io.saasforge.metadatarelease.core.model.ArtifactRef(
                new io.saasforge.metadatarelease.core.model.ArtifactKey("REPORT_VERSION","APP","source-app",null,"sales"),"dev","1","a".repeat(64));
        var preparation=io.saasforge.app.metadatarelease.PreparationTestData.installed(1L,701L,4L,source,21L,31L,"b".repeat(64)).preparation();
        var candidate=new RouteModels.VersionReference(RouteModels.Origin.PREPARED,"31",preparation);
        var body=(tools.jackson.databind.node.ObjectNode)objectMapper.readTree(fullAudience());
        body.set("candidate",io.saasforge.app.web.config.WebJsonMapper.copyOf(objectMapper,new io.saasforge.app.web.config.WebDateTimeProperties()).valueToTree(candidate));
        org.assertj.core.api.Assertions.assertThat(body.at("/candidate/preparation/candidate/revision/kind").asText()).isEqualTo("STATE_DIGEST");
        mockMvc.perform(post(BASE+"/full-audience").param("metadataScope","APP").header("Authorization",bearer()).contentType(MediaType.APPLICATION_JSON).content(body.toString())).andExpect(status().isOk());
        verify(routes).saveFullAudience(any(),eq(APP),eq(9007199254740993L),eq(null),eq(candidate),eq("tenant"),eq("salt"),eq(null),eq("freeze audience"));
    }
    @ParameterizedTest @ValueSource(strings={"full-audience","activate","pause","observe","rollback"})
    void apiKeysCannotManageOrObserveRoutes(String action) throws Exception {
        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyContext());
        mockMvc.perform(post(BASE+"/"+action).param("metadataScope","APP").header("Authorization","ApiKey receiver-key").contentType(MediaType.APPLICATION_JSON).content(command(action)))
                .andExpect(status().isForbidden());
        verifyNoInteractions(routes,observations);
    }
    @ParameterizedTest @ValueSource(strings={"full-audience","activate","pause","observe","rollback"})
    void everyMutationAndObservationRequiresItsCurrentPermission(String action) throws Exception {
        when(authorizationPort.authorize(any(),any())).thenReturn(PermissionDecision.denied("FORBIDDEN","denied"));
        mockMvc.perform(post(BASE+"/"+action).param("metadataScope","APP").header("Authorization",bearer()).contentType(MediaType.APPLICATION_JSON).content(command(action)))
                .andExpect(status().isForbidden());
        verifyNoInteractions(routes,observations);
    }
    @ParameterizedTest @ValueSource(strings={"1","\"01\"","\"9223372036854775808\"","1.9"})
    void casRejectsNumbersNoncanonicalStringsAndOverflow(String value) throws Exception {
        mockMvc.perform(post(BASE+"/activate").param("metadataScope","APP").header("Authorization",bearer()).contentType(MediaType.APPLICATION_JSON).content("{\"expectedVersion\":"+value+",\"reason\":\"activate\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(routes);
    }
    @Test void preparedOriginRequiresTheRealPreparationAndCannotBeGuessedFromNullIds() throws Exception {
        mockMvc.perform(post(BASE+"/full-audience").param("metadataScope","APP").header("Authorization",bearer()).contentType(MediaType.APPLICATION_JSON).content(fullAudience().replace("NATIVE","PREPARED")))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(routes);
    }
    @Test void observationAndRollbackUseCurrentTypedCommandsAndLongWireValues() throws Exception {
        when(observations.observe(any(),eq(APP),eq(9007199254740993L),any())).thenReturn(new RouteObservationService.Observation(9007199254740993L,2L,true,RouteObservationService.Outcome.PAUSED));
        mockMvc.perform(post(BASE+"/observe").param("metadataScope","APP").header("Authorization",bearer()).contentType(MediaType.APPLICATION_JSON).content("{\"revision\":\"9007199254740993\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.sampleCount").value("9007199254740993")).andExpect(jsonPath("$.data.outcome").value("PAUSED"));
        mockMvc.perform(post(BASE+"/rollback").param("metadataScope","APP").header("Authorization",bearer()).contentType(MediaType.APPLICATION_JSON).content("{\"expectedVersion\":\"7\",\"targetRevision\":\"2\",\"reason\":\"rollback\"}"))
                .andExpect(status().isOk());
        verify(routes).rollback(any(),eq(APP),eq(7L),eq(2L),eq("rollback"));
    }
    @Test void unknownResourcesMissingAuthenticationAndCustomerRemainDenied() throws Exception {
        when(routes.get(any(),any())).thenThrow(RouteChecks.unavailable("RESOURCE_UNREGISTERED"));
        mockMvc.perform(get(BASE).param("metadataScope","APP").header("Authorization",bearer())).andExpect(jsonPath("$.success").value(false)).andExpect(jsonPath("$.code").value("METADATA_ROUTE_RESOURCE_UNREGISTERED"));
        mockMvc.perform(get(BASE).param("metadataScope","APP")).andExpect(status().isUnauthorized());
        mockMvc.perform(get(BASE).param("metadataScope","APP").header("Authorization",bearer(customerContext()))).andExpect(status().isForbidden());
    }
    @Test void nestedForgedActorFieldsAndOldUntypedVersionFormatAreRejected() throws Exception {
        for(String payload:List.of("{\"expectedVersion\":\"0\",\"reason\":\"save\",\"actorId\":\"9\"}","{\"expectedVersion\":\"0\",\"reason\":\"save\",\"policy\":{\"stableVersion\":\"23\",\"bucketDimension\":\"tenant\",\"salt\":\"salt\",\"excluded\":null,\"rules\":[],\"health\":null}}"))
            mockMvc.perform(put(BASE).param("metadataScope","APP").header("Authorization",bearer()).contentType(MediaType.APPLICATION_JSON).content(payload)).andExpect(status().isBadRequest());
        verifyNoInteractions(routes);
    }
    private static String command(String action) {
        return switch(action){case "full-audience"->fullAudience();case "observe"->"{\"revision\":\"2\"}";case "rollback"->"{\"expectedVersion\":\"2\",\"targetRevision\":\"1\",\"reason\":\"rollback\"}";default->"{\"expectedVersion\":\"1\",\"reason\":\"act\"}";};
    }
    private static String fullAudience(){return "{\"expectedVersion\":\"9007199254740993\",\"stableVersion\":null,\"candidate\":{\"origin\":\"NATIVE\",\"version\":\"9223372036854775807\",\"preparation\":null},\"dimension\":\"tenant\",\"salt\":\"salt\",\"health\":null,\"reason\":\"freeze audience\"}";}
}
