package io.saasforge.app.credential.storage;

import io.saasforge.common.crypto.Sha256Digests;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;

/** Shared predecessor snapshot format for offline staging and the controlled read gate. */
public final class StorageLegacySourceFingerprint {
    public static final String HOLD_FACTS_SQL = """
            (select jsonb_agg(to_jsonb(h) order by h.id)::text from data_retention_hold h
                where h.tenant_id=asset.tenant_id and h.target_code in ('file-internal-upload','file-object-deletion')
                    and (h.resource_id=asset.id or h.resource_id is null))
            """;

    private StorageLegacySourceFingerprint() { }

    /** The projection uses UTC JSON timestamps and binding and Hold rows ordered by primary key. */
    public static String digest(ResultSet row) throws SQLException {
        return Sha256Digests.framed("storage-predecessor-file-v1", row.getString("asset_fact"),
                bindings(row), holds(row));
    }

    static String relatedDigest(ResultSet row) throws SQLException {
        return Sha256Digests.framed("storage-predecessor-relations-v1", bindings(row), holds(row));
    }

    private static String bindings(ResultSet row) throws SQLException {
        return Objects.toString(row.getString("binding_facts"), "[]");
    }

    private static String holds(ResultSet row) throws SQLException {
        return Objects.toString(row.getString("hold_facts"), "[]");
    }
}
