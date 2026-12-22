package io.saasforge.iam.port.directory;

import io.saasforge.iam.core.directory.DirectorySourceDefinition;
import io.saasforge.iam.core.directory.DirectorySourceKey;

import java.util.List;

public interface DirectorySourceRegistry {
    List<DirectorySourceDefinition> sources();
    DirectorySourceDefinition source(String sourceCode);
    UserDirectoryGateway gateway(DirectorySourceKey key);
}
