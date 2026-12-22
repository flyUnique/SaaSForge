package io.saasforge.reporting.application.execution;

import io.saasforge.reporting.domain.formula.ReportAggregateOperation;
import io.saasforge.reporting.domain.formula.ReportFormulaException;
import io.saasforge.reporting.domain.formula.ReportScalar;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class ReportAggregateEvaluator {

    private static final MathContext MATH_CONTEXT = MathContext.DECIMAL128;

    public Accumulator accumulator(ReportAggregateOperation operation) {
        return new Accumulator(Objects.requireNonNull(operation, "operation"));
    }

    public static final class Accumulator {
        private final ReportAggregateOperation operation;
        private final Set<ReportScalar> distinct;
        private BigDecimal total = BigDecimal.ZERO;
        private long count;
        private ReportScalar selected;
        private ReportScalar error;

        private Accumulator(ReportAggregateOperation operation) {
            this.operation = operation;
            this.distinct = operation == ReportAggregateOperation.COUNT_DISTINCT ? new HashSet<>() : null;
        }

        public void add(ReportScalar value) {
            if (error != null) {
                return;
            }
            Objects.requireNonNull(value, "aggregate value");
            if (value instanceof ReportScalar.ErrorValue) {
                error = value;
                return;
            }
            if (value instanceof ReportScalar.NullValue) {
                return;
            }
            switch (operation) {
                case SUM, AVG -> {
                    if (value instanceof ReportScalar.NumberValue number) {
                        total = total.add(number.value(), MATH_CONTEXT);
                        count++;
                    } else {
                        error = typeError("number value required");
                    }
                }
                case COUNT -> count++;
                case COUNT_DISTINCT -> distinct.add(value);
                case MIN, MAX -> {
                    if (selected == null) {
                        selected = value;
                    } else {
                        Integer comparison = compare(selected, value);
                        if (comparison == null) {
                            error = typeError("aggregate values must have matching comparable types");
                        } else if (operation == ReportAggregateOperation.MIN ? comparison > 0 : comparison < 0) {
                            selected = value;
                        }
                    }
                }
            }
        }

        public ReportScalar result() {
            if (error != null) {
                return error;
            }
            return switch (operation) {
                case SUM -> new ReportScalar.NumberValue(total);
                case AVG -> count == 0 ? ReportScalar.nullValue()
                        : new ReportScalar.NumberValue(total.divide(BigDecimal.valueOf(count), MATH_CONTEXT));
                case COUNT -> new ReportScalar.NumberValue(BigDecimal.valueOf(count));
                case COUNT_DISTINCT -> new ReportScalar.NumberValue(BigDecimal.valueOf(distinct.size()));
                case MIN, MAX -> selected == null ? ReportScalar.nullValue() : selected;
            };
        }
    }

    public ReportScalar evaluate(ReportAggregateOperation operation, List<ReportScalar> values) {
        return evaluate(operation, values, () -> { });
    }

    public ReportScalar evaluate(ReportAggregateOperation operation, List<ReportScalar> values,
                                 ReportCancellationProbe cancellationProbe) {
        Objects.requireNonNull(operation, "operation");
        Objects.requireNonNull(values, "values");
        Objects.requireNonNull(cancellationProbe, "cancellationProbe");
        check(cancellationProbe);
        Accumulator accumulator = accumulator(operation);
        for (int index = 0; index < values.size(); index++) {
            accumulator.add(values.get(index));
            if (accumulator.error != null) {
                return accumulator.result();
            }
            checkEvery256(index, cancellationProbe);
        }
        return accumulator.result();
    }

    private static Integer compare(ReportScalar left, ReportScalar right) {
        if (left instanceof ReportScalar.NumberValue leftNumber && right instanceof ReportScalar.NumberValue rightNumber) {
            return leftNumber.value().compareTo(rightNumber.value());
        }
        if (left.type() != right.type()) {
            return null;
        }
        return switch (left) {
            case ReportScalar.TextValue leftText -> leftText.value().compareTo(((ReportScalar.TextValue) right).value());
            case ReportScalar.BooleanValue leftBoolean -> leftBoolean.value().compareTo(((ReportScalar.BooleanValue) right).value());
            case ReportScalar.DateValue leftDate -> leftDate.value().compareTo(((ReportScalar.DateValue) right).value());
            case ReportScalar.DateTimeValue leftDateTime -> leftDateTime.value().compareTo(((ReportScalar.DateTimeValue) right).value());
            default -> null;
        };
    }

    private static ReportScalar.ErrorValue typeError(String message) {
        return new ReportScalar.ErrorValue(ReportFormulaException.TYPE_ERROR, message);
    }

    private static void checkEvery256(int zeroBasedIndex, ReportCancellationProbe cancellationProbe) {
        if ((zeroBasedIndex + 1) % 256 == 0) {
            check(cancellationProbe);
        }
    }

    private static void check(ReportCancellationProbe cancellationProbe) {
        try {
            cancellationProbe.checkCancelled();
        } catch (ReportExecutionFailure failure) {
            throw failure;
        } catch (RuntimeException exception) {
            throw new ReportExecutionFailure("REPORT_EXECUTION_CANCELLED", exception.getMessage(), exception);
        }
    }
}
