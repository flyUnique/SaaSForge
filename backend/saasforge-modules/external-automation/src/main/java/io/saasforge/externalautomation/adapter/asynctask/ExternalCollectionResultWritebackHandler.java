package io.saasforge.externalautomation.adapter.asynctask;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.externalautomation.application.ExternalAutomationJobResultProcessor;
public final class ExternalCollectionResultWritebackHandler extends ExternalAutomationResultWritebackHandlerSupport {
    public ExternalCollectionResultWritebackHandler(ExternalAutomationJobResultProcessor processor, ObjectMapper objectMapper) { super(processor, objectMapper); }
}
