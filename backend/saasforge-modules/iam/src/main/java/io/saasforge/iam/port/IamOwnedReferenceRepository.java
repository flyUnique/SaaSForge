package io.saasforge.iam.port;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.NativeMetadataOwner;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Bounded native identity lookup; tenant membership and enabled App are mandatory, never inferred from an entry tenant. */
public interface IamOwnedReferenceRepository {
    enum Kind { USER, ROLE, ORGANIZATION }
    record Query(NativeMetadataOwner owner, Kind kind, int offset, int limit, String search) {
        public Query {
            Objects.requireNonNull(owner); Objects.requireNonNull(kind); Objects.requireNonNull(search);
            if (!owner.scope().equals(MetadataScope.TENANT) || offset < 0 || limit < 1 || limit > 100 || search.length() > 256)
                throw new IllegalArgumentException("IAM_OWNED_REFERENCE_QUERY_INVALID");
        }
    }
    record Reference(Long id, String code, String label, Instant modifiedAt, Instant membershipModifiedAt, long appRevision) {
        public Reference {
            if (id == null || id <= 0 || code == null || code.isBlank() || label == null || label.isBlank() || appRevision < 0)
                throw new IllegalArgumentException("IAM_OWNED_REFERENCE_INVALID");
            Objects.requireNonNull(modifiedAt); Objects.requireNonNull(membershipModifiedAt);
        }
    }
    record Page(List<Reference> items, Integer nextOffset) { public Page { items = List.copyOf(items); } }
    Page page(Query query);
    Optional<Reference> find(NativeMetadataOwner owner, Kind kind, Long id);
}
