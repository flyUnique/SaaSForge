package io.saasforge.ai.autoconfigure;

import io.saasforge.common.http.ProviderHttpCredentials;
import io.saasforge.metadata.MetadataOwner;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

final class TestProviderHttpCredentials {
    private TestProviderHttpCredentials() { }

    static ProviderHttpCredentials create() {
        var credentials = mock(ProviderHttpCredentials.class);
        when(credentials.httpClient()).thenReturn(java.net.http.HttpClient.newHttpClient());
        when(credentials.requireRoute(anyLong(), anyLong(), any(), any(), any())).thenAnswer(call ->
                new ProviderHttpCredentials.Route(call.getArgument(0), call.getArgument(1), MetadataOwner.global(),
                        call.getArgument(2), call.getArgument(3), call.getArgument(4)));
        return credentials;
    }
}
