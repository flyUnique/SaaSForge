package io.saasforge.reporting.domain.formula;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiFunction;

public final class BuiltInReportFunctions {
    private static final MathContext MATH_CONTEXT = MathContext.DECIMAL128;
    private static final Set<ReportFunctionScope> ALL_SCOPES = Set.copyOf(EnumSet.allOf(ReportFunctionScope.class));
    private static final Set<ReportValueType> SCALAR_TYPES = ReportFunctionSignature.scalarTypes();
    private static final Set<ReportValueType> SCALAR_OR_ERROR_TYPES;
    private static final Set<ReportValueType> DATE_OR_DATETIME = Set.of(ReportValueType.DATE, ReportValueType.DATETIME);

    static {
        EnumSet<ReportValueType> types = EnumSet.copyOf(SCALAR_TYPES);
        types.add(ReportValueType.ERROR);
        SCALAR_OR_ERROR_TYPES = Set.copyOf(types);
    }

    private BuiltInReportFunctions() {
    }

    public static ReportFunctionRegistry createRegistry() {
        List<ReportFunction> functions = new ArrayList<>();
        functions.add(scalar("ABS", fixed(ReportValueType.NUMBER, exact(ReportValueType.NUMBER)),
                (a, c) -> number(a, 0).abs()));
        functions.add(scalar("ROUND", fixed(ReportValueType.NUMBER,
                exact(ReportValueType.NUMBER),
                exact(ReportValueType.NUMBER, ReportValueType.NUMBER)),
                (a, c) -> number(a, 0).setScale(a.size() == 2 ? integer(a, 1) : 0, RoundingMode.HALF_UP)));
        functions.add(scalar("ROUND_EVEN", fixed(ReportValueType.NUMBER,
                exact(ReportValueType.NUMBER), exact(ReportValueType.NUMBER, ReportValueType.NUMBER)),
                (a, c) -> number(a, 0).setScale(a.size() == 2 ? integer(a, 1) : 0, RoundingMode.HALF_EVEN)));
        functions.add(scalar("CEILING", fixed(ReportValueType.NUMBER, exact(ReportValueType.NUMBER)),
                (a, c) -> number(a, 0).setScale(0, RoundingMode.CEILING)));
        functions.add(scalar("FLOOR", fixed(ReportValueType.NUMBER, exact(ReportValueType.NUMBER)),
                (a, c) -> number(a, 0).setScale(0, RoundingMode.FLOOR)));
        functions.add(scalar("POWER", fixed(ReportValueType.NUMBER,
                exact(ReportValueType.NUMBER, ReportValueType.NUMBER)),
                (a, c) -> BigDecimal.valueOf(Math.pow(number(a, 0).doubleValue(), number(a, 1).doubleValue()))));
        functions.add(scalar("SQRT", fixed(ReportValueType.NUMBER, exact(ReportValueType.NUMBER)),
                (a, c) -> BigDecimal.valueOf(Math.sqrt(number(a, 0).doubleValue()))));
        functions.add(scalar("MOD", fixed(ReportValueType.NUMBER,
                exact(ReportValueType.NUMBER, ReportValueType.NUMBER)),
                (a, c) -> number(a, 0).remainder(number(a, 1), MATH_CONTEXT)));
        functions.add(scalar("DIVIDE", fixed(ReportValueType.NUMBER,
                exact(ReportValueType.NUMBER, ReportValueType.NUMBER)),
                (a, c) -> number(a, 0).divide(number(a, 1), MATH_CONTEXT)));
        functions.add(scalar("MIN", fixed(ReportValueType.NUMBER, variadic(1, ReportValueType.NUMBER)),
                (a, c) -> extremum(a, true), ReportFunctionKind.SCALAR_AND_AGGREGATE));
        functions.add(scalar("MAX", fixed(ReportValueType.NUMBER, variadic(1, ReportValueType.NUMBER)),
                (a, c) -> extremum(a, false), ReportFunctionKind.SCALAR_AND_AGGREGATE));
        functions.add(scalar("IF", inferred(ReportFunctionSignature.ReturnInference.IF_BRANCH,
                exact(List.of(Set.of(ReportValueType.BOOLEAN), SCALAR_TYPES, SCALAR_TYPES))), BuiltInReportFunctions::compiledOnly));
        functions.add(scalar("COALESCE", inferred(ReportFunctionSignature.ReturnInference.FIRST_NON_NULL_ARGUMENT,
                variadic(1, SCALAR_TYPES)), BuiltInReportFunctions::compiledOnly));
        functions.add(scalar("AND", fixed(ReportValueType.BOOLEAN, variadic(1, ReportValueType.BOOLEAN)),
                BuiltInReportFunctions::compiledOnly));
        functions.add(scalar("OR", fixed(ReportValueType.BOOLEAN, variadic(1, ReportValueType.BOOLEAN)),
                BuiltInReportFunctions::compiledOnly));
        functions.add(scalar("NOT", fixed(ReportValueType.BOOLEAN, exact(ReportValueType.BOOLEAN)), (a, c) -> !bool(a, 0)));
        functions.add(scalar("CONCAT", fixed(ReportValueType.TEXT, variadic(1, ReportValueType.TEXT)),
                (a, c) -> a.stream().map(BuiltInReportFunctions::text).reduce("", String::concat)));
        functions.add(scalar("TRIM", fixed(ReportValueType.TEXT, exact(ReportValueType.TEXT)), (a, c) -> text(a.getFirst()).trim()));
        functions.add(scalar("UPPER", fixed(ReportValueType.TEXT, exact(ReportValueType.TEXT)), (a, c) -> text(a.getFirst()).toUpperCase(c.locale())));
        functions.add(scalar("LOWER", fixed(ReportValueType.TEXT, exact(ReportValueType.TEXT)), (a, c) -> text(a.getFirst()).toLowerCase(c.locale())));
        functions.add(scalar("LEFT", fixed(ReportValueType.TEXT, exact(ReportValueType.TEXT, ReportValueType.NUMBER)),
                (a, c) -> left(text(a.getFirst()), integer(a, 1))));
        functions.add(scalar("RIGHT", fixed(ReportValueType.TEXT, exact(ReportValueType.TEXT, ReportValueType.NUMBER)),
                (a, c) -> right(text(a.getFirst()), integer(a, 1))));
        functions.add(scalar("SUBSTRING", fixed(ReportValueType.TEXT,
                exact(ReportValueType.TEXT, ReportValueType.NUMBER, ReportValueType.NUMBER)),
                (a, c) -> substring(text(a.getFirst()), integer(a, 1), integer(a, 2))));
        functions.add(scalar("LENGTH", fixed(ReportValueType.NUMBER, exact(ReportValueType.TEXT)),
                (a, c) -> BigDecimal.valueOf(text(a.getFirst()).length())));
        functions.add(scalar("REPLACE", fixed(ReportValueType.TEXT,
                exact(ReportValueType.TEXT, ReportValueType.TEXT, ReportValueType.TEXT)),
                (a, c) -> text(a.getFirst()).replace(text(a.get(1)), text(a.get(2)))));
        functions.add(scalar("DATE", fixed(ReportValueType.DATE,
                exact(List.of(DATE_OR_DATETIME)),
                exact(ReportValueType.NUMBER, ReportValueType.NUMBER, ReportValueType.NUMBER)), (a, c) -> date(a, c)));
        functions.add(scalar("YEAR", fixed(ReportValueType.NUMBER, exact(List.of(DATE_OR_DATETIME))),
                (a, c) -> BigDecimal.valueOf(asDate(a.getFirst(), c.zoneId()).getYear())));
        functions.add(scalar("MONTH", fixed(ReportValueType.NUMBER, exact(List.of(DATE_OR_DATETIME))),
                (a, c) -> BigDecimal.valueOf(asDate(a.getFirst(), c.zoneId()).getMonthValue())));
        functions.add(scalar("DAY", fixed(ReportValueType.NUMBER, exact(List.of(DATE_OR_DATETIME))),
                (a, c) -> BigDecimal.valueOf(asDate(a.getFirst(), c.zoneId()).getDayOfMonth())));
        functions.add(scalar("DATE_DIFF", fixed(ReportValueType.NUMBER,
                exact(List.of(DATE_OR_DATETIME, DATE_OR_DATETIME, Set.of(ReportValueType.TEXT)))), (a, c) ->
                BigDecimal.valueOf(dateDiff(a, c.zoneId()))));
        functions.add(scalar("TODAY", fixed(ReportValueType.DATE, exact(List.of())), (a, c) ->
                LocalDate.ofInstant(c.executionInstant(), c.zoneId())));
        functions.add(scalar("NOW", fixed(ReportValueType.DATETIME, exact(List.of())),
                (a, c) -> c.executionInstant()));
        functions.add(scalar("ADD_DAYS", fixed(ReportValueType.DATE,
                exact(List.of(DATE_OR_DATETIME, Set.of(ReportValueType.NUMBER)))), (a, c) ->
                asDate(a.getFirst(), c.zoneId()).plusDays(integer(a, 1))));
        functions.add(scalar("DATE_FORMAT", fixed(ReportValueType.TEXT,
                exact(List.of(DATE_OR_DATETIME, Set.of(ReportValueType.TEXT)))), (a, c) ->
                dateFormat(a.getFirst(), text(a.get(1)), c.zoneId())));
        functions.add(scalar("NULLIF", inferred(ReportFunctionSignature.ReturnInference.FIRST_NON_NULL_ARGUMENT,
                exact(List.of(SCALAR_TYPES, SCALAR_TYPES))), BuiltInReportFunctions::compiledOnly));
        functions.add(scalar("IS_NULL", fixed(ReportValueType.BOOLEAN, exact(List.of(SCALAR_OR_ERROR_TYPES))),
                BuiltInReportFunctions::compiledOnly));
        functions.add(scalar("IS_ERROR", fixed(ReportValueType.BOOLEAN, exact(List.of(SCALAR_OR_ERROR_TYPES))),
                BuiltInReportFunctions::compiledOnly));
        functions.add(compiled("SUM", ReportFunctionKind.AGGREGATE,
                fixed(ReportValueType.NUMBER, variadic(1, ReportValueType.NUMBER))));
        functions.add(compiled("COUNT", ReportFunctionKind.AGGREGATE,
                fixed(ReportValueType.NUMBER, variadic(1, SCALAR_TYPES))));
        functions.add(compiled("COUNT_DISTINCT", ReportFunctionKind.AGGREGATE,
                fixed(ReportValueType.NUMBER, variadic(1, SCALAR_TYPES))));
        functions.add(compiled("AVG", ReportFunctionKind.AGGREGATE,
                fixed(ReportValueType.NUMBER, variadic(1, ReportValueType.NUMBER))));
        functions.add(compiled("LOOKUP", ReportFunctionKind.LOOKUP,
                inferred(ReportFunctionSignature.ReturnInference.LOOKUP_VALUE,
                        exact(List.of(Set.of(ReportValueType.TEXT), Set.of(ReportValueType.TEXT),
                                Set.of(ReportValueType.TEXT), SCALAR_TYPES)),
                        exact(List.of(Set.of(ReportValueType.TEXT), Set.of(ReportValueType.TEXT),
                                Set.of(ReportValueType.TEXT), SCALAR_TYPES, SCALAR_TYPES)))));
        return new ReportFunctionRegistry(functions);
    }

    private static ReportFunction scalar(String key, ReportFunctionSignature signature,
                                         BiFunction<List<ReportScalar>, ReportEvaluationContext, Object> evaluator) {
        return scalar(key, signature, evaluator, ReportFunctionKind.SCALAR);
    }

    private static ReportFunction scalar(String key, ReportFunctionSignature signature,
                                         BiFunction<List<ReportScalar>, ReportEvaluationContext, Object> evaluator,
                                         ReportFunctionKind kind) {
        return new BuiltInFunction(key, kind, signature, evaluator);
    }

    private static ReportFunction compiled(String key, ReportFunctionKind kind, ReportFunctionSignature signature) {
        return new BuiltInFunction(key, kind, signature,
                (arguments, context) -> compiledOnly(arguments, context));
    }

    private static ReportFunctionSignature fixed(ReportValueType returnType,
                                                 ReportFunctionSignature.ArgumentContract... argumentContracts) {
        return ReportFunctionSignature.fixed(returnType, argumentContracts);
    }

    private static ReportFunctionSignature inferred(ReportFunctionSignature.ReturnInference returnInference,
                                                    ReportFunctionSignature.ArgumentContract... argumentContracts) {
        return ReportFunctionSignature.inferred(returnInference, argumentContracts);
    }

    private static ReportFunctionSignature.ArgumentContract exact(ReportValueType... argumentTypes) {
        return ReportFunctionSignature.ArgumentContract.exact(argumentTypes);
    }

    private static ReportFunctionSignature.ArgumentContract exact(List<Set<ReportValueType>> argumentTypes) {
        return ReportFunctionSignature.ArgumentContract.exact(argumentTypes);
    }

    private static ReportFunctionSignature.ArgumentContract variadic(int minimumArguments, ReportValueType argumentType) {
        return ReportFunctionSignature.ArgumentContract.variadic(minimumArguments, argumentType);
    }

    private static ReportFunctionSignature.ArgumentContract variadic(int minimumArguments, Set<ReportValueType> argumentTypes) {
        return ReportFunctionSignature.ArgumentContract.variadic(minimumArguments, argumentTypes);
    }

    private static Object compiledOnly(List<ReportScalar> arguments, ReportEvaluationContext context) {
        throw new ReportFormulaException("function must be compiled into a plan node");
    }

    private static BigDecimal number(List<ReportScalar> arguments, int index) {
        return number(arguments.get(index));
    }

    private static BigDecimal number(ReportScalar value) {
        if (value instanceof ReportScalar.NumberValue number) return number.value();
        throw new ReportFormulaException("number argument required");
    }

    private static int integer(List<ReportScalar> arguments, int index) {
        try {
            return number(arguments, index).intValueExact();
        } catch (ArithmeticException exception) {
            throw new ReportFormulaException("integer argument required");
        }
    }

    private static boolean bool(List<ReportScalar> arguments, int index) {
        if (arguments.get(index) instanceof ReportScalar.BooleanValue value) return value.value();
        throw new ReportFormulaException("boolean argument required");
    }

    private static String text(ReportScalar value) {
        if (value instanceof ReportScalar.TextValue text) return text.value();
        throw new ReportFormulaException("text argument required");
    }

    private static BigDecimal extremum(List<ReportScalar> arguments, boolean minimum) {
        return arguments.stream().map(BuiltInReportFunctions::number)
                .reduce((left, right) -> (minimum ? left.compareTo(right) <= 0 : left.compareTo(right) >= 0) ? left : right)
                .orElseThrow(() -> new ReportFormulaException("at least one argument is required"));
    }

    private static LocalDate date(List<ReportScalar> arguments, ReportEvaluationContext context) {
        if (arguments.size() == 1) return asDate(arguments.getFirst(), context.zoneId());
        if (arguments.size() == 3) return LocalDate.of(integer(arguments, 0), integer(arguments, 1), integer(arguments, 2));
        throw new ReportFormulaException("DATE requires one date value or year, month and day");
    }

    private static LocalDate asDate(ReportScalar value, ZoneId zoneId) {
        if (value instanceof ReportScalar.DateValue date) return date.value();
        if (value instanceof ReportScalar.DateTimeValue dateTime) return dateTime.value().atZone(zoneId).toLocalDate();
        throw new ReportFormulaException("date or datetime argument required");
    }

    private static long dateDiff(List<ReportScalar> arguments, ZoneId zoneId) {
        if (!"DAY".equals(text(arguments.get(2)))) throw new ReportFormulaException("DATE_DIFF unit must be DAY");
        return ChronoUnit.DAYS.between(asDate(arguments.getFirst(), zoneId), asDate(arguments.get(1), zoneId));
    }

    private static String left(String text, int length) {
        if (length < 0) throw new ReportFormulaException("LEFT length must not be negative");
        return text.substring(0, Math.min(length, text.length()));
    }

    private static String right(String text, int length) {
        if (length < 0) throw new ReportFormulaException("RIGHT length must not be negative");
        return text.substring(Math.max(0, text.length() - length));
    }

    private static String substring(String text, int start, int length) {
        if (start < 1) throw new ReportFormulaException("SUBSTRING start is one-based");
        if (length < 0) throw new ReportFormulaException("SUBSTRING length must not be negative");
        int begin = Math.min(start - 1, text.length());
        int end = Math.min(begin + length, text.length());
        return text.substring(begin, end);
    }

    private static String dateFormat(ReportScalar value, String pattern, ZoneId zoneId) {
        DateTimeFormatter formatter = DateTimeFormatter.ofPattern(pattern);
        if (value instanceof ReportScalar.DateValue date) {
            return formatter.format(date.value());
        }
        if (value instanceof ReportScalar.DateTimeValue dateTime) {
            Instant instant = dateTime.value();
            return formatter.format(instant.atZone(zoneId));
        }
        throw new ReportFormulaException("date or datetime argument required");
    }

    private record BuiltInFunction(String functionKey, ReportFunctionKind kind, ReportFunctionSignature signature,
                                   BiFunction<List<ReportScalar>, ReportEvaluationContext, Object> delegate) implements ReportFunction {
        @Override public String version() { return "v1"; }
        @Override public String contentDigest() { return digest(functionKey); }
        @Override public Set<ReportFunctionScope> allowedScopes() { return ALL_SCOPES; }
        @Override public boolean deterministic() { return true; }
        @Override public ReportScalar evaluate(List<ReportScalar> arguments, ReportEvaluationContext context) {
            Object value = delegate.apply(arguments, context);
            return ReportScalar.fromUntyped(value);
        }
        private static String digest(String key) {
            return switch (key) {
                case "ABS" -> "ca95043b3efad6724ab36d98cc4427830da9420687221c4005841b59a95bcb6d";
                case "ROUND" -> "dfda66489fb758632b747b1b004735849960a607a5b69f69bf6255c3a07712a5";
                case "ROUND_EVEN" -> "933b71e2f074659dea601c505b57da1547776590ca22905287f58ab7614a9f4e";
                case "CEILING" -> "61498315369e8fcc866944cfc3f75dc944158d61d74fc6580d78ebb3bf367301";
                case "FLOOR" -> "c6c72cc920180753f6def39e38f44e91aef7843b23c7f033de3d3020807edc80";
                case "POWER" -> "36603f1d0a2376c7faea85f7c5e720237e565f29ee77151cc20b9dbb64db1cdb";
                case "SQRT" -> "dfc012c6cf55d91fb95ed2666a6a8acb784dfe1f412f41258c83c3c9617ad2a8";
                case "MOD" -> "a1b44f603b12a68b3258e509cd5983a751a161ac1a356d69b192a97943a04d44";
                case "DIVIDE" -> "e9a430b02a7a63c485c182804d22923415c68dfef386a69ec17c43a75bb9d5d2";
                case "MIN" -> "266d4d9c582a3037a367d6e0638876bd6732626352299ed626629211db7a1ddb";
                case "MAX" -> "1d74beb15bf87c957997fdbe358853a7cb8b01639927d02d366ede7acd842d88";
                case "IF" -> "0c2a9d971dc40e1510388dc2ee1070d83cb6c1265f0279bab22945287cb3c71a";
                case "COALESCE" -> "5a972d626fe7651b4e1ef5c7393001ecf6f3782576ac2be3c53fe0a2869ace63";
                case "AND" -> "8be6290da851154472a1e8880c136e0fa0246e20008960d4e92c49691be0008e";
                case "OR" -> "59822d0799d2c170320760077fbf5ba33a610f7a1d8eb171054c0cc5da0aa563";
                case "NOT" -> "a67c719a9bd1de6c6408a871753be9cbeba13adfa331f20ea91f4662179b0da7";
                case "CONCAT" -> "0111985a9d26d0459dd988ac096bd1956676fe2637bb30b0dc98d457884d6bfa";
                case "TRIM" -> "be05e9d5c13b74f470ec0d6a10623267b92dfb19eabbfc6cfbe4ef7c10d56771";
                case "UPPER" -> "d35674f8bc1406e93a58d437ea38e1d1d125b1ee72d61291d2f1415b1b4da298";
                case "LOWER" -> "a24ddb841602837c6a4199cadafbf2add7b3b4caf8423f8094751d654ea43a6e";
                case "LEFT" -> "09876399c27f39de8f2db0c8f9217554f4d2f3ed5bb33eb3450414fbda271dcf";
                case "RIGHT" -> "07208a6c88ab4f4cf1c9edb511a025280f6c54a6d3925216add37c7f7ee72111";
                case "SUBSTRING" -> "081aa2aee2824dc457e019f0c7e82f6e8c3d656c1735aa356208252228c7a8a4";
                case "LENGTH" -> "e68c8c7406eb67564fc1445f94e27c049163f2940c967090151eca7315667ff5";
                case "REPLACE" -> "f696215c2ec97cf7e3d33c5a904f70d0197e792cecf8083e89e8e1999399940c";
                case "DATE" -> "4cd4ff3af59629e658a6fde1e47d03af3c76062243412de44303fe9c879ac632";
                case "YEAR" -> "8f51165ab4dbc12a40be1ee436d43c563e99a2d2084e76fcb8fab0e66cbb7d39";
                case "MONTH" -> "83508925ead3b1501582b4c43ca8dbe88588418d6c5f5aee6d03fb51d405501e";
                case "DAY" -> "80c903681d54596b5ba3e236df74d889addf4fe3d7d86881285d9f610e6af8c4";
                case "DATE_DIFF" -> "562922a2f4d90ba82e3d5e92c339b840db7941f8a24595482d0ed561c8ba34c9";
                case "TODAY" -> "4bc65b2f7c88a4f8280ed97e7265599a9197b7bf60b3f8084192a8fb22dc7bb4";
                case "NOW" -> "80af8f1ee83fe470de6d7942ca946751c1610623b66bb6e2c0f7ecb5ff15fe90";
                case "ADD_DAYS" -> "09532e0f3f5294fdfcfcb9070c01af7bebf60f27e4191d8555794f5ed5f26a15";
                case "DATE_FORMAT" -> "47d7a1c7181110bb0d789cc19b979b3281d299c2d1d4d7f81a0bd1318e37cdd9";
                case "NULLIF" -> "1cd8a4bb752ff33aa3567e9b3db50c78c68e99e40808e76b4d53423aaf46af7d";
                case "IS_NULL" -> "52829ef3def21a65d50245a75135bab4f8537433162666c22bb82df3bb533ab4";
                case "IS_ERROR" -> "61b5b20d48a9f934071618616648d59d809a7ae18f0719d7e161951e6497ba1d";
                case "SUM" -> "a3d43b9b59d852b674349b48fe4090e917ba8e5df831b475524ff0b76312bb8c";
                case "COUNT" -> "edb8bc0c78df44ee2fbee2f742f2b7898a280764e0d83e46735f25085fcfc5e1";
                case "COUNT_DISTINCT" -> "b331752f9f60f6ddfe8df42971ca6a44b3d1c19d15bbd5cfb569abbff5b6decb";
                case "AVG" -> "f8ca029740c95ee1aad2f5200753d2b3ee235ee13396fc7ac11b5b4f0f2141fe";
                case "LOOKUP" -> "f7f69c3f3f9893004263ffb1d33a4458b21f237741c98157d07bc9ba434d5d2d";
                default -> throw new IllegalArgumentException("unknown built-in function: " + key);
            };
        }
    }
}
