package io.saasforge.contract.application;

import io.saasforge.contract.domain.ContractSignFieldDefinition;
import io.saasforge.contract.domain.ContractSignFieldDefinition.CoordinateOrigin;
import io.saasforge.esign.domain.EsignSignAction;
import io.saasforge.esign.domain.EsignSignFieldPositionType;
import io.saasforge.esign.domain.EsignSignerType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ContractTemplatePreviewDigestTest {

    @Test
    void returnsLowercaseSha256ForCanonicalPreviewInput() {
        String digest = digest(1L, 2L, 3L, 4L, 5L,
                Map.of("contractNo", "C-1"), List.of());

        assertThat(digest).matches("[0-9a-f]{64}");
    }

    @Test
    void recursivelySortedObjectKeysAndNumericSpellingsAreCanonical() {
        Map<String, Object> firstNested = new LinkedHashMap<>();
        firstNested.put("z", new BigDecimal("0.000"));
        firstNested.put("a", new BigDecimal("1.2300"));
        Map<String, Object> first = new LinkedHashMap<>();
        first.put("b", firstNested);
        first.put("a", "value");

        Map<String, Object> secondNested = new LinkedHashMap<>();
        secondNested.put("a", new BigDecimal("1.23"));
        secondNested.put("z", new BigDecimal("-0.0"));
        Map<String, Object> second = new LinkedHashMap<>();
        second.put("a", "value");
        second.put("b", secondNested);

        assertThat(digest(1L, 2L, 3L, 4L, 5L, first, List.of()))
                .isEqualTo(digest(1L, 2L, 3L, 4L, 5L, second, List.of()));
    }

    @Test
    void arrayOrderAndEveryTrustedIdentityOrDocumentInputChangeTheDigest() {
        String baseline = digest(1L, 2L, 3L, 4L, 5L,
                Map.of("items", List.of("a", "b")), List.of());

        assertThat(List.of(
                digest(9L, 2L, 3L, 4L, 5L, Map.of("items", List.of("a", "b")), List.of()),
                digest(1L, 9L, 3L, 4L, 5L, Map.of("items", List.of("a", "b")), List.of()),
                digest(1L, 2L, 9L, 4L, 5L, Map.of("items", List.of("a", "b")), List.of()),
                digest(1L, 2L, 3L, 9L, 5L, Map.of("items", List.of("a", "b")), List.of()),
                digest(1L, 2L, 3L, 4L, 9L, Map.of("items", List.of("a", "b")), List.of()),
                digest(1L, 2L, 3L, 4L, 5L, Map.of("items", List.of("b", "a")), List.of())
        )).allSatisfy(changed -> assertThat(changed).isNotEqualTo(baseline));
    }

    @Test
    void keywordTextOffsetsOccurrenceAndPlacementOrderChangeTheDigest() {
        ContractSignFieldDefinition first = keyword("first", "Alpha", "1.00", "2", 1,
                "120", "60", "our", EsignSignAction.ORG_SEAL, "COMPANY_SEAL");
        ContractSignFieldDefinition second = keyword("second", "Beta", null, null, 2,
                "80", "40", "customer", EsignSignAction.PERSON_SIGNATURE, null);
        String baseline = digest(1L, 2L, 3L, 4L, 5L, Map.of(), List.of(first, second));

        assertThat(List.of(
                digest(1L, 2L, 3L, 4L, 5L, Map.of(), List.of(
                        keyword("changed", "Alpha", "1", "2", 1,
                                "120", "60", "our", EsignSignAction.ORG_SEAL, "COMPANY_SEAL"), second)),
                digest(1L, 2L, 3L, 4L, 5L, Map.of(), List.of(
                        keyword("first", "Changed", "1", "2", 1,
                                "120", "60", "our", EsignSignAction.ORG_SEAL, "COMPANY_SEAL"), second)),
                digest(1L, 2L, 3L, 4L, 5L, Map.of(), List.of(
                        keyword("first", "Alpha", "3", "2", 1,
                                "120", "60", "our", EsignSignAction.ORG_SEAL, "COMPANY_SEAL"), second)),
                digest(1L, 2L, 3L, 4L, 5L, Map.of(), List.of(
                        keyword("first", "Alpha", "1", "4", 1,
                                "120", "60", "our", EsignSignAction.ORG_SEAL, "COMPANY_SEAL"), second)),
                digest(1L, 2L, 3L, 4L, 5L, Map.of(), List.of(
                        keyword("first", "Alpha", "1", "2", 2,
                                "120", "60", "our", EsignSignAction.ORG_SEAL, "COMPANY_SEAL"), second)),
                digest(1L, 2L, 3L, 4L, 5L, Map.of(), List.of(second, first))
        )).allSatisfy(changed -> assertThat(changed).isNotEqualTo(baseline));
    }

    @Test
    void coordinateGeometrySizeAndSigningBusinessFieldsAreExcluded() {
        ContractSignFieldDefinition baselineKeyword = keyword(
                "seal", "Seal", "1", "2", 1,
                "120", "60", "our", EsignSignAction.ORG_SEAL, "COMPANY_SEAL");
        ContractSignFieldDefinition baselineCoordinate = coordinate(
                "signature", "customer", 1, "10", "20", "100", "50",
                EsignSignAction.PERSON_SIGNATURE, null);
        String baseline = digest(1L, 2L, 3L, 4L, 5L, Map.of(),
                List.of(baselineCoordinate, baselineKeyword));

        ContractSignFieldDefinition changedKeywordBusiness = keyword(
                "seal", "Seal", "1.0", "2.00", 1,
                "999", "888", "anotherSigner", EsignSignAction.PERSON_SIGNATURE, "OTHER_SEAL");
        ContractSignFieldDefinition changedCoordinate = coordinate(
                "another-coordinate-key", "another", 9, "500", "700", "10", "20",
                EsignSignAction.ORG_SEAL, "OTHER_SEAL");

        assertThat(digest(1L, 2L, 3L, 4L, 5L, Map.of(),
                List.of(changedCoordinate, changedKeywordBusiness))).isEqualTo(baseline);
    }

    @Test
    void rejectsMissingKeywordOccurrence() {
        ContractSignFieldDefinition legacy = mock(ContractSignFieldDefinition.class);
        when(legacy.positionType()).thenReturn(EsignSignFieldPositionType.KEYWORD);
        when(legacy.fieldKey()).thenReturn("seal");
        when(legacy.keyword()).thenReturn("Seal");
        when(legacy.keywordOffsetX()).thenReturn("1.00");
        when(legacy.keywordOffsetY()).thenReturn("-0.0");
        when(legacy.keywordOccurrence()).thenReturn(null);

        assertThatThrownBy(() -> digest(1L, 2L, 3L, 4L, 5L, Map.of(), List.of(legacy)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("keywordOccurrence must be positive");
    }

    @Test
    void rejectsUnorderedIterableSampleValuesAndDefensiveInvalidOccurrence() {
        assertThatThrownBy(() -> digest(1L, 2L, 3L, 4L, 5L,
                Map.of("unordered", java.util.Set.of("a", "b")), List.of()))
                .isInstanceOf(IllegalArgumentException.class);

        ContractSignFieldDefinition invalid = mock(ContractSignFieldDefinition.class);
        when(invalid.positionType()).thenReturn(EsignSignFieldPositionType.KEYWORD);
        when(invalid.fieldKey()).thenReturn("seal");
        when(invalid.keyword()).thenReturn("Seal");
        when(invalid.keywordOccurrence()).thenReturn(0);
        assertThatThrownBy(() -> digest(1L, 2L, 3L, 4L, 5L, Map.of(), List.of(invalid)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsSampleNumbersOutsideCanonicalDecimalScaleOrPrecisionLimits() {
        for (BigDecimal value : List.of(
                new BigDecimal("1e129"),
                new BigDecimal("1e-129"),
                new BigDecimal("1".repeat(129))
        )) {
            assertThatThrownBy(() -> digest(1L, 2L, 3L, 4L, 5L,
                    Map.of("amount", value), List.of()))
                    .as(value.toString())
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void rejectsKeywordOffsetsOutsideInputLengthScaleOrPrecisionLimits() {
        for (String value : List.of(
                "1e129",
                "1e-129",
                "1".repeat(129),
                "0".repeat(256) + "1"
        )) {
            ContractSignFieldDefinition field = keyword(
                    "seal", "Seal", value, "0", 1,
                    "120", "60", "our", EsignSignAction.ORG_SEAL, "COMPANY_SEAL");

            assertThatThrownBy(() -> digest(1L, 2L, 3L, 4L, 5L, Map.of(), List.of(field)))
                    .as("offset length=%s", value.length())
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    private static String digest(
            Long appId,
            Long templateId,
            Long versionId,
            Long documentTemplateId,
            Long documentMappingId,
            Map<String, Object> sampleData,
            List<ContractSignFieldDefinition> fields
    ) {
        return ContractTemplatePreviewDigest.calculate(
                appId, templateId, versionId, documentTemplateId, 7101L, documentMappingId, sampleData, fields);
    }

    private static ContractSignFieldDefinition keyword(
            String fieldKey,
            String keyword,
            String offsetX,
            String offsetY,
            int occurrence,
            String width,
            String height,
            String signerKey,
            EsignSignAction action,
            String sealPurpose
    ) {
        return new ContractSignFieldDefinition(
                fieldKey,
                signerKey,
                Map.of(EsignSignerType.ORGANIZATION, action),
                EsignSignFieldPositionType.KEYWORD,
                null,
                null,
                null,
                width,
                height,
                keyword,
                offsetX,
                offsetY,
                sealPurpose,
                occurrence,
                null
        );
    }

    private static ContractSignFieldDefinition coordinate(
            String fieldKey,
            String signerKey,
            int pageNo,
            String x,
            String y,
            String width,
            String height,
            EsignSignAction action,
            String sealPurpose
    ) {
        return new ContractSignFieldDefinition(
                fieldKey,
                signerKey,
                Map.of(EsignSignerType.PERSON, action),
                EsignSignFieldPositionType.COORDINATE,
                pageNo,
                x,
                y,
                width,
                height,
                null,
                null,
                null,
                sealPurpose,
                null,
                CoordinateOrigin.PDF_BOTTOM_LEFT
        );
    }
}
