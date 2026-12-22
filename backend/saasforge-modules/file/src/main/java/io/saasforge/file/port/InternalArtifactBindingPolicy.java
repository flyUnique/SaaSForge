package io.saasforge.file.port;

import java.util.Set;

public interface InternalArtifactBindingPolicy {

    String bizType();

    Set<String> creatableRoles();

    Set<String> deletableRoles();
}
