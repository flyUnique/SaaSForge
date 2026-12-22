package io.saasforge.app.ocr;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import io.saasforge.ocr.adapter.persistence.mybatis.MybatisPlusOcrRecognitionRepository;
import io.saasforge.ocr.adapter.persistence.mybatis.OcrRecognitionMapper;
import io.saasforge.ocr.application.OcrUrlInput;
import io.saasforge.ocr.domain.OcrRecognition;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.domain.OcrUrlSourceSnapshot;
import io.saasforge.security.crypto.EncryptedCredential;
import org.apache.ibatis.session.LocalCacheScope;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.net.URI;
import java.time.Instant;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real PostgreSQL round trips for the current OCR input storage contract. */
@Testcontainers
class OcrUrlSourcePostgresTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    private static final Instant NOW = Instant.parse("2026-10-23T08:00:00Z");
    private static final OcrUrlInput PUBLIC_INPUT = new OcrUrlInput(URI.create("https://images.example.test/page.png"),
            "page.png", "image/png", 100, 200);
    private static JdbcTemplate jdbc;
    private static MybatisPlusOcrRecognitionRepository recognitions;

    @BeforeAll
    static void initializeWithFileRecognition() throws Exception {
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
        jdbc = new JdbcTemplate(source);
        jdbc.update("""
                insert into ocr_recognition
                    (id, tenant_id, source_app_id, file_code, recognition_type, provider_code,
                     idempotency_key, result_summary_payload, created_at, updated_at)
                values (9001, 11, 21, 'EXISTING-FILE', 'GENERAL_TEXT', 'custom-http',
                    'existing-file-key', '{"fieldCount":1}'::jsonb, now(), now())
                """);
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.setLocalCacheScope(LocalCacheScope.STATEMENT);
        configuration.addMapper(OcrRecognitionMapper.class);
        var interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new OptimisticLockerInnerInterceptor());
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(configuration);
        factory.setPlugins(interceptor);
        var sessions = new SqlSessionTemplate(factory.getObject());
        recognitions = new MybatisPlusOcrRecognitionRepository(sessions.getMapper(OcrRecognitionMapper.class));
    }

    @BeforeEach
    void clearNewRecognitions() {
        jdbc.update("delete from ocr_recognition where id <> 9001");
    }

    @Test
    void currentSchemaSupportsUrlSourcesAndReadsFileRecognition() {
        assertThat(jdbc.queryForList("""
                select column_name from information_schema.columns
                where table_schema = 'public' and table_name = 'ocr_recognition'
                """, String.class)).contains("source_type", "source_digest", "source_payload");
        var preserved = jdbc.queryForMap("""
                select file_code, provider_code, idempotency_key, source_type, source_digest,
                    source_payload, result_summary_payload->>'fieldCount' as field_count
                from ocr_recognition where id = 9001
                """);
        assertThat(preserved).containsEntry("file_code", "EXISTING-FILE")
                .containsEntry("provider_code", "custom-http")
                .containsEntry("idempotency_key", "existing-file-key")
                .containsEntry("source_type", "FILE")
                .containsEntry("source_digest", null)
                .containsEntry("source_payload", null)
                .containsEntry("field_count", "1");
        var fileRecognition = recognitions.findById(11L, 21L, 9001L).orElseThrow();
        assertThat(fileRecognition.sourceType()).isEqualTo("FILE");
        assertThat(fileRecognition.urlSource()).isNull();
        assertThat(fileRecognition.fileCode()).isEqualTo("EXISTING-FILE");
        assertThat(jdbc.queryForObject("select count(*) from pg_constraint where contype = 'f'", Integer.class))
                .isZero();
    }

    @Test
    void publicUrlRoundTripsAndSurvivesProviderFreezeJobLinkAndCompletion() {
        var source = publicSource();
        var accepted = recognition(9101, 11, 21, "url-public", null, source);
        recognitions.save(accepted);
        var restored = recognitions.findById(11L, 21L, 9101L).orElseThrow();
        assertThat(restored).isEqualTo(accepted);
        assertThat(restored.sourceType()).isEqualTo("URL");
        assertThat(restored.fileCode()).isNull();

        var linked = restored.withProviderCode("custom-http", NOW.plusSeconds(1))
                .withAsyncJobId(9201L, NOW.plusSeconds(2));
        recognitions.save(linked);
        var completed = recognitions.findByAsyncJobId(11L, 21L, 9201L).orElseThrow()
                .completed("custom-http", "{}", "{}", "provider-request", NOW.plusSeconds(3));
        recognitions.save(completed);
        var result = recognitions.findByIdempotencyKey(11L, 21L, "url-public").orElseThrow();
        assertThat(result.urlSource()).isEqualTo(source);
        assertThat(result.completedAt()).isEqualTo(NOW.plusSeconds(3));
        assertThat(result.providerCode()).isEqualTo("custom-http");
        assertThat(jdbc.queryForObject("select source_digest from ocr_recognition where id = 9101", String.class))
                .isEqualTo(PUBLIC_INPUT.digest());
    }

    @Test
    void encryptedUrlEnvelopeRoundTripsAsJsonbWithoutPlaintextUrl() {
        var credential = new EncryptedCredential("ZXhhbXBsZS1jaXBoZXJ0ZXh0LXRhZw==", "AAECAwQFBgcICQoL", "test-key-v1");
        var source = new OcrUrlSourceSnapshot(null, credential, "private.png", "image/png", null, null,
                "b".repeat(64));
        recognitions.save(recognition(9102, 11, 21, "url-encrypted", "custom-http", source));

        assertThat(recognitions.findById(11L, 21L, 9102L).orElseThrow().urlSource()).isEqualTo(source);
        assertThat(jdbc.queryForMap("""
                select jsonb_typeof(source_payload) as payload_type,
                    source_payload->>'url' as url,
                    source_payload->'credential'->>'keyVersion' as key_version
                from ocr_recognition where id = 9102
                """)).containsEntry("payload_type", "object").containsEntry("url", null)
                .containsEntry("key_version", "test-key-v1");
    }

    @Test
    void sameIdempotencyKeyRemainsIsolatedAcrossAppsAndTenants() {
        var appA = recognition(9111, 11, 21, "same-url-key", "custom-http", publicSource());
        var appB = recognition(9112, 11, 22, "same-url-key", "custom-http", publicSource());
        var tenantB = recognition(9113, 12, 21, "same-url-key", "custom-http", publicSource());
        recognitions.save(appA);
        recognitions.save(appB);
        recognitions.save(tenantB);

        assertThat(recognitions.findByIdempotencyKey(11L, 21L, "same-url-key")).contains(appA);
        assertThat(recognitions.findByIdempotencyKey(11L, 22L, "same-url-key")).contains(appB);
        assertThat(recognitions.findByIdempotencyKey(12L, 21L, "same-url-key")).contains(tenantB);
        assertThat(recognitions.findById(11L, 22L, appA.id())).isEmpty();
        assertThat(recognitions.findById(12L, 21L, appA.id())).isEmpty();

        recognitions.save(appA.withAsyncJobId(9211L, NOW.plusSeconds(1)));
        assertThat(recognitions.findById(11L, 22L, appB.id())).contains(appB);
        assertThat(recognitions.findById(12L, 21L, tenantB.id())).contains(tenantB);
        assertThat(recognitions.findByAsyncJobId(11L, 22L, 9211L)).isEmpty();
        assertThat(recognitions.findByAsyncJobId(12L, 21L, 9211L)).isEmpty();
    }

    @ParameterizedTest
    @MethodSource("invalidSourceMutations")
    void schemaRejectsIncompleteOrConflictingSourceIdentities(String mutation) {
        recognitions.save(recognition(9131, 11, 21, "invalid-source", "custom-http", publicSource()));
        assertThatThrownBy(() -> jdbc.update("update ocr_recognition set " + mutation + " where id = 9131"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(recognitions.findById(11L, 21L, 9131L).orElseThrow().urlSource()).isEqualTo(publicSource());
    }

    static Stream<String> invalidSourceMutations() {
        return Stream.of(
                "source_type = 'UNKNOWN'",
                "source_type = 'FILE'",
                "file_code = 'CONFLICTING-FILE'",
                "source_digest = null",
                "source_digest = 'invalid'",
                "source_digest = repeat('c', 64)",
                "source_payload = null",
                "source_payload = '[]'::jsonb",
                "source_payload = source_payload - 'url'",
                "source_payload = source_payload - 'filename'",
                "source_payload = jsonb_set(source_payload, '{contentType}', '\"application/pdf\"'::jsonb)",
                "source_payload = source_payload || '{\"credential\":{\"ciphertext\":\"a\",\"nonce\":\"b\",\"keyVersion\":\"c\"}}'::jsonb",
                "source_payload = source_payload - 'imageHeight'",
                "source_payload = jsonb_set(source_payload, '{imageWidth}', '0'::jsonb)");
    }

    @Test
    void domainRejectsMissingSourceAndFileUrlConflicts() {
        assertThatThrownBy(() -> recognition(9141, 11, 21, "missing", "custom-http", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OcrRecognition(9142L, 11L, 21L, null, "CONFLICTING-FILE",
                OcrRecognitionType.GENERAL_TEXT, "custom-http", "conflict", null, "{}", null, null,
                NOW, null, NOW, 0L, publicSource())).isInstanceOf(IllegalArgumentException.class);
    }

    private static OcrUrlSourceSnapshot publicSource() {
        return new OcrUrlSourceSnapshot(PUBLIC_INPUT.url().toString(), null, PUBLIC_INPUT.filename(),
                PUBLIC_INPUT.contentType(), PUBLIC_INPUT.imageWidth(), PUBLIC_INPUT.imageHeight(), PUBLIC_INPUT.digest());
    }

    private static OcrRecognition recognition(long id, long tenantId, long appId, String key, String provider,
            OcrUrlSourceSnapshot source) {
        return new OcrRecognition(id, tenantId, appId, null, null, OcrRecognitionType.GENERAL_TEXT, provider,
                key, null, "{}", null, null, NOW, null, NOW, 0L, source);
    }
}
