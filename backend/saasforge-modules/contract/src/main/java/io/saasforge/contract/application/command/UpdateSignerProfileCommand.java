package io.saasforge.contract.application.command;

public record UpdateSignerProfileCommand(
        Long signerProfileId,
        String signerCode,
        String signerName,
        String mobile,
        String email,
        long versionNo
) {
    @Override
    public String toString() {
        return "UpdateSignerProfileCommand[signerProfileId=" + signerProfileId
                + ", signerCode=" + signerCode
                + ", signerName=" + signerName
                + ", mobile=<redacted>, email=<redacted>"
                + ", versionNo=" + versionNo + "]";
    }
}
