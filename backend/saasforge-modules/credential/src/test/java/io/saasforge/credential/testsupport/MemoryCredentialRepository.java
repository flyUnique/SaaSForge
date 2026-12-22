package io.saasforge.credential.testsupport;

import io.saasforge.credential.core.model.CredentialAction;
import io.saasforge.credential.core.model.CredentialPage;
import io.saasforge.credential.core.model.CredentialQuery;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialSecret;
import io.saasforge.credential.core.model.CredentialVersion;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/** Test double for aggregate behavior; actual isolation, constraints and transactions are tested against PostgreSQL. */
public final class MemoryCredentialRepository implements CredentialRepository {
    private record Key(CredentialScope scope, Long id) {
    }
    private final Map<Key, CredentialRecord> records = new LinkedHashMap<>();
    private final List<CredentialVersion> versions = new ArrayList<>();
    private final List<CredentialSecret> secrets = new ArrayList<>();
    private final List<CredentialAction> actions = new ArrayList<>();

    public static CredentialUnitOfWork directTransactions() {
        return new CredentialUnitOfWork() {
            @Override public <T> T required(Supplier<T> operation) { return operation.get(); }
            @Override public <T> T nested(Supplier<T> operation) { return operation.get(); }
            @Override public void requireNoTransaction() { }
        };
    }

    @Override public Optional<CredentialRecord> find(CredentialScope scope, Long id) {
        return Optional.ofNullable(records.get(new Key(scope, id)));
    }
    @Override public Optional<CredentialRecord> findForUpdate(CredentialScope scope, Long id) { return find(scope, id); }
    @Override public Optional<CredentialRecord> findByCode(CredentialScope scope, String code) {
        return records.values().stream().filter(r -> r.scope().equals(scope) && r.code().equals(code)).findFirst();
    }
    @Override public CredentialPage page(CredentialQuery query) {
        var rows = records.values().stream().filter(r -> r.scope().equals(query.scope()))
                .filter(r -> query.kind() == null || r.kind() == query.kind())
                .filter(r -> query.status() == null || r.status() == query.status())
                .filter(r -> query.keyword() == null || r.code().contains(query.keyword()) || r.name().contains(query.keyword()))
                .toList();
        return new CredentialPage(rows.stream().skip((long) (query.pageNo() - 1) * query.pageSize())
                .limit(query.pageSize()).toList(), rows.size(), query.pageNo(), query.pageSize());
    }
    @Override public void insert(CredentialRecord record, CredentialVersion version, CredentialSecret secret,
            CredentialAction action) {
        records.put(new Key(record.scope(), record.id()), record);
        versions.add(version); secrets.add(secret); actions.add(action);
    }
    @Override public boolean rotate(CredentialRecord record, long expectedVersion, CredentialVersion version,
            CredentialSecret secret, CredentialAction action) {
        if (!update(record, expectedVersion, action)) return false;
        versions.add(version); secrets.add(secret); return true;
    }
    @Override public boolean update(CredentialRecord record, long expectedVersion, CredentialAction action) {
        var key = new Key(record.scope(), record.id());
        if (!records.containsKey(key) || records.get(key).versionNo() != expectedVersion) return false;
        records.put(key, record); actions.add(action); return true;
    }
    @Override public Optional<CredentialVersion> version(CredentialScope scope, Long id, long materialVersion) {
        return versions.stream().filter(value -> value.scope().equals(scope) && value.credentialId().equals(id) && value.materialVersion() == materialVersion).findFirst();
    }
    @Override public List<CredentialVersion> versions(CredentialScope scope, Long id) {
        return versions.stream().filter(v -> v.scope().equals(scope) && v.credentialId().equals(id)).toList();
    }
    @Override public Optional<CredentialSecret> secret(CredentialScope scope, Long id, long version) {
        return secrets.stream().filter(s -> s.scope().equals(scope) && s.credentialId().equals(id)
                && s.materialVersion() == version).findFirst();
    }
    @Override public List<CredentialAction> actions(CredentialScope scope, Long id) {
        return actions.stream().filter(a -> a.scope().equals(scope) && a.credentialId().equals(id)).toList();
    }
}
