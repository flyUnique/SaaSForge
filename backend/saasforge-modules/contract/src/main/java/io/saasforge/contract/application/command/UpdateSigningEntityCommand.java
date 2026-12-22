package io.saasforge.contract.application.command;

public record UpdateSigningEntityCommand(
        Long entityId,
        String entityCode,
        String entityName,
        String registrationNo,
        String jurisdiction,
        String registeredAddress,
        long versionNo
) {
    @Override
    public String toString() {
        return "UpdateSigningEntityCommand[entityId=" + entityId
                + ", entityCode=" + entityCode
                + ", entityName=" + entityName
                + ", registrationNo=<redacted>"
                + ", jurisdiction=" + jurisdiction
                + ", registeredAddress=<redacted>"
                + ", versionNo=" + versionNo + "]";
    }
}
