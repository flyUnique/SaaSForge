package io.saasforge.workflow.adapter.registry;

import io.saasforge.workflow.core.form.WorkflowFormContract;
import io.saasforge.workflow.core.form.WorkflowFormException;
import io.saasforge.workflow.port.form.WorkflowFormHandler;
import io.saasforge.workflow.port.form.WorkflowFormHandlerRegistry;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DefaultWorkflowFormHandlerRegistryTest {

    @Test
    void resolvesHandlerByDeclaredFormCode() {
        WorkflowFormHandler handler = handler("company_registration", "company_registration");
        WorkflowFormHandlerRegistry registry = new DefaultWorkflowFormHandlerRegistry(List.of(handler));

        assertThat(registry.require("company_registration")).isSameAs(handler);
    }

    @Test
    void rejectsDuplicateFormCodesAtConstruction() {
        WorkflowFormHandler first = handler("company_registration", "company_registration");
        WorkflowFormHandler duplicate = handler("company_registration", "company_registration");

        assertThatThrownBy(() -> new DefaultWorkflowFormHandlerRegistry(List.of(first, duplicate)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("company_registration");
    }

    @Test
    void rejectsHandlerWhoseContractUsesAnotherFormCode() {
        WorkflowFormHandler handler = handler("company_registration", "kyc_form");

        assertThatThrownBy(() -> new DefaultWorkflowFormHandlerRegistry(List.of(handler)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("company_registration")
                .hasMessageContaining("kyc_form");
    }

    @Test
    void reportsMissingHandlerWithStableErrorCode() {
        WorkflowFormHandlerRegistry registry = new DefaultWorkflowFormHandlerRegistry(List.of());

        assertThatThrownBy(() -> registry.require("company_registration"))
                .isInstanceOfSatisfying(WorkflowFormException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo("WORKFLOW_FORM_HANDLER_NOT_FOUND"));
    }

    private WorkflowFormHandler handler(String handlerFormCode, String contractFormCode) {
        WorkflowFormHandler handler = mock(WorkflowFormHandler.class);
        when(handler.formCode()).thenReturn(handlerFormCode);
        when(handler.contract()).thenReturn(new WorkflowFormContract(
                contractFormCode,
                1,
                1,
                Map.of(),
                Set.of(),
                Map.of(),
                false,
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of()
        ));
        return handler;
    }
}
