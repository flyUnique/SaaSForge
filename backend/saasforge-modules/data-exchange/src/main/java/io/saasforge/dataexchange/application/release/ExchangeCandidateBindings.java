package io.saasforge.dataexchange.application.release;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.metadata.installation.NativeMetadataOwner;

import java.util.Objects;

/** Complete frozen target facts. Their digest is derived here, never accepted as a substitute for the facts. */
public record ExchangeCandidateBindings(ExchangeCandidateRef ref, boolean enabledIntent, DataSourceTarget dataSource,
                                        QueryTarget query, Workbook workbook, Handler handler) {
    public ExchangeCandidateBindings {
        Objects.requireNonNull(ref, "ref");
        switch (ref.type()) {
            case DATA_SOURCE -> {
                if (dataSource == null || query != null || workbook != null || handler != null)
                    throw invalidType();
                if (!ref.equals(dataSource.candidate())) throw new IllegalArgumentException("EXCHANGE_INSTALLATION_BINDING_PLAN_INVALID");
            }
            case QUERY -> {
                if (dataSource == null || query != null || workbook != null || handler != null) throw invalidType();
            }
            case TEMPLATE -> {
                if (dataSource != null) throw invalidType();
            }
        }
        if (dataSource != null) requireDependency(ref, dataSource.owner(), dataSource.candidate());
        if (query != null) requireDependency(ref, query.owner(), query.candidate());
        if (workbook != null && (!ref.owner().appId().equals(workbook.appId())
                || !Objects.equals(ref.owner().tenantId() == null ? ref.operationTenantId() : ref.owner().tenantId(), workbook.tenantId())))
            throw new IllegalArgumentException("EXCHANGE_INSTALLATION_FILE_OWNER_INVALID");
    }

    public String digest() {
        return ExchangeContentDigest.sha256("exchange-installation-bindings-v1", refDigest(ref), enabledIntent,
                dataSource == null ? null : dataSource.digest(), query == null ? null : query.digest(),
                workbook == null ? null : workbook.digest(), handler == null ? null : handler.digest());
    }

    public record DataSourceTarget(NativeMetadataOwner owner,
            @JsonSerialize(using = ToStringSerializer.class) Long resourceId,
            @JsonSerialize(using = ToStringSerializer.class) Long versionId, String contentDigest,
            @JsonSerialize(using = ToStringSerializer.class) Long configurationRevisionId,
            String configurationIdentityDigest, String connectionSnapshotDigest, boolean currentReference,
            ExchangeCandidateRef candidate) {
        public DataSourceTarget {
            requireTarget(owner, resourceId, versionId, contentDigest, candidate, ExchangeResourceType.DATA_SOURCE);
            ExchangeCandidateRef.positive(configurationRevisionId, "configurationRevisionId");
            sha(configurationIdentityDigest); sha(connectionSnapshotDigest);
        }
        public String digest() {
            return ExchangeContentDigest.sha256(owner.scope(), owner.appId(), owner.tenantId(), resourceId, versionId,
                    contentDigest, configurationRevisionId, configurationIdentityDigest, connectionSnapshotDigest,
                    currentReference, candidate == null ? null : refDigest(candidate));
        }
    }

    public record QueryTarget(NativeMetadataOwner owner,
            @JsonSerialize(using = ToStringSerializer.class) Long resourceId,
            @JsonSerialize(using = ToStringSerializer.class) Long versionId,
            String contentDigest, String bindingDigest, ExchangeCandidateRef candidate) {
        public QueryTarget {
            requireTarget(owner, resourceId, versionId, contentDigest, candidate, ExchangeResourceType.QUERY);
            sha(bindingDigest);
        }
        public String digest() {
            return ExchangeContentDigest.sha256(owner.scope(), owner.appId(), owner.tenantId(), resourceId, versionId,
                    contentDigest, bindingDigest, candidate == null ? null : refDigest(candidate));
        }
    }

    public record Workbook(@JsonSerialize(using = ToStringSerializer.class) Long appId,
            @JsonSerialize(using = ToStringSerializer.class) Long tenantId, String fileCode, String checksumSha256,
            long sizeBytes, String contentType) {
        public Workbook {
            ExchangeCandidateRef.positive(appId, "appId"); ExchangeCandidateRef.positive(tenantId, "tenantId");
            text(fileCode, 320, "fileCode"); sha(checksumSha256); text(contentType, 160, "contentType");
            if (sizeBytes < 0) throw new IllegalArgumentException("EXCHANGE_INSTALLATION_FILE_SIZE_INVALID");
        }
        public String digest() { return ExchangeContentDigest.sha256(appId, tenantId, fileCode, checksumSha256, sizeBytes, contentType); }
    }

    public record Handler(String code, String contractDigest) {
        public Handler { text(code, 160, "handlerCode"); sha(contractDigest); }
        public String digest() { return ExchangeContentDigest.sha256(code, contractDigest); }
    }

    private static void requireTarget(NativeMetadataOwner owner, Long resourceId, Long versionId, String digest,
                                      ExchangeCandidateRef candidate, ExchangeResourceType type) {
        Objects.requireNonNull(owner, "owner");
        if (owner.scope().equals(MetadataScope.GLOBAL)) throw new IllegalArgumentException("EXCHANGE_INSTALLATION_BINDING_OWNER_INVALID");
        ExchangeCandidateRef.positive(resourceId, "resourceId"); ExchangeCandidateRef.positive(versionId, "versionId"); sha(digest);
        if (candidate != null && (candidate.type() != type || !owner.equals(candidate.owner())
                || !resourceId.equals(candidate.resourceId()) || !versionId.equals(candidate.versionId())))
            throw new IllegalArgumentException("EXCHANGE_INSTALLATION_BINDING_PLAN_INVALID");
    }

    private static void requireDependency(ExchangeCandidateRef consumer, NativeMetadataOwner owner, ExchangeCandidateRef candidate) {
        if (!consumer.owner().appId().equals(owner.appId())
                || owner.scope().equals(MetadataScope.TENANT) && !Objects.equals(consumer.owner().tenantId(), owner.tenantId()))
            throw new IllegalArgumentException("EXCHANGE_INSTALLATION_BINDING_OWNER_INVALID");
        if (candidate != null && (!consumer.preparation().installationId().equals(candidate.preparation().installationId())
                || consumer.preparation().planRevision() != candidate.preparation().planRevision()
                || !consumer.operationTenantId().equals(candidate.operationTenantId())))
            throw new IllegalArgumentException("EXCHANGE_INSTALLATION_BINDING_PLAN_INVALID");
    }

    private static String refDigest(ExchangeCandidateRef ref) {
        return ExchangeContentDigest.sha256(ref.owner().scope(), ref.owner().appId(), ref.owner().tenantId(), ref.type(),
                ref.resourceId(), ref.versionId(), ref.preparation().installationId(), ref.preparation().planRevision(),
                ref.preparation().materialDigest(), ref.operationTenantId(), ref.stepKey());
    }

    private static void sha(String value) { ExchangeContentDigest.requireLowercaseSha256(value, "binding fact digest"); }
    private static void text(String value, int max, String name) {
        if (value == null || value.isBlank() || !value.equals(value.trim()) || value.length() > max)
            throw new IllegalArgumentException(name + " must be bounded and trimmed");
    }
    private static IllegalArgumentException invalidType() { return new IllegalArgumentException("EXCHANGE_INSTALLATION_BINDING_TYPE_INVALID"); }
}
