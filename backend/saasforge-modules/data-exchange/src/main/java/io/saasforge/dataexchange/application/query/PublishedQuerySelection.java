package io.saasforge.dataexchange.application.query;

import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.metadata.MetadataScope;

/** Authorized current publication facts for selectors; contains no SQL or connection configuration. */
public record PublishedQuerySelection(
        Long queryId,
        Long versionId,
        MetadataScope metadataScope,
        QueryDataScope dataScope
) {
}
