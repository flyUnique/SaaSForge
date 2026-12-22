package io.saasforge.bi.application.release;

import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.application.common.BiDependencySelection;
import io.saasforge.bi.application.common.BiPublicationDependencySelection;
import io.saasforge.bi.domain.version.BiVersionStatus;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.Supplier;

final class BiInstallationSupport {
    private BiInstallationSupport() { }

    static void require(SecurityContext context,String... permissions) {
        Objects.requireNonNull(context,"context");
        if (context.appId()==null || context.appId()<=0 || context.tenantId()==null || context.tenantId()<=0
                || context.actor().actorType()!=PrincipalType.SYS_USER || context.actor().actorId()==null || context.actor().actorId()<=0)
            throw failure("FORBIDDEN");
        for (String permission:permissions) if (!context.hasPermission(permission)) throw failure("FORBIDDEN");
    }

    static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive() || !TransactionSynchronizationManager.isSynchronizationActive())
            throw failure("TRANSACTION_REQUIRED");
    }

    static void requireValid(BiValidationResult validation) {
        if (!validation.valid()) throw failure("VALIDATION_FAILED:"+validation.issues().getFirst().code());
    }

    static BiPublicationDependencySelection publicationSelection(BiDependencySelection selection,
            BiPublicationDisposition disposition, boolean desiredEnabled, boolean preservedEnabled) {
        Objects.requireNonNull(disposition, "disposition");
        return new BiPublicationDependencySelection(selection,
                desiredEnabled || disposition == BiPublicationDisposition.PINNED && preservedEnabled);
    }

    static <V> V requireNamedVersion(Long id, Supplier<Optional<V>> exactVersion, Predicate<V> matches) {
        if (id == null || id <= 0) throw failure("REUSE_VERSION_INVALID");
        return exactVersion.get().filter(matches).orElseThrow(() -> failure("REUSE_VERSION_INVALID"));
    }

    static boolean publishedContentMatches(BiVersionStatus status, String digest, String actualDigest, String desiredDigest) {
        return (status == BiVersionStatus.PUBLISHED || status == BiVersionStatus.ARCHIVED)
                && digest.equals(actualDigest) && digest.equals(desiredDigest);
    }

    static IllegalStateException failure(String code) { return new IllegalStateException("BI_INSTALLATION_"+code); }
}
