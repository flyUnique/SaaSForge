package io.saasforge.expression.model;

import io.saasforge.expression.schema.ExpressionValueType;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/** A declared callable contract, including homogeneous-list type variables. */
public record ExpressionFunctionSignature(String name, List<Parameter> parameters,
        ExpectedResultType resultType, boolean pure) {
    public ExpressionFunctionSignature {
        if (name == null || !name.matches("[a-z][a-zA-Z0-9_.]{0,127}")) {
            throw new IllegalArgumentException("invalid expression function name");
        }
        parameters = List.copyOf(Objects.requireNonNull(parameters));
        if (parameters.size() > 32 || parameters.stream().map(Parameter::name).distinct().count() != parameters.size()) {
            throw new IllegalArgumentException("function parameters must be bounded and distinct");
        }
        Objects.requireNonNull(resultType);
    }

    public record Parameter(String name, Set<ExpressionValueType> types,
            Set<ExpressionValueType> elementTypes, boolean nullable, String typeVariable) {
        public Parameter {
            if (name == null || !name.matches("[a-z][a-zA-Z0-9_]{0,63}")) {
                throw new IllegalArgumentException("invalid function parameter name");
            }
            types = Set.copyOf(Objects.requireNonNull(types));
            elementTypes = Set.copyOf(Objects.requireNonNull(elementTypes));
            if (types.isEmpty() || types.contains(ExpressionValueType.NULL)
                    || types.contains(ExpressionValueType.LIST) != !elementTypes.isEmpty()
                    || elementTypes.contains(ExpressionValueType.NULL)
                    || typeVariable != null && !typeVariable.matches("[A-Z][A-Z0-9_]{0,15}")) {
                throw new IllegalArgumentException("invalid function parameter type");
            }
        }
    }
}
