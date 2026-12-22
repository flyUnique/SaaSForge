package io.saasforge.esign.adapter.persistence.mybatis;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.esign.domain.EsignFlow;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignSignAction;
import io.saasforge.esign.domain.EsignSignField;
import io.saasforge.esign.domain.EsignSignFieldPositionType;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.esign.domain.EsignSigner;
import io.saasforge.esign.domain.EsignSignerType;
import io.saasforge.esign.domain.EsignSubjectRef;
import io.saasforge.esign.domain.EsignSubjectRefType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class EsignEntityConverterTest {

    private final EsignEntityConverter converter = new EsignEntityConverter(new tools.jackson.databind.json.JsonMapper());

    @Test
    void convertsFlowSignModeAndCallbackPayloadRoundTrip() {
        Instant now = Instant.parse("2026-07-27T10:00:00Z");
        EsignFlow flow = EsignFlow.create(
                100L, "ES202607270001", 1L, 1L, EsignProvider.ESIGNBAO, "order", "123",
                "F_SOURCE", EsignSignMode.SEQUENTIAL, now.plusSeconds(3600), "idem-1", now
        );

        EsignFlowEntity entity = converter.toEntity(flow);
        EsignFlow converted = converter.toDomain(entity);

        assertThat(converted.signMode()).isEqualTo(EsignSignMode.SEQUENTIAL);
        assertThat(converted.lastCallbackPayload()).isEmpty();
    }

    @Test
    void convertsSignerWithoutLeakingMobileInToString() {
        Instant now = Instant.parse("2026-07-30T10:00:00Z");
        EsignSigner signer = EsignSigner.create(
                11L, 10L, 1L, 1L, "customer_1001", EsignSignerType.PERSON, "CUSTOMER",
                "张三", "13800000000", null, null, null, null, null, null,
                "customer", "1001", 1, true,
                new EsignSubjectRef(EsignSubjectRefType.CONTRACT_SIGNER_PROFILE, "1201"), null, null,
                "account-1201", null, null, now
        );

        EsignSignerEntity entity = EsignEntityConverter.toSignerEntity(signer);
        EsignSigner converted = EsignEntityConverter.toSigner(entity);

        assertThat(converted.signerKey()).isEqualTo("customer_1001");
        assertThat(converted.mobile()).isEqualTo("13800000000");
        assertThat(converted.accountSubjectRef())
                .isEqualTo(new EsignSubjectRef(EsignSubjectRefType.CONTRACT_SIGNER_PROFILE, "1201"));
        assertThat(converted.providerAccountId()).isEqualTo("account-1201");
        assertThat(converted.toString()).contains("mobile=<redacted>");
    }

    @Test
    void convertsKeywordSignFieldDecimalsAsStrings() {
        Instant now = Instant.parse("2026-07-30T10:00:00Z");
        EsignSignField field = EsignSignField.create(
                21L, 10L, 1L, 1L, 11L, "company_seal", EsignSignAction.ORG_SEAL,
                EsignSignFieldPositionType.KEYWORD, null, null, null, "120.0000", "120.0000",
                "For and on behalf of", "20.0000", "0.0000", 2, now
        );

        EsignSignFieldEntity entity = EsignEntityConverter.toSignFieldEntity(field);
        EsignSignField converted = EsignEntityConverter.toSignField(entity);

        assertThat(converted.keyword()).isEqualTo("For and on behalf of");
        assertThat(converted.keywordOffsetX()).isEqualTo("20.0000");
        assertThat(converted.keywordOccurrence()).isEqualTo(2);
        assertThat(entity.getKeywordOccurrence()).isEqualTo(2);

        entity.setKeywordOccurrence(null);
        assertThat(EsignEntityConverter.toSignField(entity).keywordOccurrence()).isEqualTo(1);
    }

    @Test
    void convertsCoordinateSignFieldWithNullKeywordOccurrence() {
        Instant now = Instant.parse("2026-07-30T10:00:00Z");
        EsignSignField field = EsignSignField.create(
                22L, 10L, 1L, 1L, 11L, "customer_signature", EsignSignAction.PERSON_SIGNATURE,
                EsignSignFieldPositionType.COORDINATE, 1, "10.0000", "20.0000", "100.0000", "40.0000",
                null, null, null, null, now
        );

        EsignSignFieldEntity entity = EsignEntityConverter.toSignFieldEntity(field);
        EsignSignField converted = EsignEntityConverter.toSignField(entity);

        assertThat(entity.getKeywordOccurrence()).isNull();
        assertThat(converted.keywordOccurrence()).isNull();
    }
}
