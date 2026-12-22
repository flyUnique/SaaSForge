package io.saasforge.externalautomation.core;

/** Account-owned association state. Shared material versions remain owned by the credential capability. */
public record ExternalCredentialAssociation(Long credentialId,Long bindingId,long bindingGeneration,CredentialIdentity verifiedIdentity) {
    public ExternalCredentialAssociation {
        if(bindingGeneration<0 || (credentialId==null)!=(bindingId==null) || credentialId!=null && (credentialId<=0 || bindingId<=0 || bindingGeneration==0)
                || verifiedIdentity!=null && (credentialId==null || !verifiedIdentity.credentialId().equals(credentialId) || verifiedIdentity.accountBindingGeneration()!=bindingGeneration)) {
            throw new IllegalArgumentException("EXTERNAL_CREDENTIAL_ASSOCIATION_INVALID");
        }
    }
    public static ExternalCredentialAssociation unbound() {return new ExternalCredentialAssociation(null,null,0,null);}
    public ExternalCredentialAssociation bind(Long credentialId,Long bindingId) {return new ExternalCredentialAssociation(credentialId,bindingId,Math.addExact(bindingGeneration,1),null);}
    public ExternalCredentialAssociation unbind() {return new ExternalCredentialAssociation(null,null,Math.addExact(bindingGeneration,1),null);}
    public boolean isVerifiedFor(CredentialIdentity current) {return owns(current) && current.equals(verifiedIdentity);}
    public ExternalCredentialAssociation verify(CredentialIdentity asserted,CredentialIdentity current) {
        if(!owns(current) || !current.equals(asserted))throw new IllegalStateException("EXTERNAL_CREDENTIAL_IDENTITY_STALE");
        return new ExternalCredentialAssociation(credentialId,bindingId,bindingGeneration,current);
    }
    public boolean owns(CredentialIdentity identity) {return identity!=null && credentialId!=null && credentialId.equals(identity.credentialId()) && bindingGeneration==identity.accountBindingGeneration();}
}
