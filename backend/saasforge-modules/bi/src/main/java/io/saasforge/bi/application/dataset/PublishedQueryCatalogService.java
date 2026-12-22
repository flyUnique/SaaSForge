package io.saasforge.bi.application.dataset;

import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.port.BiDatasetQueryPort;
import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class PublishedQueryCatalogService {

    private static final int MAX_ITEMS = 200;

    private final BiDatasetQueryPort queryPort;
    private final BiDatasetSchemaContract schemaContract;

    public PublishedQueryCatalogService(
            BiDatasetQueryPort queryPort,
            BiDatasetSchemaContract schemaContract
    ) {
        this.queryPort = Objects.requireNonNull(queryPort, "queryPort");
        this.schemaContract = Objects.requireNonNull(schemaContract, "schemaContract");
    }

    public List<BiPublishedQuery> list(SecurityContext context) {
        requireTrustedContext(context);
        List<BiPublishedQuery> items;
        try {
            items = List.copyOf(Objects.requireNonNull(
                    queryPort.listCatalog(context), "catalog"));
        } catch (BiRuntimeException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw invalidCatalog();
        }
        if (items.size() > MAX_ITEMS) {
            throw invalidCatalog();
        }
        Set<Long> versionIds = new HashSet<>();
        Set<String> codes = new HashSet<>();
        for (BiPublishedQuery item : items) {
            if (item == null
                    || !versionIds.add(item.queryVersionId())
                    || !codes.add(item.queryCode())) {
                throw invalidCatalog();
            }
            try {
                schemaContract.validate(item);
            } catch (RuntimeException exception) {
                throw invalidCatalog();
            }
        }
        return items;
    }

    static void requireTrustedContext(SecurityContext context) {
        if (context == null
                || context.appId() == null || context.appId() <= 0
                || context.actor() == null
                || context.actor().actorType() != PrincipalType.SYS_USER
                || context.actor().actorId() == null
                || context.actor().actorId() <= 0) {
            throw new BiRuntimeException(
                    "BI_CONTEXT_INVALID", "Trusted BI context is required");
        }
    }

    private static BiRuntimeException invalidCatalog() {
        return new BiRuntimeException(
                "BI_QUERY_CATALOG_INVALID", "Published Query catalog is invalid");
    }
}
