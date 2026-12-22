package io.saasforge.esign.adapter.provider.esignbao;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.esign.application.EsignException;
import io.saasforge.esign.domain.EsignSignAction;
import io.saasforge.esign.domain.EsignSignField;
import io.saasforge.esign.domain.EsignSignFieldPositionType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EsignbaoSignFieldPositionMapperTest {

    private final EsignbaoSignFieldPositionMapper mapper = new EsignbaoSignFieldPositionMapper();
    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();

    @Test
    void coordinateMappingKeepsContractPdfBottomLeftRectangleIsolatedFromProviderPayload() {
        EsignbaoSignFieldPositionMapper.MappedPosition mapped = mapper.mapCoordinate(EsignSignField.create(
                21L, 10L, 1L, 20L, 11L, "signature", EsignSignAction.PERSON_SIGNATURE,
                EsignSignFieldPositionType.COORDINATE, 2, "123.40", "456.70", "120.00", "60.00",
                null, null, null, null, Instant.EPOCH
        ));

        assertThat(mapped.pageNo()).isEqualTo(2);
        assertThat(mapped.x()).isEqualByComparingTo("123.40");
        assertThat(mapped.y()).isEqualByComparingTo("456.70");
        assertThat(mapped.width()).isEqualByComparingTo("120.00");
        assertThat(mapped.height()).isEqualByComparingTo("60.00");
    }

    @Test
    void keywordMappingFlattensAllCoordinatesAndSelectsStableOneBasedOccurrence() throws Exception {
        JsonNode keywordNode = objectMapper.readTree("""
                {"positions":[
                  {"pageNum":2,"coordinates":[{"positionX":50,"positionY":100}]},
                  {"pageNum":1,"coordinates":[
                    {"positionX":100.25,"positionY":200.5},
                    {"positionX":90,"positionY":300}
                  ]}
                ]}
                """);
        EsignSignField field = EsignSignField.create(
                22L, 10L, 1L, 20L, 12L, "seal", EsignSignAction.ORG_SEAL,
                EsignSignFieldPositionType.KEYWORD, null, null, null, "120", "50", "Company Seal",
                "10.5", "-2.5", 2, Instant.EPOCH
        );

        EsignbaoSignFieldPositionMapper.MappedPosition mapped = mapper.mapKeyword(field, keywordNode);

        assertThat(mapped.pageNo()).isEqualTo(1);
        assertThat(mapped.x()).isEqualByComparingTo("110.75");
        assertThat(mapped.y()).isEqualByComparingTo("198.0");
    }

    @Test
    void occurrenceZeroAndOutOfRangeFailWithoutFallback() throws Exception {
        JsonNode keywordNode = objectMapper.readTree("""
                {"positions":[{"pageNum":1,"coordinates":[{"positionX":10,"positionY":20}]}]}
                """);

        assertThatThrownBy(() -> mapper.selectKeywordPosition(keywordNode, 0))
                .isInstanceOf(EsignException.class)
                .extracting(error -> ((EsignException) error).errorCode())
                .isEqualTo("ESIGN_PROVIDER_REJECTED");
        assertThatThrownBy(() -> mapper.selectKeywordPosition(keywordNode, 2))
                .isInstanceOf(EsignException.class)
                .extracting(error -> ((EsignException) error).errorCode())
                .isEqualTo("ESIGN_PROVIDER_REJECTED");
    }

    @Test
    void validatedEnumerationReturnsEmptyForValidZeroMatchShapesWhileFormalSelectionRejects() throws Exception {
        JsonNode noPositions = objectMapper.readTree("{\"positions\":[]}");
        JsonNode emptyCoordinates = objectMapper.readTree("""
                {"positions":[{"pageNum":1,"coordinates":[]}]}
                """);

        assertThat(mapper.enumerateKeywordPositions(noPositions)).isEmpty();
        assertThat(mapper.enumerateKeywordPositions(emptyCoordinates)).isEmpty();
        assertThatThrownBy(() -> mapper.selectKeywordPosition(noPositions, 1))
                .isInstanceOfSatisfying(EsignException.class,
                        error -> assertThat(error.errorCode()).isEqualTo("ESIGN_PROVIDER_REJECTED"));
    }

    @Test
    void validatedEnumerationSortsEveryMatchAndRejectsMalformedProviderShapes() throws Exception {
        JsonNode valid = objectMapper.readTree("""
                {"positions":[
                  {"pageNum":2,"coordinates":[{"positionX":50,"positionY":100}]},
                  {"pageNum":1,"coordinates":[
                    {"positionX":100.25,"positionY":200.5},
                    {"positionX":90,"positionY":300}
                  ]}
                ]}
                """);

        assertThat(mapper.enumerateKeywordPositions(valid)).containsExactly(
                new EsignbaoSignFieldPositionMapper.KeywordPosition(
                        1, new java.math.BigDecimal("90"), new java.math.BigDecimal("300")),
                new EsignbaoSignFieldPositionMapper.KeywordPosition(
                        1, new java.math.BigDecimal("100.25"), new java.math.BigDecimal("200.5")),
                new EsignbaoSignFieldPositionMapper.KeywordPosition(
                        2, new java.math.BigDecimal("50"), new java.math.BigDecimal("100"))
        );

        for (String malformed : List.of(
                "{}",
                "{\"positions\":{}}",
                "{\"positions\":[{\"pageNum\":0,\"coordinates\":[]}]}",
                "{\"positions\":[{\"pageNum\":1}]}",
                "{\"positions\":[{\"pageNum\":1,\"coordinates\":{}}]}",
                "{\"positions\":[{\"pageNum\":1,\"coordinates\":[{\"positionX\":10}]}]}"
        )) {
            JsonNode node = objectMapper.readTree(malformed);
            assertThatThrownBy(() -> mapper.enumerateKeywordPositions(node))
                    .as(malformed)
                    .isInstanceOfSatisfying(EsignException.class,
                            error -> assertThat(error.errorCode()).isEqualTo("ESIGN_PROVIDER_REJECTED"));
        }
    }

    @Test
    void rejectsProviderAndConfiguredDecimalsOutsideBoundedPolicy() throws Exception {
        for (String value : List.of("1e129", "1e-129", "1".repeat(129))) {
            JsonNode node = objectMapper.readTree("""
                    {"positions":[{"pageNum":1,"coordinates":[
                      {"positionX":%s,"positionY":20}
                    ]}]}
                    """.formatted(value));

            assertProviderRejected(() -> mapper.enumerateKeywordPositions(node));
        }

        EsignSignField configured = EsignSignField.create(
                21L, 10L, 1L, 20L, 11L, "signature", EsignSignAction.PERSON_SIGNATURE,
                EsignSignFieldPositionType.COORDINATE, 1,
                "0".repeat(256) + "1", "0", "1", "1",
                null, null, null, null, Instant.EPOCH
        );
        assertProviderRejected(() -> mapper.mapCoordinate(configured));
    }

    @Test
    void rejectsKeywordOffsetArithmeticResultOutsideBoundedPolicy() throws Exception {
        JsonNode keywordNode = objectMapper.readTree("""
                {"positions":[{"pageNum":1,"coordinates":[
                  {"positionX":1e128,"positionY":20}
                ]}]}
                """);
        EsignSignField field = EsignSignField.create(
                22L, 10L, 1L, 20L, 12L, "seal", EsignSignAction.ORG_SEAL,
                EsignSignFieldPositionType.KEYWORD, null, null, null, "1", "1", "Company Seal",
                "0.1", "0", 1, Instant.EPOCH
        );

        assertProviderRejected(() -> mapper.mapKeyword(field, keywordNode));
    }

    private static void assertProviderRejected(org.assertj.core.api.ThrowableAssert.ThrowingCallable callable) {
        assertThatThrownBy(callable)
                .isInstanceOfSatisfying(EsignException.class,
                        error -> assertThat(error.errorCode()).isEqualTo("ESIGN_PROVIDER_REJECTED"));
    }
}
