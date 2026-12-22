package io.saasforge.credential.adapter.maintenance;

import io.saasforge.credential.core.model.CredentialPurpose;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.port.CredentialCipherPort;
import io.saasforge.credential.port.CredentialEnvelopeStore;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.security.crypto.EncryptedCredential;

/** A database transaction-scoped shared key lease covers crypto only; it is never retained across network I/O. */
public final class TrackedCredentialCipher implements CredentialCipherPort {
    private final CredentialCipherPort delegate;
    private final CredentialEnvelopeStore store;
    private final CredentialUnitOfWork transactions;
    public TrackedCredentialCipher(CredentialCipherPort delegate,CredentialEnvelopeStore store,CredentialUnitOfWork transactions) {
        this.delegate=java.util.Objects.requireNonNull(delegate);this.store=java.util.Objects.requireNonNull(store);this.transactions=java.util.Objects.requireNonNull(transactions);
    }
    @Override public String activeKeyVersion() { return delegate.activeKeyVersion(); }
    @Override public EncryptedCredential encrypt(CredentialScope scope,Long owner,long version,String type,CredentialPurpose purpose,byte[] value) {
        return transactions.required(()->{store.acquireKeyReadLease(activeKeyVersion());return delegate.encrypt(scope,owner,version,type,purpose,value);});
    }
    @Override public byte[] decrypt(CredentialScope scope,Long owner,long version,String type,CredentialPurpose purpose,EncryptedCredential envelope) {
        return transactions.required(()->{store.acquireKeyReadLease(envelope.keyVersion());return delegate.decrypt(scope,owner,version,type,purpose,envelope);});
    }
}
