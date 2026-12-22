package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.managedfunction.port.FunctionDefinitionProvider;

/** Explicit software declaration: every supplied function implements Tool-v1, with its actual SDK/configuration closure. */
public interface FileParseToolFunctionDefinitionProvider extends FunctionDefinitionProvider {
    ExpressionImplementationManifest implementation();
}
