package io.saasforge.im.application;

import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImBindingStatus;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImExternalBinding;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.port.ImConfigurationRepository;

final class ImBindingAccess {
    private ImBindingAccess() { }
    static boolean allowed(ImConfigurationRepository repository, ImScope scope, ImChannel channel,
                           Long bindingId, Long principalId, Long sessionId) {
        if (bindingId == null) { return channel.type() == ImChannelType.NATIVE; }
        ImExternalBinding binding = repository.findExternalBinding(scope, bindingId);
        return binding != null && binding.channelId().equals(channel.id()) && binding.status().equals(ImBindingStatus.ACTIVE)
                && binding.principalId().equals(principalId) && binding.sessionId().equals(sessionId);
    }
}
