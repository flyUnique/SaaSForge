package io.saasforge.iam.core.directory;

public final class ExternalIdentityCoordinates {
    private ExternalIdentityCoordinates() {
    }

    public static boolean validExternalUuid(String value) {
        return value != null && value.length() <= 80
                && value.matches("(?:0|-?[1-9][0-9]*|[A-Za-z0-9][A-Za-z0-9._:@-]{0,79})");
    }
}
