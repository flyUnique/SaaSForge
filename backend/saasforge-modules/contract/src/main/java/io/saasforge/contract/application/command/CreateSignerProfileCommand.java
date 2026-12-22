package io.saasforge.contract.application.command;

public record CreateSignerProfileCommand(
        String signerCode,
        String signerName,
        String mobile,
        String email
) {
    @Override
    public String toString() {
        return "CreateSignerProfileCommand[signerCode=" + signerCode
                + ", signerName=" + signerName
                + ", mobile=<redacted>, email=<redacted>]";
    }
}
