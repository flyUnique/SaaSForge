package io.saasforge.dataexchange.adapter.sql.jdbc;

import net.sf.jsqlparser.expression.Alias;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.select.FromItem;
import net.sf.jsqlparser.statement.select.Join;
import net.sf.jsqlparser.statement.select.LateralSubSelect;
import net.sf.jsqlparser.statement.select.ParenthesedFromItem;
import net.sf.jsqlparser.statement.select.ParenthesedSelect;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.SetOperationList;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

final class SqlFromItemTraversal {

    private static final int POSTGRES_IDENTIFIER_LIMIT = 63;

    SelectScope inspect(PlainSelect select) {
        State state = new State();
        if (select.getLateralViews() != null && !select.getLateralViews().isEmpty()) {
            state.safe = false;
        }
        inspect(select.getFromItem(), state);
        inspect(select.getJoins(), state);
        return new SelectScope(List.copyOf(state.occurrences), state.safe);
    }

    private void inspect(List<Join> joins, State state) {
        if (joins == null) {
            return;
        }
        for (Join join : joins) {
            if (join == null || join.getRightItem() == null) {
                state.safe = false;
                continue;
            }
            inspect(join.getRightItem(), state);
        }
    }

    private void inspect(FromItem item, State state) {
        if (item == null) {
            return;
        }
        if (item.getPivot() != null || item.getUnPivot() != null) {
            state.safe = false;
            return;
        }
        if (item instanceof Table table) {
            inspectTable(table, state);
            return;
        }
        if (item instanceof ParenthesedFromItem parenthesed) {
            if (parenthesed.getAlias() != null || parenthesed.getFromItem() == null) {
                state.safe = false;
                return;
            }
            inspect(parenthesed.getFromItem(), state);
            inspect(parenthesed.getJoins(), state);
            return;
        }
        if (item instanceof ParenthesedSelect parenthesedSelect) {
            if (parenthesedSelect instanceof LateralSubSelect
                    || !supportedNestedSelect(parenthesedSelect.getSelect())
                    || !registerAlias(parenthesedSelect.getAlias(), state)) {
                state.safe = false;
            }
            return;
        }
        state.safe = false;
    }

    private void inspectTable(Table table, State state) {
        String relation = table.getFullyQualifiedName();
        String qualifier = table.getAlias() == null
                ? table.getName()
                : table.getAlias().getName();
        if (relation == null
                || relation.isBlank()
                || !validAlias(qualifier)
                || !state.aliases.add(normalizedAlias(qualifier))) {
            state.safe = false;
            return;
        }
        state.occurrences.add(new RelationOccurrence(relation, qualifier));
    }

    private boolean registerAlias(Alias alias, State state) {
        return alias != null
                && validAlias(alias.getName())
                && state.aliases.add(normalizedAlias(alias.getName()));
    }

    private boolean validAlias(String alias) {
        if (alias == null
                || alias.isBlank()
                || alias.length() > POSTGRES_IDENTIFIER_LIMIT
                || !alias.equals(alias.toLowerCase(Locale.ROOT))
                || alias.charAt(0) < 'a'
                || alias.charAt(0) > 'z') {
            return false;
        }
        for (int index = 1; index < alias.length(); index++) {
            char current = alias.charAt(index);
            if (!((current >= 'a' && current <= 'z')
                    || (current >= '0' && current <= '9')
                    || current == '_')) {
                return false;
            }
        }
        return true;
    }

    private String normalizedAlias(String alias) {
        return alias.toLowerCase(Locale.ROOT);
    }

    private boolean supportedNestedSelect(Select select) {
        if (select instanceof PlainSelect) {
            return true;
        }
        if (select instanceof SetOperationList operations) {
            return operations.getSelects() != null
                    && !operations.getSelects().isEmpty()
                    && operations.getSelects().stream().allMatch(this::supportedNestedSelect);
        }
        return select instanceof ParenthesedSelect parenthesed
                && !(parenthesed instanceof LateralSubSelect)
                && supportedNestedSelect(parenthesed.getSelect());
    }

    record RelationOccurrence(String relation, String qualifier) {
    }

    record SelectScope(List<RelationOccurrence> occurrences, boolean safe) {
    }

    private static final class State {

        private final List<RelationOccurrence> occurrences = new ArrayList<>();
        private final Set<String> aliases = new HashSet<>();
        private boolean safe = true;
    }
}
