package io.saasforge.dataexchange.application.common;

import java.util.Collection;

public interface CodeExchangeDefinitionProvider {

    Collection<CodeQueryDefinition> queries();

    Collection<CodeTemplateDefinition> templates();
}
