package io.saasforge.bi.application.port;

import io.saasforge.security.SecurityContext;

import java.util.List;

public interface BiDatasetQueryPort {
    void lockPublishedQuery(SecurityContext context, BiPublishedQuery expected);
    void lockSelectedQuery(SecurityContext context, BiPublishedQuery expected,
            io.saasforge.bi.application.common.BiDependencySelection selection);
    BiPublishedQuery resolveSelectedQuery(SecurityContext context, Long versionId,
            io.saasforge.bi.application.common.BiDependencySelection selection);


    List<BiPublishedQuery> listCatalog(SecurityContext context);

    BiPublishedQuery resolvePublishedQuery(SecurityContext context, Long versionId);

    BiDatasetExecutionStamp resolveExecutionStamp(SecurityContext context, Long queryVersionId);

    BiDatasetExecutionStamp resolveReleaseExecutionStamp(
            SecurityContext context,
            Long bindingId,
            Long queryVersionId,
            boolean validationOnly
    );

    BiPublishedQuery resolveInstalledQuery(
            SecurityContext context,
            io.saasforge.metadata.installation.NativeInstallationReference installation,
            Long queryVersionId,
            io.saasforge.metadata.installation.NativeExecutionFence fence
    );

    BiDatasetQueryResult execute(
            SecurityContext context,
            BiDatasetQueryRequest request,
            BiDatasetExecutionStamp expectedStamp
    );
}
