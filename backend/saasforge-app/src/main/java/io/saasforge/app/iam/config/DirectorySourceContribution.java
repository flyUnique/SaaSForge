package io.saasforge.app.iam.config;

import io.saasforge.iam.core.directory.DirectorySourceDefinition;
import io.saasforge.iam.port.directory.UserDirectoryGateway;

import java.util.List;

/** Directory adapters contribute immutable source definitions to the application registry. */
public record DirectorySourceContribution(List<Entry> entries) {
    public DirectorySourceContribution {
        entries = List.copyOf(entries);
    }

    public record Entry(DirectorySourceDefinition definition, UserDirectoryGateway gateway) {
    }
}
