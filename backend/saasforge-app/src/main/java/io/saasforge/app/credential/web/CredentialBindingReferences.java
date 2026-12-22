package io.saasforge.app.credential.web;

import io.saasforge.app.credential.external.ExternalCredentialAuthority;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.security.SecurityContext;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Filters identifying binding metadata before either console API serializes it. */
public final class CredentialBindingReferences {
    private final Map<String, CredentialBindingReferenceReader> readers;

    public CredentialBindingReferences(List<CredentialBindingReferenceReader> readers) {
        this.readers = readers.stream().collect(Collectors.toUnmodifiableMap(
                reader -> CredentialConsumerRef.requireType(reader.consumerType()), Function.identity()));
    }

    List<CredentialBinding> visible(SecurityContext context, List<CredentialBinding> bindings) {
        return bindings.stream().filter(binding -> mayRead(context, binding)).toList();
    }

    CredentialBindingReferenceReader.ResourceReference resourceReference(SecurityContext context, CredentialBinding binding) {
        var reader = readers.get(binding.consumer().type());
        if (reader == null || !matchesSession(context, binding.consumerScope())) return null;
        return reader.resourceReference(context, binding.consumerScope(), binding.consumer().id());
    }

    private boolean mayRead(SecurityContext context, CredentialBinding binding) {
        var owner = binding.consumerScope();
        if (!matchesSession(context, owner)) return false;

        var consumer = binding.consumer();
        // A legacy row already guarantees the material and consumer share the same tenant.
        // Site accounts have always required their own access check in this console.
        if (!binding.scoped() && !ExternalCredentialAuthority.TYPE.equals(consumer.type())) return true;

        var reader = readers.get(consumer.type());
        return reader != null && reader.mayRead(context, owner, consumer.id());
    }

    private static boolean matchesSession(SecurityContext context, CredentialScope owner) {
        return switch (owner.ownerScope()) {
            case TENANT -> context.appId().equals(owner.appId()) && context.tenantId().equals(owner.tenantId());
            case APP -> context.appId().equals(owner.appId());
            case GLOBAL -> true; // The owning resource still authorizes the read.
        };
    }
}
