package io.saasforge.externalautomation.testsupport;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.externalautomation.core.CredentialIdentity;
import io.saasforge.externalautomation.core.ExternalCredentialAssociation;
import io.saasforge.externalautomation.core.ExternalSiteAccount;
import io.saasforge.externalautomation.port.ExternalAccountCredentialPort;
import io.saasforge.externalautomation.port.ExternalSiteAccountRepository;
import io.saasforge.security.SecurityContext;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

/** Unit-test boundary only. Runtime scope/IAM/job authorization is covered by the app bridge integration tests. */
public final class TestManagedCredentials implements ExternalAccountCredentialPort {
    public static final long A=41L;
    public static final long B=42L;
    private record Material(long version,String json) { }
    private final Map<Long,Material> materials=new HashMap<>();
    private final java.util.Set<Long> disabled = new java.util.HashSet<>();
    public void disable(Long id) {disabled.add(id);}
    private final ExternalSiteAccountRepository accounts;
    private final Clock clock;
    private final AtomicLong bindings=new AtomicLong(300);
    public TestManagedCredentials(ExternalSiteAccountRepository accounts,Clock clock) {
        this.accounts=Objects.requireNonNull(accounts);this.clock=Objects.requireNonNull(clock);
        register(A,1,"{\"username\":\"fixture-user\",\"password\":\"secret\"}");register(B,1,"{\"username\":\"second-user\",\"password\":\"replacement\"}");
    }
    public void register(Long id,long version,String json){if(id<=0||version<=0)throw new IllegalArgumentException();materials.put(id,new Material(version,json));}
    public void rotate(Long id,String json){var old=Objects.requireNonNull(materials.get(id));register(id,old.version()+1,json);}
    public static CredentialIdentity identity(){return new CredentialIdentity(A,1,1);}
    public static CredentialIdentity identity(long version){return new CredentialIdentity(A,version,1);}
    public static ExternalCredentialAssociation association(Long verifiedVersion){return new ExternalCredentialAssociation(A,301L,1,verifiedVersion==null?null:identity(verifiedVersion));}
    public static io.saasforge.externalautomation.port.ExternalAutomationExecutionResult echo(io.saasforge.externalautomation.port.ExternalAutomationExecutionResult result) {
        return new io.saasforge.externalautomation.port.ExternalAutomationExecutionResult(result.outcome(), result.summary(), result.siteCode(),
                result.operationCode(), result.operationVersion(), result.schemaVersion(), result.data(), result.artifacts(), result.warnings(),
                result.checkpoint(), result.message(), io.saasforge.externalautomation.core.CredentialIdentityClaim.from(2001L, identity()));
    }
    @Override public ExternalSiteAccount lockAccount(Long app,Long tenant,Long id,Long next){return accounts.findById(app,tenant,id).orElseThrow(() -> new io.saasforge.externalautomation.application.ExternalAutomationException(io.saasforge.error.ErrorType.NOT_FOUND,"EXTERNAL_SITE_ACCOUNT_NOT_FOUND","external site account not found"));}
    @Override public ExternalSiteAccount lockAccountAfterJob(AsyncJob job,Long id){return lockAccount(job.sourceAppId(),job.tenantId(),id,null);}
    @Override public void requireCurrentExecution(AsyncJob job){io.saasforge.security.ExecutionScope.APP.validate(job.tenantId(),job.sourceAppId());}
    @Override public CredentialIdentity current(ExternalSiteAccount account){var ref=account.credentialAssociation();var material=Objects.requireNonNull(materials.get(ref.credentialId()),"fixture credential not registered");return new CredentialIdentity(ref.credentialId(),material.version(),ref.bindingGeneration());}
    @Override public void requireUsable(ExternalSiteAccount account){account.requireActive();current(account);if(disabled.contains(account.credentialAssociation().credentialId()))throw new io.saasforge.externalautomation.application.ExternalAutomationException(io.saasforge.error.ErrorType.CONFLICT,"CREDENTIAL_INACTIVE","credential inactive");}
    @Override public ExternalSiteAccount createAccount(SecurityContext context,ExternalSiteAccount draft,Long id,Long connection) {
        var created = draft.associate(bind(context,draft,id,connection),context.actor(),context.executionReference(),clock.instant());
        accounts.save(created);return created;
    }
    @Override public ExternalCredentialAssociation bind(SecurityContext context,ExternalSiteAccount account,Long id,Long connection){Objects.requireNonNull(materials.get(id),"fixture credential not registered");return account.credentialAssociation().bind(id,bindings.incrementAndGet());}
    @Override public void unbind(SecurityContext context,ExternalSiteAccount account){ }
    @Override public MaterialLease openForJob(AsyncJob job,ExternalSiteAccount snapshot,CredentialIdentity expected){
        requireCurrentExecution(job);if(!expected.equals(current(snapshot)))throw new IllegalStateException("EXTERNAL_CREDENTIAL_IDENTITY_STALE");
        var material=materials.get(expected.credentialId());var deadline=clock.instant().plusSeconds(60);
        return new MaterialLease(){
            private boolean closed,consumed;
            public CredentialIdentity identity(){return expected;}
            public String credentialJson(){if(closed)throw new IllegalStateException();return material.json();}
            public Instant deadline(){return deadline;}
            public void admit(){if(closed||consumed||!clock.instant().isBefore(deadline))throw new IllegalStateException();consumed=true;
                var live=lockAccount(snapshot.appId(),snapshot.tenantId(),snapshot.accountId(),null);requireUsable(live);if(!expected.equals(current(live)))throw new IllegalStateException("EXTERNAL_CREDENTIAL_IDENTITY_STALE");}
            public void close(){closed=true;}
        };
    }
}
