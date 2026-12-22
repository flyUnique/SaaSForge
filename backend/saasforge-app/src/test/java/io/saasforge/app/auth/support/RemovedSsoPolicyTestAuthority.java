package io.saasforge.app.auth.support;

import io.saasforge.app.auth.adapter.IamExternalSessionAuthority;
import io.saasforge.app.auth.dingtalk.DingtalkSsoPolicyRegistry;
import io.saasforge.app.auth.external.ExternalLoginPolicyResolver;
import io.saasforge.iam.port.IamAppClientRepository;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.directory.DirectorySourceRegistry;
import io.saasforge.iam.port.directory.ExternalIdentityRepository;
import java.util.List;
import static org.mockito.Mockito.mock;

/** Actual app authority with no configured SSO policy: external sessions deny, native sessions remain valid. */
public final class RemovedSsoPolicyTestAuthority {
    private RemovedSsoPolicyTestAuthority() { }
    public static IamExternalSessionAuthority authority() {
        return new IamExternalSessionAuthority(mock(ExternalIdentityRepository.class), mock(IamUserRepository.class),
                new ExternalLoginPolicyResolver(List.of(new DingtalkSsoPolicyRegistry(List.of()))),
                mock(DirectorySourceRegistry.class), mock(IamAppClientRepository.class));
    }
}
