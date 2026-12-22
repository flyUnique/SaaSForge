package io.saasforge.expression.aviator.provider;

import com.googlecode.aviator.AviatorEvaluatorInstance;
import com.googlecode.aviator.runtime.type.AviatorFunction;
import io.saasforge.expression.model.ExpectedResultType;
import io.saasforge.expression.model.ExpressionFunctionSignature;
import io.saasforge.expression.schema.ExpressionValueType;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class AviatorSafeV1FunctionRegistry {
    private final List<AviatorFunction> functions;
    private final Set<String> functionNames;

    public AviatorSafeV1FunctionRegistry() {
        this.functions = List.of(
                new AviatorIncludeFunction(),
                new AviatorContainsFunction(),
                new AviatorExistsFunction());
        LinkedHashSet<String> names = new LinkedHashSet<>();
        functions.forEach(function -> names.add(function.getName()));
        this.functionNames = java.util.Collections.unmodifiableSet(names);
    }

    public Set<ExpressionFunctionSignature> signatures() {
        var scalar = Set.of(ExpressionValueType.BOOLEAN,
                ExpressionValueType.NUMBER,
                ExpressionValueType.STRING);
        var anyValue = Set.of(ExpressionValueType.BOOLEAN,
                ExpressionValueType.NUMBER,
                ExpressionValueType.STRING,
                ExpressionValueType.LIST,
                ExpressionValueType.OBJECT);
        var text = Set.of(ExpressionValueType.STRING);
        return Set.of(
                new ExpressionFunctionSignature("include", List.of(
                        new ExpressionFunctionSignature.Parameter("sequence", Set.of(ExpressionValueType.LIST), scalar, false, "T"),
                        new ExpressionFunctionSignature.Parameter("candidate", scalar, Set.of(), false, "T")),
                        ExpectedResultType.BOOLEAN, true),
                new ExpressionFunctionSignature("contains", List.of(
                        new ExpressionFunctionSignature.Parameter("text", text, Set.of(), false, null),
                        new ExpressionFunctionSignature.Parameter("fragment", text, Set.of(), false, null)),
                        ExpectedResultType.BOOLEAN, true),
                new ExpressionFunctionSignature("exists", List.of(
                        new ExpressionFunctionSignature.Parameter("value", anyValue, scalar, true, null)),
                        ExpectedResultType.BOOLEAN, true));
    }

    Set<String> functionNames() {
        return functionNames;
    }

    void register(AviatorEvaluatorInstance evaluator) {
        Objects.requireNonNull(evaluator, "evaluator");
        functions.forEach(evaluator::addFunction);
    }
}
