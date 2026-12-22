package io.saasforge.managedfunction.port;

import io.saasforge.managedfunction.application.FunctionDefinition;

import java.util.List;

public interface FunctionDefinitionProvider {

    List<FunctionDefinition> definitions();
}
