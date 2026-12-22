package io.saasforge.dataexchange.adapter.sql.jdbc;

import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.JdbcNamedParameter;
import net.sf.jsqlparser.expression.operators.conditional.AndExpression;
import net.sf.jsqlparser.expression.operators.relational.EqualsTo;
import net.sf.jsqlparser.expression.operators.relational.ExpressionList;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.select.PlainSelect;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class TenantPredicateValidator {

    private static final String TENANT_COLUMN = "tenant_id";
    private static final String TENANT_PARAMETER = "__tenantId";
    private final SqlFromItemTraversal fromItems = new SqlFromItemTraversal();

    boolean isGuarded(List<PlainSelect> selects, Set<String> physicalRelations) {
        for (PlainSelect select : selects) {
            SqlFromItemTraversal.SelectScope scope = fromItems.inspect(select);
            if (!scope.safe()) {
                return false;
            }
            Set<String> requiredQualifiers = new HashSet<>();
            for (SqlFromItemTraversal.RelationOccurrence occurrence : scope.occurrences()) {
                if (physicalRelations.contains(occurrence.relation())) {
                    requiredQualifiers.add(occurrence.qualifier());
                }
            }
            if (requiredQualifiers.isEmpty()) {
                continue;
            }
            Set<String> guardedQualifiers = new HashSet<>();
            collectConjunctiveGuards(select.getWhere(), guardedQualifiers);
            if (!guardedQualifiers.containsAll(requiredQualifiers)) {
                return false;
            }
        }
        return true;
    }

    private void collectConjunctiveGuards(Expression expression, Set<String> qualifiers) {
        Expression unwrapped = unwrap(expression);
        if (unwrapped instanceof AndExpression andExpression) {
            collectConjunctiveGuards(andExpression.getLeftExpression(), qualifiers);
            collectConjunctiveGuards(andExpression.getRightExpression(), qualifiers);
            return;
        }
        if (unwrapped instanceof EqualsTo equalsTo) {
            String qualifier = guardedQualifier(
                    equalsTo.getLeftExpression(),
                    equalsTo.getRightExpression()
            );
            if (qualifier == null) {
                qualifier = guardedQualifier(
                        equalsTo.getRightExpression(),
                        equalsTo.getLeftExpression()
                );
            }
            if (qualifier != null) {
                qualifiers.add(qualifier);
            }
        }
    }

    private Expression unwrap(Expression expression) {
        Expression current = expression;
        while (current instanceof ExpressionList<?> list && list.size() == 1) {
            current = list.get(0);
        }
        return current;
    }

    private String guardedQualifier(Expression columnExpression, Expression parameterExpression) {
        if (!(columnExpression instanceof Column column)
                || !(parameterExpression instanceof JdbcNamedParameter parameter)) {
            return null;
        }
        Table table = column.getTable();
        if (!TENANT_COLUMN.equals(column.getColumnName())
                || table == null
                || table.getName() == null
                || table.getName().isBlank()
                || !TENANT_PARAMETER.equals(parameter.getName())) {
            return null;
        }
        return table.getName();
    }
}
