package io.saasforge.externalautomation.core;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExternalCredentialAssociationTest {
    @Test void swappingTwoVersionOneCredentialsNeverCarriesVerificationAcrossTheBinding() {
        var first=ExternalCredentialAssociation.unbound().bind(101L,301L);
        var a=new CredentialIdentity(101L,1,1);
        var verified=first.verify(a,a);
        assertThat(verified.isVerifiedFor(a)).isTrue();
        var second=verified.bind(102L,302L);var b=new CredentialIdentity(102L,1,2);
        assertThat(second.bindingGeneration()).isEqualTo(2);
        assertThat(second.isVerifiedFor(b)).isFalse();
        assertThatThrownBy(()->second.verify(a,b)).hasMessageContaining("EXTERNAL_CREDENTIAL_IDENTITY_STALE");
        assertThat(second.verify(b,b).isVerifiedFor(b)).isTrue();
        var returned=second.bind(101L,303L);
        assertThat(returned.bindingGeneration()).isEqualTo(3);
        assertThat(returned.isVerifiedFor(a)).isFalse();
    }
    @Test void sharedSecretRotationAndClearInvalidateVerificationWithoutDependingOnAnEvent() {
        var association=ExternalCredentialAssociation.unbound().bind(101L,301L);
        var current=new CredentialIdentity(101L,1,1);var rotated=new CredentialIdentity(101L,2,1);
        var verified=association.verify(current,current);
        assertThat(verified.isVerifiedFor(rotated)).isFalse();
        assertThatThrownBy(()->verified.verify(current,rotated)).hasMessageContaining("EXTERNAL_CREDENTIAL_IDENTITY_STALE");
        var cleared=verified.unbind();assertThat(cleared.bindingGeneration()).isEqualTo(2);
        assertThat(cleared.credentialId()).isNull();assertThat(cleared.isVerifiedFor(current)).isFalse();
        assertThat(cleared.bind(101L,302L).bindingGeneration()).isEqualTo(3);
        assertThatThrownBy(()->new CredentialIdentity(101L,0,1)).hasMessageContaining("IDENTITY_INVALID");
        assertThatThrownBy(()->new CredentialIdentity(0L,1,1)).hasMessageContaining("IDENTITY_INVALID");
    }
    @Test void accountAggregateOwnsOnlyTheCredentialAssociationAndVerificationFacts() {
        assertThat(java.util.Arrays.stream(ExternalSiteAccount.class.getRecordComponents()).map(java.lang.reflect.RecordComponent::getName))
                .contains("credentialAssociation").doesNotContain("credentialCiphertext","credentialKeyVersion","credentialVersion","verifiedCredentialVersion");
    }

}
