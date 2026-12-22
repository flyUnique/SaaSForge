package io.saasforge.contract.application.command;

public record CreateSigningEntityCommand(
        String entityCode,
        String entityName,
        String registrationNo,
        String jurisdiction,
        String registeredAddress
) {
    @Override
    public String toString() {
        return "CreateSigningEntityCommand[entityCode=" + entityCode
                + ", entityName=" + entityName
                + ", registrationNo=<redacted>"
                + ", jurisdiction=" + jurisdiction
                + ", registeredAddress=<redacted>]";
    }
}
