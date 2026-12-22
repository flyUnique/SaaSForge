package io.saasforge.app.credential.httpprovider;

import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.upgrade.CredentialUpgradeLock;
import io.saasforge.credential.core.model.CredentialMaterial.CloudVendor;
import io.saasforge.ocr.adapter.provider.ProviderException;
import io.saasforge.ocr.port.OcrLegacyDispatchGate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;

@Component
final class LegacyOcrDispatchAuthority implements OcrLegacyDispatchGate {
    private static final Logger LOG = LoggerFactory.getLogger(LegacyOcrDispatchAuthority.class);

    private final DataSource source;

    LegacyOcrDispatchAuthority(DataSource source) {
        this.source = source;
    }

    @Override public Lease acquire(CloudVendor vendor) {
        var checkpoint = switch (vendor) {
            case ALIYUN -> new Checkpoint(NativeOcrProviderRegistration.TYPE, NativeOcrProviderRegistration.STAGE,
                    NativeOcrProviderRegistration.LEGACY_ALIYUN_ID);
            case TENCENT -> new Checkpoint(NativeOcrProviderRegistration.TYPE, NativeOcrProviderRegistration.STAGE,
                    NativeOcrProviderRegistration.LEGACY_TENCENT_ID);
            case VOLCENGINE -> new Checkpoint(NativeOcrProviderRegistration.SIGNED_BATCH, NativeOcrProviderRegistration.SIGNED_STAGE,
                    NativeOcrProviderRegistration.LEGACY_VOLCENGINE_ID);
            case HUAWEI -> new Checkpoint(NativeOcrProviderRegistration.SIGNED_BATCH, NativeOcrProviderRegistration.SIGNED_STAGE,
                    NativeOcrProviderRegistration.LEGACY_HUAWEI_ID);
        };
        try {
            var lease = CredentialUpgradeLock.shared(source, connection -> {
                if (CredentialAdoptionReadiness.statusOnConnection(connection, checkpoint.batch(), checkpoint.stage())
                        != CredentialAdoptionReadiness.Status.CUTOVER) return;
                var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                // The original import receipt survives management changes to the active registration and binding.
                if (Boolean.TRUE.equals(jdbc.queryForObject("""
                        select exists(select 1 from credential_adoption_batch b join credential_import_entry e
                            on e.adoption_attempt_id=b.id and e.adoption_batch_code=b.batch_code and e.manifest_sha256=b.manifest_sha256
                            where b.batch_code=? and b.stage_version=? and b.execution_scope='PLATFORM'
                                and b.superseded_by_attempt_id is null and b.state='CUTOVER'
                                and e.source_owner_scope='GLOBAL' and e.source_origin='DEPLOYMENT_VARIABLE'
                                and e.source_id=? and e.target_consumer_type=? and e.target_consumer_id=? and e.status='VERIFIED')
                        """, Boolean.class, checkpoint.batch(), checkpoint.stage(), checkpoint.providerId(),
                        NativeOcrProviderRegistration.TYPE, checkpoint.providerId()))) {
                    throw new ProviderException("OCR_LEGACY_CREDENTIAL_CUTOVER", "Legacy OCR credential has been replaced", false, true);
                }
            }, LegacyOcrDispatchAuthority::unavailable,
                    () -> LOG.warn("legacyOcrDispatchLeaseReleaseFailed vendor={}", vendor));
            return lease::close;
        } catch (DataAccessException unavailable) {
            throw unavailable();
        }
    }

    private static ProviderException unavailable() {
        return new ProviderException("OCR_LEGACY_DISPATCH_UNAVAILABLE", "Legacy OCR dispatch authority is unavailable", true, true);
    }

    private record Checkpoint(String batch, String stage, long providerId) {}
}
