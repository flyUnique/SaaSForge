package io.saasforge.app.credential.upgrade;

import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.fileparsing.port.toolflow.FileParseOcrTargetEquivalence;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Map;
import java.util.ServiceLoader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class SignedOcrProviderAdoptionTest {
    @Test
    void onlyManagedHuaweiAssemblesItsReadOnlyHistoricalLookup() {
        var context = new ApplicationContextRunner().withUserConfiguration(HistoricalHuaweiOcrConfiguration.class)
                .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
                .withBean(TransactionTemplate.class, () -> mock(TransactionTemplate.class));
        context.run(app -> assertThat(app).doesNotHaveBean(FileParseOcrTargetEquivalence.class));
        context.withPropertyValues("saasforge.ocr.huawei.managed-enabled=true")
                .run(app -> assertThat(app).hasSingleBean(FileParseOcrTargetEquivalence.class));
    }

    @Test
    void onlyInventoriesEffectiveSignedVendorMaterialForItsSeparateCheckpoint() {
        var factory = ServiceLoader.load(CredentialAdoptionSource.Factory.class).stream()
                .map(ServiceLoader.Provider::get)
                .filter(candidate -> candidate.batchCode().equals("OCR_SIGNED_PROVIDER"))
                .findFirst().orElseThrow();
        var signed = factory.create(new CredentialAdoptionEnvironment(Map.of(
                "OCR_ENABLED", "true",
                "OCR_ALIYUN_ACCESS_KEY_ID", "fixture-other-vendor",
                "OCR_VOLCENGINE_ACCESS_KEY_ID", "fixture-volc-id",
                "OCR_VOLCENGINE_SECRET_ACCESS_KEY", "fixture-volc-secret",
                "OCR_HUAWEI_ACCESS_KEY_ID", "fixture-huawei-id",
                "OCR_HUAWEI_SECRET_ACCESS_KEY", "fixture-huawei-secret",
                "OCR_HUAWEI_SESSION_TOKEN", "fixture-huawei-session-without-expiry",
                "SPRING_APPLICATION_JSON", """
                        {"saasforge":{"ocr":{"huawei":{"project-id":"configured-project","region":"cn-north-4"}}}}
                        """)));
        var inventory = signed.inventory(new JdbcTemplate());
        assertThat(inventory).hasSize(2);
        assertThat(inventory).anySatisfy(item -> {
            assertThat(item.authorization().binding().scheme()).isEqualTo(CredentialAuthenticationScheme.VOLCENGINE_ACCESS_KEY);
            assertThat(item.materialAvailable()).isTrue();
        }).anySatisfy(item -> {
            assertThat(item.authorization().binding().scheme()).isEqualTo(CredentialAuthenticationScheme.HUAWEI_ACCESS_KEY);
            assertThat(item.materialAvailable()).isFalse();
        });
        assertThat(inventory.toString()).doesNotContain("fixture-huawei-session-without-expiry", "fixture-volc-secret");
    }
}
