package io.saasforge.notification.application.context;

import io.saasforge.event.catalog.EventFieldDefinition;
import io.saasforge.event.catalog.EventFieldType;
import io.saasforge.notification.application.NotificationException;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.notification.port.NotificationContextEnricherPort;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NotificationContextEnricherCatalogTest {

    @Test
    void rejectsDuplicateEnricherTypes() {
        NotificationContextEnricherPort first = enricher("KYC_REVIEW_SUMMARY", Map.of());
        NotificationContextEnricherPort second = enricher("KYC_REVIEW_SUMMARY", Map.of());

        assertThatThrownBy(() -> new NotificationContextEnricherCatalog(List.of(first, second)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("duplicate context enricher type");
    }

    @Test
    void enrichesSelectedVariables() {
        NotificationContextEnricherPort enricher = enricher("KYC_REVIEW_SUMMARY", Map.of(
                "customerName", "Acme",
                "ignored", "Hidden"
        ));
        NotificationContextEnricherCatalog catalog = new NotificationContextEnricherCatalog(List.of(enricher));

        Map<String, String> variables = catalog.enrich(
                context(),
                "event-1",
                MessageTriggerKey.event("kyc.approved", 1),
                "document_record",
                "9101",
                Map.of("kycRecordId", "9101"),
                List.of(binding("KYC_REVIEW_SUMMARY", "kycRecordId", List.of("customerName")))
        );

        assertThat(variables)
                .containsEntry("kycRecordId", "9101")
                .containsEntry("customerName", "Acme")
                .doesNotContainKey("ignored");
    }

    @Test
    void rejectsVariableCollision() {
        NotificationContextEnricherPort enricher = enricher("KYC_REVIEW_SUMMARY", Map.of("customerName", "Acme"));
        NotificationContextEnricherCatalog catalog = new NotificationContextEnricherCatalog(List.of(enricher));

        assertThatThrownBy(() -> catalog.enrich(
                context(),
                "event-1",
                MessageTriggerKey.event("kyc.approved", 1),
                "document_record",
                "9101",
                Map.of("kycRecordId", "9101", "customerName", "Existing"),
                List.of(binding("KYC_REVIEW_SUMMARY", "kycRecordId", List.of("customerName")))
        ))
                .isInstanceOf(NotificationException.class)
                .hasMessageContaining("context enrichment variable conflicts");
    }

    @Test
    void validatesSelectedVariablesAgainstTriggerFields() {
        NotificationContextEnricherCatalog catalog = new NotificationContextEnricherCatalog(List.of(
                enricher("KYC_REVIEW_SUMMARY", Map.of("customerName", "Acme"))
        ));

        Map<String, NotificationContextEnrichmentVariable> variables = catalog.validateAndVariables(
                MessageTriggerKey.event("kyc.approved", 1),
                Map.of("kycRecordId", field("kycRecordId")),
                List.of(binding("KYC_REVIEW_SUMMARY", "kycRecordId", List.of("customerName")))
        );

        assertThat(variables).containsKey("customerName");
    }

    @Test
    void rejectsIdFieldNotAcceptedByEnricherDefinition() {
        NotificationContextEnricherCatalog catalog = new NotificationContextEnricherCatalog(List.of(
                enricher("KYC_REVIEW_SUMMARY", Map.of("customerName", "Acme"))
        ));

        assertThatThrownBy(() -> catalog.validateAndVariables(
                MessageTriggerKey.event("kyc.approved", 1),
                Map.of(
                        "kycRecordId", field("kycRecordId"),
                        "customerId", field("customerId")
                ),
                List.of(binding("KYC_REVIEW_SUMMARY", "customerId", List.of("customerName")))
        ))
                .isInstanceOf(NotificationException.class)
                .hasMessageContaining("context enrichment idField is not accepted");
    }

    private static NotificationContextEnricherPort enricher(String enricherType, Map<String, String> variables) {
        return new NotificationContextEnricherPort() {
            @Override
            public NotificationContextEnrichmentDefinition definition() {
                return new NotificationContextEnrichmentDefinition(
                        enricherType,
                        "KYC 审核摘要",
                        "KYC review summary",
                        "kyc",
                        List.of("kyc.approved"),
                        List.of("kycRecordId"),
                        List.of(new NotificationContextEnrichmentVariable(
                                "customerName",
                                EventFieldType.STRING,
                                true,
                                "客户展示名称"
                        ))
                );
            }

            @Override
            public Map<String, String> enrich(NotificationContextEnrichmentContext context) {
                return variables;
            }
        };
    }

    private static NotificationContextEnrichmentBinding binding(
            String enricherType,
            String idField,
            List<String> variables
    ) {
        return new NotificationContextEnrichmentBinding(enricherType, idField, variables, Map.of());
    }

    private static EventFieldDefinition field(String fieldName) {
        return new EventFieldDefinition(
                fieldName,
                EventFieldType.STRING,
                true,
                true,
                true,
                false,
                fieldName
        );
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(1L, "tenant", "PLATFORM", "Tenant", 0L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                Set.of(),
                Set.of(),
                List.of(),
                "trace"
        );
    }
}
