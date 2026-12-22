package io.saasforge.app.credential.storage;

import org.springframework.jdbc.core.JdbcTemplate;

/** Imported candidates cannot become live bindings before the owning storage cutover commits. */
public final class StorageCredentialAdoptionGate {
    private final JdbcTemplate jdbc;

    public StorageCredentialAdoptionGate(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean staged(Long bindingId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from credential_import_entry i
                    where i.adoption_batch_code=? and i.target_binding_id=?
                        and not exists(select 1 from credential_adoption_batch b
                            where b.id=i.adoption_attempt_id and b.batch_code=i.adoption_batch_code
                                and b.execution_scope='PLATFORM' and b.superseded_by_attempt_id is null and b.state='CUTOVER'))
                """, Boolean.class, StorageCredentialPolicy.TYPE, bindingId));
    }
}
