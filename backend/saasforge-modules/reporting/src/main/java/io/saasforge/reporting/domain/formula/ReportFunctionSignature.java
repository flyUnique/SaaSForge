package io.saasforge.reporting.domain.formula;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public record ReportFunctionSignature(int minimumArguments, int maximumArguments,
                                      ReportValueType returnType,
                                      List<ReportFunctionSignature.ArgumentContract> argumentContracts,
                                      ReportFunctionSignature.ReturnInference returnInference) {
    private static final Set<ReportValueType> SCALAR_TYPES = Set.of(
            ReportValueType.NULL,
            ReportValueType.NUMBER,
            ReportValueType.TEXT,
            ReportValueType.BOOLEAN,
            ReportValueType.DATE,
            ReportValueType.DATETIME
    );

    public ReportFunctionSignature {
        Objects.requireNonNull(returnInference, "returnInference");
        if (minimumArguments < 0 || maximumArguments < minimumArguments) {
            throw new IllegalArgumentException("invalid function argument bounds");
        }
        if (returnInference == ReturnInference.FIXED) {
            returnType = Objects.requireNonNull(returnType, "returnType");
        }
        argumentContracts = List.copyOf(Objects.requireNonNull(argumentContracts, "argumentContracts"));
        if (argumentContracts.isEmpty()) {
            throw new IllegalArgumentException("function signature requires at least one argument contract");
        }
        int inferredMinimum = argumentContracts.stream()
                .mapToInt(ArgumentContract::minimumArguments)
                .min()
                .orElseThrow();
        int inferredMaximum = argumentContracts.stream()
                .mapToInt(ArgumentContract::maximumArguments)
                .max()
                .orElseThrow();
        if (minimumArguments != inferredMinimum || maximumArguments != inferredMaximum) {
            throw new IllegalArgumentException("function argument bounds must match argument contracts");
        }
    }

    public static ReportFunctionSignature variadic(int minimumArguments, ReportValueType returnType) {
        return fixed(returnType, ArgumentContract.variadic(minimumArguments, SCALAR_TYPES));
    }

    public static ReportFunctionSignature fixed(ReportValueType returnType, ArgumentContract... argumentContracts) {
        return signature(ReturnInference.FIXED, returnType, argumentContracts);
    }

    public static ReportFunctionSignature inferred(ReturnInference returnInference, ArgumentContract... argumentContracts) {
        if (returnInference == ReturnInference.FIXED) {
            throw new IllegalArgumentException("use fixed for fixed return signatures");
        }
        return signature(returnInference, null, argumentContracts);
    }

    public static Set<ReportValueType> scalarTypes() {
        return SCALAR_TYPES;
    }

    public boolean acceptsArgumentCount(int argumentCount) {
        return argumentContracts.stream().anyMatch(contract -> contract.acceptsArgumentCount(argumentCount));
    }

    public boolean acceptsArgumentTypes(List<ReportValueType> argumentTypes) {
        Objects.requireNonNull(argumentTypes, "argumentTypes");
        return argumentContracts.stream().anyMatch(contract -> contract.acceptsArgumentTypes(argumentTypes));
    }

    private static ReportFunctionSignature signature(ReturnInference returnInference, ReportValueType returnType,
                                                     ArgumentContract... argumentContracts) {
        List<ArgumentContract> contracts = List.copyOf(Arrays.asList(argumentContracts));
        if (contracts.isEmpty()) {
            throw new IllegalArgumentException("function signature requires at least one argument contract");
        }
        int minimumArguments = contracts.stream().mapToInt(ArgumentContract::minimumArguments).min().orElseThrow();
        int maximumArguments = contracts.stream().mapToInt(ArgumentContract::maximumArguments).max().orElseThrow();
        return new ReportFunctionSignature(minimumArguments, maximumArguments, returnType, contracts, returnInference);
    }

    public enum ReturnInference {
        FIXED,
        IF_BRANCH,
        FIRST_NON_NULL_ARGUMENT,
        LOOKUP_VALUE
    }

    public record ArgumentContract(int minimumArguments, int maximumArguments,
                                   List<Set<ReportValueType>> positionalArgumentTypes,
                                   Set<ReportValueType> variadicArgumentTypes) {
        public ArgumentContract {
            if (minimumArguments < 0 || maximumArguments < minimumArguments) {
                throw new IllegalArgumentException("invalid argument contract bounds");
            }
            positionalArgumentTypes = Objects.requireNonNull(positionalArgumentTypes, "positionalArgumentTypes").stream()
                    .map(ArgumentContract::copyNonEmptyTypeSet)
                    .toList();
            variadicArgumentTypes = copyTypeSet(variadicArgumentTypes);
            if (variadicArgumentTypes.isEmpty() && minimumArguments != positionalArgumentTypes.size()) {
                throw new IllegalArgumentException("fixed argument contracts must declare every argument");
            }
            if (variadicArgumentTypes.isEmpty() && maximumArguments != positionalArgumentTypes.size()) {
                throw new IllegalArgumentException("fixed argument contracts must declare every argument");
            }
            if (!variadicArgumentTypes.isEmpty() && minimumArguments < positionalArgumentTypes.size()) {
                throw new IllegalArgumentException("variadic argument minimum cannot omit positional arguments");
            }
        }

        public static ArgumentContract exact(ReportValueType... argumentTypes) {
            return exact(Arrays.stream(argumentTypes).map(Set::of).toList());
        }

        public static ArgumentContract exact(List<Set<ReportValueType>> argumentTypes) {
            return new ArgumentContract(argumentTypes.size(), argumentTypes.size(), argumentTypes, Set.of());
        }

        public static ArgumentContract variadic(int minimumArguments, ReportValueType argumentType) {
            return variadic(minimumArguments, Set.of(argumentType));
        }

        public static ArgumentContract variadic(int minimumArguments, Set<ReportValueType> argumentTypes) {
            return variadic(minimumArguments, Integer.MAX_VALUE, argumentTypes);
        }

        public static ArgumentContract variadic(int minimumArguments, int maximumArguments,
                                                Set<ReportValueType> argumentTypes) {
            return new ArgumentContract(minimumArguments, maximumArguments, List.of(), argumentTypes);
        }

        public boolean acceptsArgumentCount(int argumentCount) {
            if (argumentCount < minimumArguments || argumentCount > maximumArguments) {
                return false;
            }
            if (argumentCount < positionalArgumentTypes.size()) {
                return false;
            }
            return !variadicArgumentTypes.isEmpty() || argumentCount == positionalArgumentTypes.size();
        }

        public boolean acceptsArgumentTypes(List<ReportValueType> argumentTypes) {
            if (!acceptsArgumentCount(argumentTypes.size())) {
                return false;
            }
            for (int index = 0; index < argumentTypes.size(); index++) {
                Set<ReportValueType> allowedTypes = index < positionalArgumentTypes.size()
                        ? positionalArgumentTypes.get(index)
                        : variadicArgumentTypes;
                if (!allowedTypes.contains(argumentTypes.get(index))) {
                    return false;
                }
            }
            return true;
        }

        private static Set<ReportValueType> copyNonEmptyTypeSet(Set<ReportValueType> argumentTypes) {
            Set<ReportValueType> copied = copyTypeSet(argumentTypes);
            if (copied.isEmpty()) {
                throw new IllegalArgumentException("argument type set must not be empty");
            }
            return copied;
        }

        private static Set<ReportValueType> copyTypeSet(Set<ReportValueType> argumentTypes) {
            return Set.copyOf(Objects.requireNonNull(argumentTypes, "argumentTypes"));
        }
    }
}
