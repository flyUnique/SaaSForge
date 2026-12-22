package io.saasforge.iam.application;

import io.saasforge.iam.core.apikey.IamApiKey;

public record ApiKeyCreationResult(
        IamApiKey apiKey,
        String rawApiKey
) {
}
