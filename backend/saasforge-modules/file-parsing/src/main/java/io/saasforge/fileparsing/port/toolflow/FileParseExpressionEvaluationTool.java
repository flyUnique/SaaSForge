package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.expression.model.ExpectedResultType;

/** Compilation requires an explicit typed EVAL binding, which the shared adapter freezes and evaluates. */
public interface FileParseExpressionEvaluationTool extends FileParseTool { ExpectedResultType resultType(); }
