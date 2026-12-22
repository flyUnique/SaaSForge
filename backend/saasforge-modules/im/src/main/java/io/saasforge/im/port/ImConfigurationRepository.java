package io.saasforge.im.port;

import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImBindingHistory;
import io.saasforge.im.core.ImExternalBinding;
import io.saasforge.im.core.ImScope;
import java.util.List;

public interface ImConfigurationRepository {
    int insertChannel(ImChannel r);
    ImChannel findChannel(ImScope s, Long id);
    ImChannel lockChannel(ImScope scope, Long id);
    int updateChannel(ImChannel r, long expectedVersion);
    int insertExternalBinding(ImExternalBinding row, String proofFingerprint);
    boolean bindingProofUsed(ImScope scope, Long channelId, String proofFingerprint);
    ImExternalBinding findExternalBinding(ImScope s, Long id);
    int updateExternalBinding(ImExternalBinding r);
    ImChannel findByPublicKey(String publicKey);
    List<ImChannel> channels(ImScope s, Long afterId, int limit);
    List<ImChannel> channelsForShare(ImScope scope, Long afterId, int limit);
    ImExternalBinding externalBinding(ImScope s, Long channelId, String subject);
    ImExternalBinding lockBinding(ImScope s, Long id);
    int insertBindingHistory(ImBindingHistory row);
    List<ImBindingHistory> bindingHistory(ImScope s, Long bindingId, Long afterId, int limit);
}
