package io.saasforge.notification.application.recipient.bizref;

import io.saasforge.notification.port.BizReferenceRecipientLookupPort;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class BizReferenceRecipientLookupCatalog {

    private final Map<String, BizReferenceRecipientLookupPort> lookups;

    public BizReferenceRecipientLookupCatalog(List<BizReferenceRecipientLookupPort> lookupPorts) {
        Map<String, BizReferenceRecipientLookupPort> indexed = new LinkedHashMap<>();
        List<BizReferenceRecipientLookupPort> safeLookupPorts = lookupPorts == null ? List.of() : lookupPorts;
        for (BizReferenceRecipientLookupPort lookupPort : safeLookupPorts) {
            String lookupKey = lookupPort.definition().lookupKey();
            BizReferenceRecipientLookupPort previous = indexed.putIfAbsent(lookupKey, lookupPort);
            if (previous != null) {
                throw new IllegalArgumentException("duplicate lookupKey: " + lookupKey);
            }
        }
        this.lookups = Map.copyOf(indexed);
    }

    public List<BizReferenceRecipientLookupDefinition> definitions() {
        return lookups.values().stream()
                .map(BizReferenceRecipientLookupPort::definition)
                .toList();
    }

    public Optional<BizReferenceRecipientLookupPort> find(String lookupKey) {
        if (lookupKey == null || lookupKey.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(lookups.get(lookupKey));
    }
}
