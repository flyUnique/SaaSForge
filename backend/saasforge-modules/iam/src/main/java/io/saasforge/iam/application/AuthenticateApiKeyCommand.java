package io.saasforge.iam.application;

public record AuthenticateApiKeyCommand(
        String rawApiKey,
        String sourceIp
) {
}
