package io.saasforge.externalautomation.adapter.asynctask;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.externalautomation.application.ExternalAutomationJobResultProcessor;
public final class ExternalAccountVerifyResultWritebackHandler extends ExternalAutomationResultWritebackHandlerSupport {
    public ExternalAccountVerifyResultWritebackHandler(ExternalAutomationJobResultProcessor processor, ObjectMapper objectMapper) { super(processor, objectMapper); }
}
