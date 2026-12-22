package io.saasforge.fileparsing.core.profile;

import java.util.Collection;

@FunctionalInterface
public interface FileParseProfileDefinitionProvider {

    Collection<FileParseProfileDefinition> definitions();
}
