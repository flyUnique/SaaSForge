package io.saasforge.app.credential.httpprovider;

import io.saasforge.ai.autoconfigure.AiProperties;
import io.saasforge.common.http.ProviderHttpCredentials;
import io.saasforge.ocr.autoconfigure.OcrProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
final class HttpProviderDeployment {
    private final ObjectProvider<AiProperties> ai;
    private final ObjectProvider<OcrProperties> ocr;

    HttpProviderDeployment(ObjectProvider<AiProperties> ai, ObjectProvider<OcrProperties> ocr) {
        this.ai = ai;
        this.ocr = ocr;
    }

    void requireSelected(ProviderHttpCredentials.Request request) {
        try {
            var selection = switch (request.operation()) {
                case AI_GENERATE, AI_STREAM -> aiSelection(false);
                case AI_LIST_MODELS -> ai.getObject().gatewayModelCatalogSelection();
                case MANAGED_FUNCTION_AI -> ai.getObject().localOpenAiSelection();
                case AGENT_MODEL -> aiSelection(true);
                case OCR_RECOGNIZE -> {
                    var properties = ocr.getIfAvailable();
                    if (properties == null || !properties.isEnabled() || properties.getCustomHttp() == null) {
                        throw HttpProviderExecutions.denied();
                    }
                    yield properties.getCustomHttp().managedSelection();
                }
            };
            if (!selection.matches(request.route())) throw HttpProviderExecutions.denied();
        } catch (ProviderHttpCredentials.Denied | IllegalArgumentException denied) {
            throw HttpProviderExecutions.denied();
        }
    }

    private ProviderHttpCredentials.Selection aiSelection(boolean agent) {
        var properties = ai.getIfAvailable();
        if (properties == null) throw HttpProviderExecutions.denied();
        return properties.openAiSelection(agent);
    }
}
