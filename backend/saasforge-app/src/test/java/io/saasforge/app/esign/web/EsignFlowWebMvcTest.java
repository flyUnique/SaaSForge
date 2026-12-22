package io.saasforge.app.esign.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.esign.application.EsignApplicationService;
import io.saasforge.esign.application.EsignCreateFlowResult;
import io.saasforge.esign.application.EsignFlowView;
import io.saasforge.esign.application.command.CreateEsignFlowCommand;
import io.saasforge.esign.domain.EsignFlowStatus;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignProviderSmsNoticeStatus;
import io.saasforge.esign.domain.EsignSignAction;
import io.saasforge.esign.domain.EsignSignField;
import io.saasforge.esign.domain.EsignSignFieldPositionType;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.esign.domain.EsignSigner;
import io.saasforge.esign.domain.EsignSignerStatus;
import io.saasforge.esign.domain.EsignSignerType;
import io.saasforge.security.PermissionDecision;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = EsignFlowController.class,
        properties = {
                "saasforge.auth.token-secret=esign-flow-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class EsignFlowWebMvcTest extends AbstractWebMvcSliceTest {

    @MockitoBean
    private EsignApplicationService esignService;

    @Test
    void createMapsMultiPartyRequestToCommand() throws Exception {
        when(esignService.createFlow(any())).thenReturn(new EsignCreateFlowResult(
                1888888888888888888L,
                "ES1888888888888888888",
                EsignFlowStatus.PREPARING,
                1888888888888888889L
        ));

        mockMvc.perform(post("/api/v1/esign/flows")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "bizType": "order",
                                  "bizId": "123",
                                  "sourceFileCode": "F202607300001",
                                  "signMode": "SEQUENTIAL",
                                  "signers": [
                                    {
                                      "signerKey": "customer_1001",
                                      "signerType": "PERSON",
                                      "signerRole": "CUSTOMER",
                                      "name": "张三",
                                      "mobile": "13800000000",
                                      "refType": "customer",
                                      "refId": "1001",
                                      "signOrder": 1,
                                      "required": true
                                    }
                                  ],
                                  "signFields": [
                                    {
                                      "fieldKey": "customer_signature",
                                      "signerKey": "customer_1001",
                                      "action": "PERSON_SIGNATURE",
                                      "positionType": "COORDINATE",
                                      "pageNo": 1,
                                      "x": "120.0000",
                                      "y": "650.0000",
                                      "width": "120.0000",
                                      "height": "50.0000"
                                    }
                                  ],
                                  "expiresAt": "2026-08-03T10:00:00Z",
                                  "idempotencyKey": "order:123:agreement:v2"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.flowId").value("1888888888888888888"));

        CreateEsignFlowCommand command = capturedCreateCommand();
        assertThat(command.signMode()).isEqualTo(EsignSignMode.SEQUENTIAL);
        assertThat(command.signers()).singleElement().satisfies(signer ->
                assertThat(signer.signerKey()).isEqualTo("customer_1001"));
        assertThat(command.signFields()).singleElement().satisfies(field ->
                assertThat(field.fieldKey()).isEqualTo("customer_signature"));
    }

    @Test
    void createMapsExplicitKeywordOccurrenceAndRejectsMissingOccurrence() throws Exception {
        when(esignService.createFlow(any())).thenReturn(new EsignCreateFlowResult(
                1888888888888888888L, "ES1888888888888888888", EsignFlowStatus.PREPARING, null
        ));
        String payload = createPayloadWithoutOverrides()
                .replace("\"positionType\":\"COORDINATE\"", "\"positionType\":\"KEYWORD\"")
                .replace("\"pageNo\":1,", "")
                .replace("\"x\":\"120.00\",", "")
                .replace("\"y\":\"650.00\",", "")
                .replace("\"width\":\"120.00\",", "\"width\":\"120.00\",\"keyword\":\"Seal\","
                        + "\"keywordOccurrence\":2,");

        mockMvc.perform(post("/api/v1/esign/flows")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk());

        assertThat(capturedCreateCommand().signFields()).singleElement()
                .extracting(field -> field.keywordOccurrence())
                .isEqualTo(2);

        mockMvc.perform(post("/api/v1/esign/flows")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload.replace("\"keywordOccurrence\":2,", "")))
                .andExpect(status().isBadRequest());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidRawOccurrencePayloads")
    void createRejectsInvalidRawKeywordOccurrenceBeforeCallingService(String scenario, String payload)
            throws Exception {
        mockMvc.perform(post("/api/v1/esign/flows")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.message").value(
                        "keywordOccurrence must be a positive integer for keyword position"
                ));

        verify(esignService, never()).createFlow(any());
    }

    @Test
    void createRejectsCoordinateKeywordOccurrenceBeforeCallingService() throws Exception {
        String payload = createPayloadWithoutOverrides().replace(
                "\"positionType\":\"COORDINATE\"",
                "\"positionType\":\"COORDINATE\",\"keywordOccurrence\":2"
        );

        mockMvc.perform(post("/api/v1/esign/flows")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.message").value(
                        "keywordOccurrence must be null for coordinate position"
                ));

        verify(esignService, never()).createFlow(any());
    }

    @Test
    void createRejectsLegacySingleSignerField() throws Exception {
        mockMvc.perform(post("/api/v1/esign/flows")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "bizType": "order",
                                  "bizId": "123",
                                  "sourceFileCode": "F1",
                                  "signer": {
                                    "type": "CUSTOMER",
                                    "name": "张三",
                                    "mobile": "13800000000",
                                    "refType": "customer",
                                    "refId": "1001"
                                  },
                                  "signFields": [],
                                  "expiresAt": "2026-08-03T10:00:00Z",
                                  "idempotencyKey": "legacy"
                                }
                                """))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(esignService);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidEnumPayloads")
    void createRejectsMissingBlankAndInvalidEnumFields(String scenario, String payload) throws Exception {
        mockMvc.perform(post("/api/v1/esign/flows")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(esignService);
    }

    @Test
    void getFlowUsesSecurityContextAndReturnsStructuredSigningData() throws Exception {
        Instant now = Instant.parse("2026-07-27T09:00:00Z");
        when(esignService.getFlow(any(), org.mockito.ArgumentMatchers.eq(1888888888888888888L)))
                .thenReturn(new EsignFlowView(
                        1888888888888888888L,
                        "ES1888888888888888888",
                        EsignProvider.ESIGNBAO,
                        "order",
                        "123",
                        "F_SOURCE",
                        "F_SIGNED",
                        EsignFlowStatus.COMPLETED,
                        EsignSignMode.SEQUENTIAL,
                        List.of(signer(now)),
                        List.of(signField(now)),
                        Instant.parse("2026-08-03T10:00:00Z"),
                        now,
                        null,
                        null,
                        now.plusSeconds(300),
                        null
                ));

        mockMvc.perform(get("/api/v1/esign/flows/1888888888888888888")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.flowId").value("1888888888888888888"))
                .andExpect(jsonPath("$.data.signedFileCode").value("F_SIGNED"))
                .andExpect(jsonPath("$.data.status").value("COMPLETED"))
                .andExpect(jsonPath("$.data.signMode").value("SEQUENTIAL"))
                .andExpect(jsonPath("$.data.signers[0].signerKey").value("customer_1001"))
                .andExpect(jsonPath("$.data.signers[0].signerId").value("1888888888888888887"))
                .andExpect(jsonPath("$.data.signers[0].providerSmsNoticeStatus").value("ACCEPTED"))
                .andExpect(jsonPath("$.data.signFields[0].fieldKey").value("customer_signature"))
                .andExpect(jsonPath("$.data.signFields[0].signerId").value("1888888888888888887"));
    }

    @Test
    void getLatestFlowByBusinessReferenceReturnsSignerUrlsAndNoticeStatus() throws Exception {
        Instant now = Instant.parse("2026-07-27T09:00:00Z");
        when(esignService.findLatestFlow(
                any(),
                org.mockito.ArgumentMatchers.eq("CONTRACT_INSTANCE"),
                org.mockito.ArgumentMatchers.eq("5101")
        )).thenReturn(Optional.of(new EsignFlowView(
                1888888888888888888L,
                "ES1888888888888888888",
                EsignProvider.ESIGNBAO,
                "CONTRACT_INSTANCE",
                "5101",
                "F_SOURCE",
                null,
                EsignFlowStatus.SIGN_URL_READY,
                EsignSignMode.SEQUENTIAL,
                List.of(signer(now)),
                List.of(signField(now)),
                Instant.parse("2026-08-03T10:00:00Z"),
                null,
                null,
                null,
                null,
                null
        )));

        mockMvc.perform(get("/api/v1/esign/flows/latest")
                        .param("bizType", "CONTRACT_INSTANCE")
                        .param("bizId", "5101")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.flowId").value("1888888888888888888"))
                .andExpect(jsonPath("$.data.status").value("SIGN_URL_READY"))
                .andExpect(jsonPath("$.data.signers[0].signUrl")
                        .value("https://esign.example/sign/customer"))
                .andExpect(jsonPath("$.data.signers[0].providerSmsNoticeStatus").value("ACCEPTED"));
    }

    @Test
    void createFlowRejectsTenantAndAppOverrideFields() throws Exception {
        mockMvc.perform(post("/api/v1/esign/flows")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "tenantId":"999",
                                  "sourceAppId":"999",
                                  "appId":"999",
                                  "bizType":"order",
                                  "bizId":"123",
                                  "sourceFileCode":"F_SOURCE",
                                  "signMode":"PARALLEL",
                                  "signers":[],
                                  "signFields":[],
                                  "expiresAt":"2026-08-03T10:00:00Z",
                                  "idempotencyKey":"order:123:service-agreement:v1"
                                }
                                """))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(esignService);
    }

    @Test
    void createFlowRejectsNestedContextOverrideFields() throws Exception {
        when(esignService.createFlow(any())).thenReturn(new EsignCreateFlowResult(
                1888888888888888888L,
                "ES1888888888888888888",
                EsignFlowStatus.PREPARING,
                1888888888888888889L
        ));
        String payload = createPayloadWithoutOverrides().replace(
                "\"signerKey\":\"customer_1001\"",
                "\"tenantId\":\"999\",\"signerKey\":\"customer_1001\""
        );

        mockMvc.perform(post("/api/v1/esign/flows")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(esignService);
    }

    @Test
    void createFlowRejectsRawProviderIdentifiers() throws Exception {
        String payload = createPayloadWithoutOverrides().replace(
                "\"signerKey\":\"customer_1001\"",
                "\"providerAccountId\":\"raw-provider-account\",\"signerKey\":\"customer_1001\""
        );

        mockMvc.perform(post("/api/v1/esign/flows")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(esignService);
    }

    @Test
    void createFlowRequiresCreatePermission() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("FORBIDDEN", "permission denied"));

        mockMvc.perform(post("/api/v1/esign/flows")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createPayloadWithoutOverrides()))
                .andExpect(status().isForbidden());

        verify(esignService, never()).createFlow(any());
    }

    private CreateEsignFlowCommand capturedCreateCommand() {
        ArgumentCaptor<CreateEsignFlowCommand> captor = ArgumentCaptor.forClass(CreateEsignFlowCommand.class);
        verify(esignService).createFlow(captor.capture());
        return captor.getValue();
    }

    private static EsignSigner signer(Instant now) {
        return new EsignSigner(
                1888888888888888887L,
                1L,
                1L,
                1888888888888888888L,
                "customer_1001",
                EsignSignerType.PERSON,
                "CUSTOMER",
                "张三",
                "13800000000",
                null,
                null,
                null,
                null,
                null,
                null,
                "customer",
                "1001",
                1,
                true,
                EsignSignerStatus.SIGNED,
                null,
                null,
                null,
                "provider-signer-1",
                "provider-account-1",
                null,
                null,
                "https://esign.example/sign/customer",
                now.plusSeconds(1800),
                EsignProviderSmsNoticeStatus.ACCEPTED,
                now,
                null,
                now,
                null,
                null,
                Map.of(),
                0L,
                now,
                now
        );
    }

    private static EsignSignField signField(Instant now) {
        return new EsignSignField(
                1888888888888888886L,
                1L,
                1L,
                1888888888888888888L,
                1888888888888888887L,
                "customer_signature",
                EsignSignAction.PERSON_SIGNATURE,
                EsignSignFieldPositionType.COORDINATE,
                1,
                "120.0000",
                "650.0000",
                "120.0000",
                "50.0000",
                null,
                null,
                null,
                null,
                null,
                0L,
                now,
                now
        );
    }

    private static String createPayloadWithoutOverrides() {
        return """
                {
                  "bizType":"order",
                  "bizId":"123",
                  "sourceFileCode":"F_SOURCE",
                  "signMode":"PARALLEL",
                  "signers":[{
                    "signerKey":"customer_1001",
                    "signerType":"PERSON",
                    "signerRole":"CUSTOMER",
                    "name":"张三",
                    "mobile":"13800000000",
                    "refType":"customer",
                    "refId":"1001",
                    "signOrder":1,
                    "required":true
                  }],
                  "signFields":[{
                    "fieldKey":"customer_signature",
                    "signerKey":"customer_1001",
                    "action":"PERSON_SIGNATURE",
                    "positionType":"COORDINATE",
                    "pageNo":1,
                    "x":"120.00",
                    "y":"650.00",
                    "width":"120.00",
                    "height":"50.00"
                  }],
                  "expiresAt":"2026-08-03T10:00:00Z",
                  "idempotencyKey":"order:123:service-agreement:v1"
                }
                """;
    }

    private static Stream<Arguments> invalidEnumPayloads() {
        return Stream.of(
                Arguments.of("missing signMode", removeField("signMode", "PARALLEL")),
                Arguments.of("blank signMode", replaceFieldValue("signMode", "PARALLEL", "")),
                Arguments.of("invalid signMode", replaceFieldValue("signMode", "PARALLEL", "UNKNOWN")),
                Arguments.of("missing signerType", removeField("signerType", "PERSON")),
                Arguments.of("blank signerType", replaceFieldValue("signerType", "PERSON", "")),
                Arguments.of("invalid signerType", replaceFieldValue("signerType", "PERSON", "UNKNOWN")),
                Arguments.of("missing action", removeField("action", "PERSON_SIGNATURE")),
                Arguments.of("blank action", replaceFieldValue("action", "PERSON_SIGNATURE", "")),
                Arguments.of("invalid action", replaceFieldValue("action", "PERSON_SIGNATURE", "UNKNOWN")),
                Arguments.of("missing positionType", removeField("positionType", "COORDINATE")),
                Arguments.of("blank positionType", replaceFieldValue("positionType", "COORDINATE", "")),
                Arguments.of("invalid positionType", replaceFieldValue("positionType", "COORDINATE", "UNKNOWN"))
        );
    }

    private static Stream<Arguments> invalidRawOccurrencePayloads() {
        return Stream.of(
                Arguments.of("fractional occurrence", keywordPayload("1.9")),
                Arguments.of("occurrence above Integer range", keywordPayload("2147483648")),
                Arguments.of("zero occurrence", keywordPayload("0"))
        );
    }

    private static String keywordPayload(String occurrenceLiteral) {
        return createPayloadWithoutOverrides()
                .replace("\"positionType\":\"COORDINATE\"", "\"positionType\":\"KEYWORD\"")
                .replace("\"pageNo\":1,", "")
                .replace("\"x\":\"120.00\",", "")
                .replace("\"y\":\"650.00\",", "")
                .replace("\"width\":\"120.00\",", "\"width\":\"120.00\",\"keyword\":\"Seal\","
                        + "\"keywordOccurrence\":" + occurrenceLiteral + ",");
    }

    private static String removeField(String fieldName, String fieldValue) {
        return createPayloadWithoutOverrides().replace("\"" + fieldName + "\":\"" + fieldValue + "\",", "");
    }

    private static String replaceFieldValue(String fieldName, String currentValue, String replacementValue) {
        return createPayloadWithoutOverrides().replace(
                "\"" + fieldName + "\":\"" + currentValue + "\"",
                "\"" + fieldName + "\":\"" + replacementValue + "\""
        );
    }
}
