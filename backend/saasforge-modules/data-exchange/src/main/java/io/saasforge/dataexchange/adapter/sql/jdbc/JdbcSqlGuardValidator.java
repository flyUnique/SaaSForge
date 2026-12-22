package io.saasforge.dataexchange.adapter.sql.jdbc;

import io.saasforge.dataexchange.application.port.SqlValidationResult;
import io.saasforge.dataexchange.application.security.DataScopeGuardProfile;
import io.saasforge.dataexchange.application.security.DataScopeGuardProfileRegistry;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract;
import io.saasforge.security.DataScopeType;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.BooleanValue;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.expression.JdbcNamedParameter;
import net.sf.jsqlparser.expression.operators.conditional.AndExpression;
import net.sf.jsqlparser.expression.operators.conditional.OrExpression;
import net.sf.jsqlparser.expression.operators.relational.EqualsTo;
import net.sf.jsqlparser.expression.operators.relational.InExpression;
import net.sf.jsqlparser.expression.operators.relational.ExpressionList;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.util.TablesNamesFinder;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

public final class JdbcSqlGuardValidator {

    private static final String VALIDATION_ERROR = "EXCHANGE_SQL_VALIDATION_FAILED";

    private final DataScopeGuardProfileRegistry profiles;
    private final SqlFromItemTraversal fromItems = new SqlFromItemTraversal();

    public JdbcSqlGuardValidator(DataScopeGuardProfileRegistry profiles) {
        this.profiles = Objects.requireNonNull(profiles, "profiles must not be null");
    }

    public SqlValidationResult validate(String sql, QuerySecurityScopeContract contract) {
        return validate(sql, contract, "POSTGRESQL");
    }

    public SqlValidationResult validate(String sql, QuerySecurityScopeContract contract, String databaseType) {
        Objects.requireNonNull(contract, "contract must not be null");
        try {
            if (contract.enforcementMode() != QueryScopeEnforcementMode.SQL_GUARD) {
                return rejected();
            }
            DataScopeGuardProfile profile = profiles.require(contract.guardProfileCode());
            if (!profile.supportedTypes().containsAll(contract.supportedDataScopeTypes())) {
                return rejected();
            }
            List<Statement> statements = CCJSqlParserUtil.parseStatements(sql);
            if (statements.size() != 1 || !(statements.getFirst() instanceof Select select)) {
                return rejected();
            }
            SelectInspector inspector = new SelectInspector();
            inspector.getTables((Statement) select);
            Set<String> seenProtectedRelations = new HashSet<>();
            for (PlainSelect plainSelect : inspector.selects()) {
                SqlFromItemTraversal.SelectScope scope = fromItems.inspect(plainSelect);
                if (!scope.safe()) {
                    return rejected();
                }
                for (SqlFromItemTraversal.RelationOccurrence occurrence
                        : scope.occurrences()) {
                    String relation = occurrence.relation();
                    if (!contract.protectedRelationsOrViews().contains(relation)) {
                        continue;
                    }
                    seenProtectedRelations.add(relation);
                    if (!isGuarded(
                            plainSelect.getWhere(),
                            occurrence.qualifier(),
                            contract.supportedDataScopeTypes(), databaseType
                    )) {
                        return rejected();
                    }
                }
            }
            if (!seenProtectedRelations.equals(Set.copyOf(contract.protectedRelationsOrViews()))) {
                return rejected();
            }
            return SqlValidationResult.accepted();
        } catch (RuntimeException | Error exception) {
            return rejected();
        } catch (Exception exception) {
            return rejected();
        }
    }

    private boolean isGuarded(
            Expression where,
            String qualifier,
            Set<DataScopeType> supportedTypes, String databaseType
    ) {
        List<Expression> conjuncts = new ArrayList<>();
        collectAnd(where, conjuncts);
        boolean tenantGuard = conjuncts.stream()
                .anyMatch(expression -> matchesColumnParameter(
                        expression,
                        qualifier,
                        "tenant_id",
                        "__tenantId"
                ));
        boolean ownershipGuard = conjuncts.stream()
                .anyMatch(expression -> matchesScopeUnion(expression, qualifier, supportedTypes, databaseType));
        return tenantGuard && ownershipGuard;
    }

    private boolean matchesScopeUnion(
            Expression expression,
            String qualifier,
            Set<DataScopeType> supportedTypes, String databaseType
    ) {
        List<Expression> branches = new ArrayList<>();
        collectOr(expression, branches);
        Set<DataScopeType> matched = new HashSet<>();
        for (Expression branch : branches) {
            DataScopeType type = matchingType(branch, qualifier, databaseType);
            if (type == null || !matched.add(type)) {
                return false;
            }
        }
        return branches.size() == supportedTypes.size() && matched.equals(supportedTypes);
    }

    private DataScopeType matchingType(Expression expression, String qualifier, String databaseType) {
        if (matchesBooleanParameter(expression, "__allScope")) {
            return DataScopeType.ALL;
        }
        if ("POSTGRESQL".equals(databaseType)
                ? matchesAnyArray(expression, qualifier, "org_id", "__orgIds")
                : matchesInList(expression, qualifier, "org_id", "__orgIds")) {
            return DataScopeType.DEPARTMENT;
        }
        if (matchesColumnParameter(expression, qualifier, "owner_id", "__principalId")) {
            return DataScopeType.SELF;
        }
        return null;
    }

    private boolean matchesBooleanParameter(Expression expression, String parameterName) {
        Expression value = unwrap(expression);
        if (!(value instanceof EqualsTo equalsTo)) {
            return false;
        }
        return (isNamedParameter(equalsTo.getLeftExpression(), parameterName)
                && isTrue(equalsTo.getRightExpression()))
                || (isNamedParameter(equalsTo.getRightExpression(), parameterName)
                && isTrue(equalsTo.getLeftExpression()));
    }

    private boolean matchesColumnParameter(
            Expression expression,
            String qualifier,
            String columnName,
            String parameterName
    ) {
        Expression value = unwrap(expression);
        if (!(value instanceof EqualsTo equalsTo)) {
            return false;
        }
        return (isQualifiedColumn(equalsTo.getLeftExpression(), qualifier, columnName)
                && isNamedParameter(equalsTo.getRightExpression(), parameterName))
                || (isQualifiedColumn(equalsTo.getRightExpression(), qualifier, columnName)
                && isNamedParameter(equalsTo.getLeftExpression(), parameterName));
    }

    private boolean matchesInList(Expression expression, String qualifier, String column, String parameter) {
        Expression value = unwrap(expression);
        if (!(value instanceof InExpression in) || in.isNot()
                || !isQualifiedColumn(in.getLeftExpression(), qualifier, column)) {
            return false;
        }
        Expression right = in.getRightExpression();
        return right instanceof ExpressionList<?> list && list.size() == 1
                && isNamedParameter(list.get(0), parameter);
    }

    private boolean matchesAnyArray(
            Expression expression,
            String qualifier,
            String columnName,
            String parameterName
    ) {
        Expression value = unwrap(expression);
        if (!(value instanceof EqualsTo equalsTo)) {
            return false;
        }
        return (isQualifiedColumn(equalsTo.getLeftExpression(), qualifier, columnName)
                && isAnyFunction(equalsTo.getRightExpression(), parameterName))
                || (isQualifiedColumn(equalsTo.getRightExpression(), qualifier, columnName)
                && isAnyFunction(equalsTo.getLeftExpression(), parameterName));
    }

    private boolean isAnyFunction(Expression expression, String parameterName) {
        Expression value = unwrap(expression);
        if (!(value instanceof Function function)
                || function.getName() == null
                || !"any".equals(function.getName().toLowerCase(Locale.ROOT))
                || function.getParameters() == null
                || function.getParameters().size() != 1) {
            return false;
        }
        return isNamedParameter(function.getParameters().get(0), parameterName);
    }

    private boolean isQualifiedColumn(
            Expression expression,
            String qualifier,
            String columnName
    ) {
        Expression value = unwrap(expression);
        if (!(value instanceof Column column) || !columnName.equals(column.getColumnName())) {
            return false;
        }
        Table table = column.getTable();
        return table != null && qualifier.equals(table.getName());
    }

    private boolean isNamedParameter(Expression expression, String name) {
        Expression value = unwrap(expression);
        return value instanceof JdbcNamedParameter parameter && name.equals(parameter.getName());
    }

    private boolean isTrue(Expression expression) {
        Expression value = unwrap(expression);
        return value instanceof BooleanValue booleanValue && booleanValue.getValue();
    }

    private void collectAnd(Expression expression, List<Expression> result) {
        Expression value = unwrap(expression);
        if (value instanceof AndExpression andExpression) {
            collectAnd(andExpression.getLeftExpression(), result);
            collectAnd(andExpression.getRightExpression(), result);
        } else if (value != null) {
            result.add(value);
        }
    }

    private void collectOr(Expression expression, List<Expression> result) {
        Expression value = unwrap(expression);
        if (value instanceof OrExpression orExpression) {
            collectOr(orExpression.getLeftExpression(), result);
            collectOr(orExpression.getRightExpression(), result);
        } else if (value != null) {
            result.add(value);
        }
    }

    private Expression unwrap(Expression expression) {
        Expression current = expression;
        while (current instanceof ExpressionList<?> values && values.size() == 1) {
            current = values.get(0);
        }
        return current;
    }

    private SqlValidationResult rejected() {
        return SqlValidationResult.rejected(VALIDATION_ERROR);
    }

    private static final class SelectInspector extends TablesNamesFinder<Void> {

        private final List<PlainSelect> selects = new ArrayList<>();

        @Override
        public <S> Void visit(PlainSelect plainSelect, S context) {
            selects.add(plainSelect);
            return super.visit(plainSelect, context);
        }

        List<PlainSelect> selects() {
            return List.copyOf(selects);
        }
    }
}
