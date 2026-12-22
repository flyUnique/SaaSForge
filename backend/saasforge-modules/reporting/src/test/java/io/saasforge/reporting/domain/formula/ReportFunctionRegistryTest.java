package io.saasforge.reporting.domain.formula;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportFunctionRegistryTest {

    private final ReportFunctionRegistry registry = BuiltInReportFunctions.createRegistry();

    @Test
    void registryContainsOnlyTheApprovedVersionedFunctions() {
        assertThat(registry.functionsByKey()).containsOnlyKeys(
                "ABS", "ROUND", "ROUND_EVEN", "CEILING", "FLOOR", "MIN", "MAX",
                "POWER", "SQRT", "MOD", "DIVIDE",
                "IF", "COALESCE", "AND", "OR", "NOT",
                "CONCAT", "TRIM", "UPPER", "LOWER",
                "LEFT", "RIGHT", "SUBSTRING", "LENGTH", "REPLACE",
                "DATE", "YEAR", "MONTH", "DAY", "DATE_DIFF", "TODAY", "NOW", "ADD_DAYS", "DATE_FORMAT",
                "NULLIF", "IS_NULL", "IS_ERROR",
                "SUM", "COUNT", "COUNT_DISTINCT", "AVG", "LOOKUP"
        );
        assertThat(registry.require("ROUND").version()).isEqualTo("v1");
        assertThat(registry.require("SUM").kind()).isEqualTo(ReportFunctionKind.AGGREGATE);
        assertThat(registry.require("MIN").kind()).isEqualTo(ReportFunctionKind.SCALAR_AND_AGGREGATE);
        assertThat(registry.require("LOOKUP").kind()).isEqualTo(ReportFunctionKind.LOOKUP);
        assertThat(registry.functionsByKey().values())
                .allMatch(ReportFunction::deterministic)
                .allMatch(function -> function.contentDigest().matches("[0-9a-f]{64}"));
    }

    @Test
    void registryRejectsDuplicateFunctionKeys() {
        ReportFunction function = registry.require("ABS");

        assertThatThrownBy(() -> new ReportFunctionRegistry(List.of(function, function)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("duplicate function key");
    }

    @Test
    void builtInSignaturesDeclareExactCompilerContracts() {
        assertThat(registry.require("ROUND").signature().argumentContracts()).containsExactly(
                contract(1, 1, List.of(Set.of(ReportValueType.NUMBER)), Set.of()),
                contract(2, 2, List.of(Set.of(ReportValueType.NUMBER), Set.of(ReportValueType.NUMBER)), Set.of())
        );
        assertThat(registry.require("ROUND").signature().returnInference())
                .isEqualTo(ReportFunctionSignature.ReturnInference.FIXED);
        assertThat(registry.require("ROUND").signature().returnType()).isEqualTo(ReportValueType.NUMBER);

        assertThat(registry.require("DATE").signature().argumentContracts()).containsExactly(
                contract(1, 1, List.of(Set.of(ReportValueType.DATE, ReportValueType.DATETIME)), Set.of()),
                contract(3, 3, List.of(
                        Set.of(ReportValueType.NUMBER),
                        Set.of(ReportValueType.NUMBER),
                        Set.of(ReportValueType.NUMBER)), Set.of())
        );
        assertThat(registry.require("DATE").signature().returnType()).isEqualTo(ReportValueType.DATE);

        assertThat(registry.require("DATE_DIFF").signature().argumentContracts()).containsExactly(
                contract(3, 3, List.of(
                        Set.of(ReportValueType.DATE, ReportValueType.DATETIME),
                        Set.of(ReportValueType.DATE, ReportValueType.DATETIME),
                        Set.of(ReportValueType.TEXT)), Set.of())
        );
        assertThat(registry.require("DATE_DIFF").signature().returnType()).isEqualTo(ReportValueType.NUMBER);

        assertThat(registry.require("IF").signature().argumentContracts()).containsExactly(
                contract(3, 3, List.of(Set.of(ReportValueType.BOOLEAN), scalarTypes(), scalarTypes()), Set.of())
        );
        assertThat(registry.require("IF").signature().returnInference())
                .isEqualTo(ReportFunctionSignature.ReturnInference.IF_BRANCH);
        assertThat(registry.require("IF").signature().returnType()).isNull();

        assertThat(registry.require("COALESCE").signature().argumentContracts()).containsExactly(
                contract(1, Integer.MAX_VALUE, List.of(), scalarTypes())
        );
        assertThat(registry.require("COALESCE").signature().returnInference())
                .isEqualTo(ReportFunctionSignature.ReturnInference.FIRST_NON_NULL_ARGUMENT);
        assertThat(registry.require("COALESCE").signature().returnType()).isNull();

        assertThat(registry.require("AND").signature().argumentContracts()).containsExactly(
                contract(1, Integer.MAX_VALUE, List.of(), Set.of(ReportValueType.BOOLEAN))
        );
        assertThat(registry.require("OR").signature().argumentContracts()).containsExactly(
                contract(1, Integer.MAX_VALUE, List.of(), Set.of(ReportValueType.BOOLEAN))
        );

        assertThat(registry.require("SUM").signature().argumentContracts()).containsExactly(
                contract(1, Integer.MAX_VALUE, List.of(), Set.of(ReportValueType.NUMBER))
        );
        assertThat(registry.require("SUM").signature().returnType()).isEqualTo(ReportValueType.NUMBER);

        assertThat(registry.require("LOOKUP").signature().argumentContracts()).containsExactly(
                contract(4, 4, List.of(
                        Set.of(ReportValueType.TEXT),
                        Set.of(ReportValueType.TEXT),
                        Set.of(ReportValueType.TEXT),
                        scalarTypes()), Set.of()),
                contract(5, 5, List.of(
                        Set.of(ReportValueType.TEXT),
                        Set.of(ReportValueType.TEXT),
                        Set.of(ReportValueType.TEXT),
                        scalarTypes(),
                        scalarTypes()), Set.of())
        );
        assertThat(registry.require("LOOKUP").signature().returnInference())
                .isEqualTo(ReportFunctionSignature.ReturnInference.LOOKUP_VALUE);
        assertThat(registry.require("LOOKUP").signature().returnType()).isNull();
    }

    @Test
    void registryExposesAnImmutableSortedMap() {
        assertThat(registry.functionsByKey().keySet()).containsExactlyElementsOf(
                registry.functionsByKey().keySet().stream().sorted().toList());
        assertThatThrownBy(() -> registry.functionsByKey().clear())
                .isInstanceOf(RuntimeException.class);
    }

    private static ReportFunctionSignature.ArgumentContract contract(int minimumArguments, int maximumArguments,
                                                                     List<Set<ReportValueType>> positionalArgumentTypes,
                                                                     Set<ReportValueType> variadicArgumentTypes) {
        return new ReportFunctionSignature.ArgumentContract(minimumArguments, maximumArguments,
                positionalArgumentTypes, variadicArgumentTypes);
    }

    private static Set<ReportValueType> scalarTypes() {
        return Set.of(ReportValueType.NULL, ReportValueType.NUMBER, ReportValueType.TEXT,
                ReportValueType.BOOLEAN, ReportValueType.DATE, ReportValueType.DATETIME);
    }
}
