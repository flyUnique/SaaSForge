package io.saasforge.credential.port;

import io.saasforge.credential.core.model.CredentialAction;
import io.saasforge.credential.core.model.CredentialPage;
import io.saasforge.credential.core.model.CredentialQuery;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialSecret;
import io.saasforge.credential.core.model.CredentialVersion;

import java.util.List;
import java.util.Optional;

/** Every ordinary read/write is explicitly scoped; immutable versions and actions belong to this aggregate. */
public interface CredentialRepository {
    Optional<CredentialRecord> find(CredentialScope scope, Long id);
    Optional<CredentialRecord> findForUpdate(CredentialScope scope, Long id);
    Optional<CredentialRecord> findByCode(CredentialScope scope, String code);
    CredentialPage page(CredentialQuery query);
    void insert(CredentialRecord record, CredentialVersion version, CredentialSecret secret, CredentialAction action);
    boolean rotate(CredentialRecord record, long expectedVersion, CredentialVersion version, CredentialSecret secret,
            CredentialAction action);
    boolean update(CredentialRecord record, long expectedVersion, CredentialAction action);
    Optional<CredentialVersion> version(CredentialScope scope, Long id, long materialVersion);
    List<CredentialVersion> versions(CredentialScope scope, Long id);
    Optional<CredentialSecret> secret(CredentialScope scope, Long id, long materialVersion);
    List<CredentialAction> actions(CredentialScope scope, Long id);
}
