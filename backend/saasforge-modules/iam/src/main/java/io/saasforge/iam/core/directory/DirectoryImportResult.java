package io.saasforge.iam.core.directory;

public record DirectoryImportResult(IamExternalIdentity identity, Outcome outcome, String errorCode) {
    public enum Outcome { CREATED, UPDATED, UNCHANGED, DEPARTED, CONFLICT, FAILED }
}
