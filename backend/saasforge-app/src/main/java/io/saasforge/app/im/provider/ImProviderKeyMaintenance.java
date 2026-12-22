package io.saasforge.app.im.provider;

import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.credential.core.model.CredentialPurpose;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.port.CredentialCipherPort;
import io.saasforge.im.core.ImScope;
import io.saasforge.security.crypto.EncryptedCredential;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionOperations;

import java.util.Arrays;

/** Rewraps provider envelopes under the active deployment key without changing their business generations. */
final class ImProviderKeyMaintenance {
    private static final Logger LOG = LoggerFactory.getLogger(ImProviderKeyMaintenance.class);
    private static final int BATCH_SIZE = 32;
    private static final EnvelopeKind REPLY_ADDRESS = new EnvelopeKind(ImProviderStore.ADDRESS, """
            select input_message_id,1,address_ciphertext,address_nonce,address_key_version
            from im_provider_reply_address
            where tenant_id=? and source_app_id=? and address_key_version<>?
            order by input_message_id limit ? for update skip locked
            """, """
            update im_provider_reply_address set address_ciphertext=?,address_nonce=?,address_key_version=?
            where tenant_id=? and source_app_id=? and input_message_id=? and address_key_version=?
            """);

    private final JdbcTemplate jdbc;
    private final CredentialCipherPort cipher;
    private final ImApplicationPolicy policy;
    private final TransactionOperations transactions;

    ImProviderKeyMaintenance(JdbcTemplate jdbc, CredentialCipherPort cipher, ImApplicationPolicy policy,
            TransactionOperations transactions) {
        this.jdbc = jdbc;
        this.cipher = cipher;
        this.policy = policy;
        this.transactions = transactions;
    }

    @Scheduled(initialDelay = 30000, fixedDelay = 30000)
    void rewrapReplyAddresses() {
        var scopes = jdbc.query("""
                select distinct tenant_id,source_app_id from im_provider_reply_address order by tenant_id,source_app_id
                """, (row, index) -> new ImScope(row.getLong(1), row.getLong(2)))
                .stream().filter(policy::isActiveScope).toList();
        if (scopes.isEmpty()) {
            return;
        }
        String activeKey = cipher.activeKeyVersion();
        for (ImScope scope : scopes) {
            try {
                transactions.executeWithoutResult(tx -> rewrapBatch(scope, REPLY_ADDRESS, activeKey));
            } catch (RuntimeException failure) {
                LOG.warn("IM provider reply address rewrap failed for app {} tenant {} ({})",
                        scope.sourceAppId(), scope.tenantId(), failure.getClass().getSimpleName());
            }
        }
    }

    private void rewrapBatch(ImScope scope, EnvelopeKind kind, String activeKey) {
        var ownerScope = new CredentialScope(scope.sourceAppId(), scope.tenantId());
        var rows = jdbc.query(kind.lockRows(), (row, index) -> new EnvelopeRow(row.getLong(1), row.getLong(2),
                new EncryptedCredential(row.getString(3), row.getString(4), row.getString(5))),
                scope.tenantId(), scope.sourceAppId(), activeKey, BATCH_SIZE);
        for (EnvelopeRow row : rows) {
            var next = rewrap(ownerScope, kind.material(), row);
            if (!activeKey.equals(next.keyVersion()) || jdbc.update(kind.updateRow(), next.ciphertext(), next.nonce(),
                    next.keyVersion(), scope.tenantId(), scope.sourceAppId(), row.ownerId(),
                    row.ciphertext().keyVersion()) != 1) {
                throw new IllegalStateException("IM_PROVIDER_KEY_REWRAP_CHANGED");
            }
        }
    }

    private EncryptedCredential rewrap(CredentialScope scope, String material, EnvelopeRow row) {
        byte[] plaintext = cipher.decrypt(scope, row.ownerId(), row.generation(), material, CredentialPurpose.LONG_TERM,
                row.ciphertext());
        try {
            return cipher.encrypt(scope, row.ownerId(), row.generation(), material, CredentialPurpose.LONG_TERM, plaintext);
        } finally {
            Arrays.fill(plaintext, (byte) 0);
        }
    }

    private record EnvelopeKind(String material, String lockRows, String updateRow) { }
    private record EnvelopeRow(Long ownerId, long generation, EncryptedCredential ciphertext) {
        @Override public String toString() { return "ImProviderEnvelopeRow[REDACTED]"; }
    }
}
