package io.saasforge.credential.core.oauth;

import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.oauth.model.OAuthScopes;
import io.saasforge.credential.core.oauth.model.OAuthTokenCacheKey;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OAuthContractsTest {
    @Test
    void normalizesScopeTokensWithoutAcceptingControlCharactersOrInventingScopes() {
        assertThat(OAuthScopes.parse("read  write read")).containsExactlyInAnyOrder("read","write");
        assertThat(OAuthScopes.parse("")).isEmpty();
        assertThatThrownBy(() -> OAuthScopes.parse("read\twrite")).hasMessageContaining("OAUTH_SCOPES_INVALID");
        assertThatThrownBy(() -> OAuthScopes.validated(Set.of("contains space"))).hasMessageContaining("OAUTH_SCOPES_INVALID");
    }

    @Test
    void cacheKeyUsesUnambiguousFramingAndAllScopeAndAuthorizationIdentities() {
        var scope=new CredentialScope(1L,2L);
        var key=key(scope,11L,3,4,21L,5,31L,6,Set.of("read","write"),"urn:resource","cert-a");
        assertThat(key.hash()).matches("[0-9a-f]{64}");
        assertThat(key.hash()).isEqualTo(key(scope,11L,3,4,21L,5,31L,6,Set.of("write","read"),"urn:resource","cert-a").hash());
        assertThat(key.hash()).isNotEqualTo(key(new CredentialScope(3L,2L),11L,3,4,21L,5,31L,6,Set.of("read","write"),"urn:resource","cert-a").hash());
        assertThat(key.hash()).isNotEqualTo(key(new CredentialScope(1L,3L),11L,3,4,21L,5,31L,6,Set.of("read","write"),"urn:resource","cert-a").hash());
        assertThat(key.hash()).isNotEqualTo(key(scope,12L,3,4,21L,5,31L,6,Set.of("read","write"),"urn:resource","cert-a").hash());
        assertThat(key.hash()).isNotEqualTo(key(scope,11L,4,4,21L,5,31L,6,Set.of("read","write"),"urn:resource","cert-a").hash());
        assertThat(key.hash()).isNotEqualTo(key(scope,11L,3,5,21L,5,31L,6,Set.of("read","write"),"urn:resource","cert-a").hash());
        assertThat(key.hash()).isNotEqualTo(key(scope,11L,3,4,22L,5,31L,6,Set.of("read","write"),"urn:resource","cert-a").hash());
        assertThat(key.hash()).isNotEqualTo(key(scope,11L,3,4,21L,6,31L,6,Set.of("read","write"),"urn:resource","cert-a").hash());
        assertThat(key.hash()).isNotEqualTo(key(scope,11L,3,4,21L,5,32L,6,Set.of("read","write"),"urn:resource","cert-a").hash());
        assertThat(key.hash()).isNotEqualTo(key(scope,11L,3,4,21L,5,31L,7,Set.of("read","write"),"urn:resource","cert-a").hash());
        assertThat(key.hash()).isNotEqualTo(key(scope,11L,3,4,21L,5,31L,6,Set.of("read"),"urn:resource","cert-a").hash());
        assertThat(key.hash()).isNotEqualTo(key(scope,11L,3,4,21L,5,31L,6,Set.of("read","write"),"urn:other","cert-a").hash());
        assertThat(key.hash()).isNotEqualTo(key(scope,11L,3,4,21L,5,31L,6,Set.of("read","write"),"urn:resource","cert-b").hash());
        assertThat(key(scope,11L,3,4,21L,5,31L,6,Set.of("a|b","c"),null,null).hash())
                .isNotEqualTo(key(scope,11L,3,4,21L,5,31L,6,Set.of("a","b|c"),null,null).hash());
    }

    @Test
    void clientCredentialsAndInitialConnectionTokensUseExplicitAbsenceRatherThanSentinelIds() {
        var scope=new CredentialScope(1L,2L);
        var cc=key(scope,11L,3,4,null,null,31L,6,Set.of(),null,null);
        var seed=new OAuthTokenCacheKey(scope,11L,3,4,OAuthTokenCacheKey.Owner.CONNECTION_SEED,21L,5L,null,null,Set.of(),null,null);
        assertThat(cc.hash()).isNotEqualTo(seed.hash());
        assertThatThrownBy(() -> key(scope,11L,3,4,0L,5,31L,6,Set.of(),null,null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private OAuthTokenCacheKey key(CredentialScope scope,Long credential,long version,long policy,Long connection,Number generation,
            Long binding,long bindingGeneration,Set<String> scopes,String audience,String tls) {
        return new OAuthTokenCacheKey(scope,credential,version,policy,OAuthTokenCacheKey.Owner.BINDING,connection,
                generation==null?null:generation.longValue(),binding,bindingGeneration,scopes,audience,tls);
    }
}
