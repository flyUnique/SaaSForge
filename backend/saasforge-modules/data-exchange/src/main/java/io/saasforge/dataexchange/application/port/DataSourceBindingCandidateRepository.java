package io.saasforge.dataexchange.application.port;

import java.util.List;

/** Safe references to captured target configurations, without credentials or endpoints. */
public interface DataSourceBindingCandidateRepository {
    /** Resource ownership and the original caller's grant tenant are distinct; no management bypass is accepted. */
    List<Candidate> page(io.saasforge.metadata.installation.NativeMetadataOwner resourceOwner,
            Long authorizationTenantId, int offset, int limit, String search);

    record Candidate(Long configRevisionId, Long dataSourceVersionId, String dataSourceCode) {
        public Candidate {
            if (configRevisionId == null || configRevisionId <= 0 || dataSourceVersionId == null || dataSourceVersionId <= 0)
                throw new IllegalArgumentException("candidate IDs must be positive");
            if (dataSourceCode == null || dataSourceCode.isBlank()) throw new IllegalArgumentException("dataSourceCode must not be blank");
        }
    }
}
