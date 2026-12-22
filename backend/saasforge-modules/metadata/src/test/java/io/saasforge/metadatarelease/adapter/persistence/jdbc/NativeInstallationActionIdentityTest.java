package io.saasforge.metadatarelease.adapter.persistence.jdbc;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Isolated journal persistence identity contract; this does not qualify a Document candidate or runtime. */
class NativeInstallationActionIdentityTest {
    @Test void returnsTheExactIdentitySentToPersistenceOnlyAfterOneRowWasInserted() {
        var jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        var journal = new JdbcNativeInstallationJournal(jdbc, Clock.systemUTC());
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            long id = journal.append(context(), fact());
            var arguments = ArgumentCaptor.forClass(Object[].class);
            verify(jdbc).update(anyString(), arguments.capture());
            assertThat(id).isPositive().isEqualTo(arguments.getValue()[0]);
            assertThat(arguments.getValue()[9]).isEqualTo(7701L);
        } finally { TransactionSynchronizationManager.clear(); }
    }

    @Test void anUnacknowledgedInsertCannotYieldAnActionIdentity() {
        var journal = new JdbcNativeInstallationJournal(mock(JdbcTemplate.class), Clock.systemUTC());
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try { assertThatThrownBy(() -> journal.append(context(), fact())).isInstanceOf(RuntimeException.class); }
        finally { TransactionSynchronizationManager.clear(); }
    }

    private static NativeInstallationJournal.Fact fact() {
        return new NativeInstallationJournal.Fact(new NativeInstallationJournal.Key("DOCUMENT_TEMPLATE", new NativeMetadataOwner(MetadataScope.APP, 1L, null), "sample;v1"),
                new NativeInstallationReference(11L, 1L, "a".repeat(64)), 7701L, NativeInstallationJournal.Action.PREPARE, "{}", "{}", "b".repeat(64));
    }

    private static SecurityContext context() {
        return new SecurityContext(new TenantContext(1L, "test", "ADMIN", "Test", 1L), new AppContext(1L, "app", "App", 1L),
                new SecurityActor(PrincipalType.SYS_USER, 1001L, "Test", "INTERNAL"), Set.of("SUPER_ADMIN"), Set.of(), List.of(), "journal-identity")
                .withSessionId(77L);
    }
}
