package io.saasforge.reporting.domain.formula;

import java.util.List;
import java.util.Set;

public interface ReportFunction {

    String functionKey();

    String version();

    ReportFunctionKind kind();

    ReportFunctionSignature signature();

    String contentDigest();

    Set<ReportFunctionScope> allowedScopes();

    boolean deterministic();

    ReportScalar evaluate(List<ReportScalar> arguments, ReportEvaluationContext context);
}
