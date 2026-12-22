package io.saasforge.contract.application;

import io.saasforge.contract.domain.ContractInstance;
import io.saasforge.esign.application.command.CreateEsignFlowCommand;
import io.saasforge.esign.application.command.EsignSignFieldCommand;
import io.saasforge.esign.application.command.EsignSignerCommand;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ContractSigningInstructionFactoryTest {

    private static final Instant NOW = Instant.parse("2026-08-09T08:00:00Z");

    @Test
    void instructionUsesLogicalRefsAndNeverProviderIds() {
        ContractSigningInstructionFactory factory = new ContractSigningInstructionFactory(
                Clock.fixed(NOW, ZoneOffset.UTC)
        );

        CreateEsignFlowCommand command = factory.create(context(), instanceView(), 2);

        EsignSignerCommand ourSide = command.signers().stream()
                .filter(signer -> signer.signerKey().equals("OUR_COMPANY"))
                .findFirst().orElseThrow();
        assertThat(ourSide.accountSubjectRef().id()).isEqualTo("1201");
        assertThat(ourSide.organizationSubjectRef().id()).isEqualTo("1101");
        assertThat(ourSide.sealSubjectRef().id()).isEqualTo("1401");
        assertThat(command.bizType()).isEqualTo("CONTRACT_INSTANCE");
        assertThat(command.bizId()).isEqualTo("5001");
        assertThat(command.idempotencyKey()).isEqualTo("contract-esign:5001:2");
        assertThat(command.expiresAt()).isEqualTo(NOW.plusSeconds(7 * 24 * 60 * 60));
        assertThat(command.providerSmsNoticeEnabled()).isTrue();
        assertThat(command.signers()).extracting(EsignSignerCommand::signerKey)
                .containsExactly("OUR_COMPANY", "CUSTOMER");
        assertThat(command.signFields()).extracting(field -> field.action().name())
                .containsExactly("ORG_SEAL", "PERSON_SIGNATURE");
        assertThat(command.signFields().getFirst()).satisfies(field -> {
            assertThat(field.keywordOccurrence()).isEqualTo(2);
            assertThat(field.keywordOffsetX()).isEqualTo("60");
            assertThat(field.keywordOffsetY()).isEqualTo("30");
        });
        assertThat(command.signFields().get(1)).satisfies(field -> {
            assertThat(field.x()).isEqualTo("150");
            assertThat(field.y()).isEqualTo("222.5");
        });
        assertThat(command.toString()).doesNotContain("providerAccount", "providerOrganization", "providerSeal");
    }

    @Test
    void instructionConvertsTemplatePreviewRectangleIntoProviderAnchorPoint() {
        ContractSigningInstructionFactory factory = new ContractSigningInstructionFactory(
                Clock.fixed(NOW, ZoneOffset.UTC)
        );

        CreateEsignFlowCommand command = factory.create(context(), withSignFields(instanceView(), List.of(
                Map.ofEntries(
                        Map.entry("fieldKey", "our_company_seal"),
                        Map.entry("signerKey", "OUR_COMPANY"),
                        Map.entry("action", "ORG_SEAL"),
                        Map.entry("positionType", "KEYWORD"),
                        Map.entry("width", "120"), Map.entry("height", "120"),
                        Map.entry("keyword", "盖章："),
                        Map.entry("keywordOccurrence", 1),
                        Map.entry("keywordOffsetX", "90"), Map.entry("keywordOffsetY", "10")
                )
        )), 1);

        EsignSignFieldCommand field = command.signFields().getFirst();
        assertThat(field.positionType().name()).isEqualTo("KEYWORD");
        assertThat(field.keywordOffsetX()).isEqualTo("150");
        assertThat(field.keywordOffsetY()).isEqualTo("70");
    }

    @Test
    void instructionUsesExplicitOccurrenceAndPdfCoordinate() {
        ContractSigningInstructionFactory factory = new ContractSigningInstructionFactory(
                Clock.fixed(NOW, ZoneOffset.UTC)
        );

        CreateEsignFlowCommand command = factory.create(context(), coordinateInstanceView(), 1);

        assertThat(command.signFields().getFirst().keywordOccurrence()).isEqualTo(2);
        assertThat(command.signFields().get(1).y()).isEqualTo("222.5");
    }

    @Test
    void instructionAcceptsCurrentCoordinateRectangleExactlyOnPageBoundary() {
        ContractSigningInstructionFactory factory = new ContractSigningInstructionFactory(
                Clock.fixed(NOW, ZoneOffset.UTC)
        );

        CreateEsignFlowCommand command = factory.create(
                context(), coordinateInstanceView("0", "0", "595", "842"), 1
        );

        assertThat(command.signFields().get(1)).satisfies(field -> {
            assertThat(field.x()).isEqualTo("297.5");
            assertThat(field.y()).isEqualTo("421");
            assertThat(field.width()).isEqualTo("595");
            assertThat(field.height()).isEqualTo("842");
        });
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("extremeCurrentCoordinateCoordinates")
    void instructionRejectsCurrentCoordinateCoordinateThatExceedsDecimalLimits(
            String scenario,
            String x
    ) {
        ContractSigningInstructionFactory factory = new ContractSigningInstructionFactory(
                Clock.fixed(NOW, ZoneOffset.UTC)
        );

        assertThatThrownBy(() -> factory.create(
                context(), coordinateInstanceView(x, "200", "100", "45"), 1
        ))
                .isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_INSTANCE_INVALID");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("validCurrentCoordinateDecimalBoundaries")
    void instructionAcceptsCurrentCoordinateDecimalAtNormalizationBoundary(
            String scenario,
            String x,
            String width
    ) {
        ContractSigningInstructionFactory factory = new ContractSigningInstructionFactory(
                Clock.fixed(NOW, ZoneOffset.UTC)
        );

        CreateEsignFlowCommand command = factory.create(
                context(), coordinateInstanceView(x, "200", width, "45"), 1
        );

        assertThat(command.signFields().get(1).y()).isEqualTo("222.5");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidIntegralSnapshotValues")
    void instructionRejectsFractionalOrOverflowingSnapshotIntegers(
            String scenario,
            ContractInstanceView corrupt
    ) {
        ContractSigningInstructionFactory factory = new ContractSigningInstructionFactory(
                Clock.fixed(NOW, ZoneOffset.UTC)
        );

        assertThatThrownBy(() -> factory.create(context(), corrupt, 1))
                .isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_INSTANCE_INVALID");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidSnapshotEnumsAndFlags")
    void instructionMapsMalformedSnapshotEnumsAndFlagsToStableContractError(
            String scenario,
            ContractInstanceView corrupt,
            String secretValue
    ) {
        ContractSigningInstructionFactory factory = new ContractSigningInstructionFactory(
                Clock.fixed(NOW, ZoneOffset.UTC)
        );

        assertThatThrownBy(() -> factory.create(context(), corrupt, 1))
                .isInstanceOfSatisfying(ContractException.class, error -> {
                    assertThat(error.errorCode()).isEqualTo("CONTRACT_INSTANCE_INVALID");
                    assertThat(error.getMessage()).doesNotContain(secretValue);
                });
    }

    private static ContractInstanceView instanceView() {
        ContractInstance generated = ContractInstance.preparing(
                5001L, 101L, 1L, "ORDER", "ORD-1001", "CT-5001", 2001L, 2101L,
                "create-contract:ORD-1001", 1101L, 1201L, 1401L,
                Map.of("customerName", "Acme Limited"), Map.of("entityName", "Platform Console Limited"),
                List.of(
                        Map.ofEntries(
                                Map.entry("signerKey", "OUR_COMPANY"),
                                Map.entry("signerType", "ORGANIZATION"),
                                Map.entry("signerRole", "我方"),
                                Map.entry("source", "OUR_SIDE"),
                                Map.entry("signOrder", 1),
                                Map.entry("required", true),
                                Map.entry("signingEntityId", 1101L),
                                Map.entry("signerProfileId", 1201L),
                                Map.entry("sealProfileId", 1401L),
                                Map.entry("entityName", "Platform Console Limited"),
                                Map.entry("registrationNo", "CR-1"),
                                Map.entry("signerName", "Alice"),
                                Map.entry("mobile", "85290000000")
                        ),
                        Map.ofEntries(
                                Map.entry("signerKey", "CUSTOMER"),
                                Map.entry("signerType", "PERSON"),
                                Map.entry("signerRole", "客户"),
                                Map.entry("source", "BUSINESS_PARTY"),
                                Map.entry("signOrder", 2),
                                Map.entry("required", true),
                                Map.entry("name", "Bob"),
                                Map.entry("mobile", "85291111111"),
                                Map.entry("refType", "CUSTOMER"),
                                Map.entry("refId", "C-1001")
                        )
                ),
                Map.of("signMode", "SEQUENTIAL", "signDeadlineDays", 7, "allowRuntimeSelection", true),
                List.of(
                        Map.ofEntries(
                                Map.entry("fieldKey", "our_company_seal"),
                                Map.entry("signerKey", "OUR_COMPANY"),
                                Map.entry("action", "ORG_SEAL"),
                                Map.entry("positionType", "KEYWORD"),
                                Map.entry("width", "120"), Map.entry("height", "60"),
                                Map.entry("keyword", "Company Seal"),
                                Map.entry("keywordOccurrence", 2),
                                Map.entry("keywordOffsetX", "0"), Map.entry("keywordOffsetY", "0")
                        ),
                        Map.ofEntries(
                                Map.entry("fieldKey", "customer_signature"),
                                Map.entry("signerKey", "CUSTOMER"),
                                Map.entry("action", "PERSON_SIGNATURE"),
                                Map.entry("positionType", "COORDINATE"),
                                Map.entry("pageNo", 1), Map.entry("x", "100"), Map.entry("y", "200"),
                                Map.entry("width", "100"), Map.entry("height", "45"),
                                Map.entry("coordinateOrigin", "PDF_BOTTOM_LEFT")
                        )
                ), NOW
        ).markGenerated("FILE-1001", NOW);
        return ContractInstanceView.from(generated);
    }

    private static ContractInstanceView coordinateInstanceView() {
        return coordinateInstanceView("100", "200", "100", "45");
    }

    private static ContractInstanceView coordinateInstanceView(
            String x,
            String y,
            String width,
            String height
    ) {
        ContractInstanceView current = instanceView();
        List<Map<String, Object>> historicalFields = current.signFieldSnapshot().stream()
                .map(field -> {
                    LinkedHashMap<String, Object> historical = new LinkedHashMap<>(field);


                    if ("COORDINATE".equals(field.get("positionType"))) {
                        historical.put("x", x);
                        historical.put("y", y);
                        historical.put("width", width);
                        historical.put("height", height);
                    }
                    return Map.copyOf(historical);
                })
                .toList();
        return new ContractInstanceView(
                current.id(), current.tenantId(), current.sourceAppId(), current.bizType(), current.bizId(),
                current.contractNo(), current.templateId(), current.templateVersionId(), current.generatedFileCode(),
                current.signedFileCode(), current.status(), current.idempotencyKey(), current.signingEntityId(),
                current.signerProfileId(), current.sealProfileId(), current.variableSnapshot(),
                current.signingEntitySnapshot(), current.signerSnapshot(), current.signingPolicySnapshot(),
                historicalFields, current.createdAt(), current.updatedAt(), current.versionNo()
        );
    }

    private static Stream<Arguments> extremeCurrentCoordinateCoordinates() {
        return Stream.of(
                Arguments.of("input length exceeds limit", "0".repeat(257)),
                Arguments.of("precision exceeds limit", "1".repeat(129) + "E-128"),
                Arguments.of("positive scale exceeds limit", "1E-129"),
                Arguments.of("negative scale and exponent exceed limit", "0E+129")
        );
    }

    private static Stream<Arguments> validCurrentCoordinateDecimalBoundaries() {
        return Stream.of(
                Arguments.of("positive scale boundary", "1E-128", "2E-128"),
                Arguments.of("negative scale and exponent boundary", "0E+128", "100")
        );
    }

    private static Stream<Arguments> invalidIntegralSnapshotValues() {
        return Stream.of(
                Arguments.of("fractional coordinate page", withFieldValue(
                        instanceView(), 1, "pageNo", new BigDecimal("1.5"))),
                Arguments.of("overflowing keyword occurrence", withFieldValue(
                        instanceView(), 0, "keywordOccurrence", new BigInteger("4294967298"))),
                Arguments.of("fractional signer ID", withSignerValue(
                        instanceView(), 0, "signingEntityId", new BigDecimal("1101.5"))),
                Arguments.of("overflowing signer ID", withSignerValue(
                        instanceView(), 0, "signingEntityId", new BigInteger("18446744073709552717")))
        );
    }

    private static Stream<Arguments> invalidSnapshotEnumsAndFlags() {
        return Stream.of(
                Arguments.of("invalid sign mode", withPolicyValue(
                        instanceView(), "signMode", "SECRET_SIGN_MODE"), "SECRET_SIGN_MODE"),
                Arguments.of("invalid required flag", withSignerValue(
                        instanceView(), 0, "required", "SECRET_REQUIRED"), "SECRET_REQUIRED"),
                Arguments.of("invalid coordinate origin", withFieldValue(
                        instanceView(), 1, "coordinateOrigin", "SECRET_ORIGIN"), "SECRET_ORIGIN")
        );
    }

    private static ContractInstanceView withFieldValue(
            ContractInstanceView current,
            int index,
            String key,
            Object value
    ) {
        List<Map<String, Object>> fields = new java.util.ArrayList<>(current.signFieldSnapshot());
        LinkedHashMap<String, Object> changed = new LinkedHashMap<>(fields.get(index));
        changed.put(key, value);
        fields.set(index, Map.copyOf(changed));
        return withSnapshots(current, current.signerSnapshot(), fields);
    }

    private static ContractInstanceView withSignerValue(
            ContractInstanceView current,
            int index,
            String key,
            Object value
    ) {
        List<Map<String, Object>> signers = new java.util.ArrayList<>(current.signerSnapshot());
        LinkedHashMap<String, Object> changed = new LinkedHashMap<>(signers.get(index));
        changed.put(key, value);
        signers.set(index, Map.copyOf(changed));
        return withSnapshots(current, signers, current.signFieldSnapshot());
    }

    private static ContractInstanceView withPolicyValue(
            ContractInstanceView current,
            String key,
            Object value
    ) {
        LinkedHashMap<String, Object> policy = new LinkedHashMap<>(current.signingPolicySnapshot());
        policy.put(key, value);
        return new ContractInstanceView(
                current.id(), current.tenantId(), current.sourceAppId(), current.bizType(), current.bizId(),
                current.contractNo(), current.templateId(), current.templateVersionId(), current.generatedFileCode(),
                current.signedFileCode(), current.status(), current.idempotencyKey(), current.signingEntityId(),
                current.signerProfileId(), current.sealProfileId(), current.variableSnapshot(),
                current.signingEntitySnapshot(), current.signerSnapshot(), Map.copyOf(policy),
                current.signFieldSnapshot(), current.createdAt(), current.updatedAt(), current.versionNo()
        );
    }

    private static ContractInstanceView withSnapshots(
            ContractInstanceView current,
            List<Map<String, Object>> signers,
            List<Map<String, Object>> fields
    ) {
        return new ContractInstanceView(
                current.id(), current.tenantId(), current.sourceAppId(), current.bizType(), current.bizId(),
                current.contractNo(), current.templateId(), current.templateVersionId(), current.generatedFileCode(),
                current.signedFileCode(), current.status(), current.idempotencyKey(), current.signingEntityId(),
                current.signerProfileId(), current.sealProfileId(), current.variableSnapshot(),
                current.signingEntitySnapshot(), signers, current.signingPolicySnapshot(), fields,
                current.createdAt(), current.updatedAt(), current.versionNo()
        );
    }

    private static ContractInstanceView withSignFields(
            ContractInstanceView current,
            List<Map<String, Object>> fields
    ) {
        return withSnapshots(current, current.signerSnapshot(), fields);
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(101L, "tenant-101", "ADMIN", "Tenant 101", 0),
                new AppContext(1L, "platform", "Platform Console", 0),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 7001L, "Admin", "INTERNAL"),
                Set.of("CONTRACT_ADMIN"), Set.of(), List.of(), "trace-contract"
        );
    }
}
