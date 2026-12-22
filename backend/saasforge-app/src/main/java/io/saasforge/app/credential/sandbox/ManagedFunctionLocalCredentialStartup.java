package io.saasforge.app.credential.sandbox;

import io.saasforge.ai.autoconfigure.AiProperties;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import io.saasforge.app.credential.httpprovider.HttpProviderRegistrations;
import io.saasforge.credential.port.CredentialBindingRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** A legacy source cannot leave an executable LOCAL target silently unavailable after cutover. */
@Component
@ConditionalOnProperty(prefix = "saasforge.ai", name = "enabled", havingValue = "true")
final class ManagedFunctionLocalCredentialStartup implements SmartInitializingSingleton {
    private final AiProperties ai;
    private final JdbcTemplate jdbc;
    private final HttpProviderRegistrations registrations;
    private final CredentialBindingRepository bindings;
    private final CredentialAdoptionReadiness readiness;

    ManagedFunctionLocalCredentialStartup(AiProperties ai, JdbcTemplate jdbc, HttpProviderRegistrations registrations,
            CredentialBindingRepository bindings, CredentialAdoptionReadiness readiness) {
        this.ai = ai;
        this.jdbc = jdbc;
        this.registrations = registrations;
        this.bindings = bindings;
        this.readiness = readiness;
    }

    @Override
    public void afterSingletonsInstantiated() {
        if (!AiProperties.PROTOCOL_MANAGED_FUNCTION.equals(ai.getProtocol())
                || !new CloudFunctionCredentialInventory(jdbc).hasLocalTarget(ai.getManagedFunction().getFunctionCode())) return;
        readiness.requireReady(CloudFunctionCredentialSlots.TYPE, CloudFunctionCredentialSlots.STAGE, false);
        if (ai.getManagedFunction().getLocalProviderId() == null) throw unavailable();
        var selection = ai.localOpenAiSelection();
        var registration = registrations.find(selection.id(), selection.revision())
                .filter(value -> value.route().protocol() == selection.protocol()
                        && value.route().code().equals(selection.code()) && value.route().endpoint().equals(selection.endpoint()))
                .orElseThrow(ManagedFunctionLocalCredentialStartup::unavailable);
        registrations.binding(registration).ifPresent(id -> bindings.find(registration.scope(), id)
                .filter(registration::matches).orElseThrow(ManagedFunctionLocalCredentialStartup::unavailable));
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("MANAGED_FUNCTION_LOCAL_REGISTRATION_REQUIRED");
    }
}
