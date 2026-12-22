package io.saasforge.credential.core.service;

import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialValues;
import io.saasforge.credential.port.CredentialCipherPort;
import io.saasforge.credential.port.CredentialEnvelopeStore;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.error.ErrorType;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;

/** Internal maintenance contracts; app adapters must supply trusted scoped or explicit PLATFORM authority. */
public final class CredentialEnvelopeMaintenanceService {
    private final CredentialEnvelopeStore store;
    private final CredentialCipherPort cipher;
    private final CredentialUnitOfWork transactions;
    private final Clock clock;
    public CredentialEnvelopeMaintenanceService(CredentialEnvelopeStore store,CredentialCipherPort cipher,CredentialUnitOfWork transactions,Clock clock) {
        this.store=java.util.Objects.requireNonNull(store);this.cipher=java.util.Objects.requireNonNull(cipher);this.transactions=java.util.Objects.requireNonNull(transactions);this.clock=java.util.Objects.requireNonNull(clock);
    }
    public int rewrap(CredentialScope scope,Long credentialId,String executionReference) {
        source(executionReference);CredentialValues.id(credentialId);
        int changed=0;
        for(var entry:store.forCredential(scope,credentialId,cipher.activeKeyVersion())) {
            if(entry.encrypted().keyVersion().equals(cipher.activeKeyVersion()))continue;
            byte[] bytes=cipher.decrypt(scope,entry.ownerId(),entry.materialVersion(),entry.materialType(),entry.purpose(),entry.encrypted());
            try {
                var next=cipher.encrypt(scope,entry.ownerId(),entry.materialVersion(),entry.materialType(),entry.purpose(),bytes);
                if(transactions.required(()->store.rewrap(entry,next,executionReference,clock.instant())))changed++;
            } finally {Arrays.fill(bytes,(byte)0);}
        }
        return changed;
    }
    public int destroyLongTerm(CredentialScope scope,Long credentialId,Instant cutoff,String source) {
        source(source);CredentialValues.id(credentialId);
        return transactions.required(()->store.destroyLongTerm(scope,credentialId,cutoff,clock.instant(),source));
    }
    public CredentialEnvelopeStore.KeyAssessment platformKeyAssessment(String keyVersion) {
        return transactions.required(()->{store.acquirePlatformKeyWriteLease(keyVersion);return store.platformKeyAssessment(keyVersion);});
    }
    public void retirePlatformKey(String keyVersion,String source) {
        source(source);
        if(keyVersion.equals(cipher.activeKeyVersion()))throw new CredentialException(ErrorType.CONFLICT,"CREDENTIAL_KEY_ACTIVE");
        transactions.required(()->{
            store.acquirePlatformKeyWriteLease(keyVersion);
            var assessment=store.platformKeyAssessment(keyVersion);
            if(assessment.envelopes()!=0)throw new CredentialException(ErrorType.CONFLICT,"CREDENTIAL_KEY_STILL_REFERENCED");
            if(assessment.snapshotDrainUntil()!=null && clock.instant().isBefore(assessment.snapshotDrainUntil()))throw new CredentialException(ErrorType.CONFLICT,"CREDENTIAL_KEY_SNAPSHOTS_BUSY");
            store.retirePlatformKey(keyVersion,source,clock.instant());return null;
        });
    }
    private static void source(String source) {CredentialValues.text(source,200);if(source.chars().anyMatch(Character::isISOControl))throw new IllegalArgumentException("CREDENTIAL_EXECUTION_REFERENCE_INVALID");}
}
