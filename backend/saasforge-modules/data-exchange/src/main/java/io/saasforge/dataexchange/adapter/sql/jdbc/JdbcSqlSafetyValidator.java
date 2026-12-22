package io.saasforge.dataexchange.adapter.sql.jdbc;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.application.port.SqlSafetyValidator;
import io.saasforge.dataexchange.application.port.SqlValidationRequest;
import io.saasforge.dataexchange.application.port.SqlValidationResult;
import io.saasforge.dataexchange.application.security.DataScopeGuardProfileRegistry;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceSecurityPolicyDigest;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.expression.JdbcParameter;
import net.sf.jsqlparser.expression.NumericBind;
import net.sf.jsqlparser.expression.UserVariable;
import net.sf.jsqlparser.parser.CCJSqlParserConstants;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.parser.Token;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.delete.Delete;
import net.sf.jsqlparser.statement.insert.Insert;
import net.sf.jsqlparser.statement.select.AllColumns;
import net.sf.jsqlparser.statement.select.AllTableColumns;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.Values;
import net.sf.jsqlparser.statement.update.Update;
import net.sf.jsqlparser.util.TablesNamesFinder;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

public final class JdbcSqlSafetyValidator implements SqlSafetyValidator {

    private static final String VALIDATION_ERROR = "EXCHANGE_SQL_VALIDATION_FAILED";
    private static final int POSTGRES_IDENTIFIER_LIMIT = 63;
    private static final Set<String> SHARE_PARAMETERS = Set.of(
            "__appId", "__tenantId", "__allScope", "__orgIds", "__positionIds");

    private final ObjectMapper objectMapper;
    private final TenantPredicateValidator tenantPredicateValidator = new TenantPredicateValidator();
    private final JdbcSqlGuardValidator dataScopeGuardValidator;

    public JdbcSqlSafetyValidator(ObjectMapper objectMapper) {
        this(
                objectMapper,
                new JdbcSqlGuardValidator(DataScopeGuardProfileRegistry.firstPhase())
        );
    }

    public JdbcSqlSafetyValidator(
            ObjectMapper objectMapper,
            JdbcSqlGuardValidator dataScopeGuardValidator
    ) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.dataScopeGuardValidator = Objects.requireNonNull(
                dataScopeGuardValidator,
                "dataScopeGuardValidator"
        );
    }

    @Override
    public boolean supportsIndependentShare(String sql) {
        try {
            NamedParameterSql.compileForMetadata(sql, SHARE_PARAMETERS);
            return true;
        } catch (RuntimeException failure) {
            return false;
        }
    }

    @Override
    public SqlValidationResult validate(SqlValidationRequest request) {
        Objects.requireNonNull(request, "request");
        try {
            List<Statement> statements = CCJSqlParserUtil.parseStatements(request.sql());
            if (statements.size() != 1 || !(statements.getFirst() instanceof Select select)) {
                return rejected();
            }
            if (!parserTokensAreSupported(request.sql())
                    || !databaseSyntaxIsSafe(request)) {
                return rejected();
            }

            ResourcePolicy policy = ResourcePolicy.parse(
                    objectMapper,
                    request.dataSourceVersion().resourcePolicyJson()
            );
            SqlAstInspector inspector = new SqlAstInspector(request.dataSourceVersion().databaseType());
            Set<String> physicalRelations = inspector.getTables((Statement) select);
            if (!inspector.safe()
                    || inspector.plainSelects().isEmpty()
                    || inspector.plainSelects().stream().anyMatch(this::hasForbiddenSelectClause)
                    || !policy.allowsRelations(physicalRelations)
                    || !safeDatabaseFunctions(request, inspector.functions())
                    || !policy.allowsFunctions(
                            inspector.functions(),
                            approvedGuardFunctions(request), request.dataSourceVersion().databaseType()
                    )) {
                return rejected();
            }
            if (request.outputSchemaJson() != null) {
                SqlOutputContract outputContract = SqlOutputContract.parse(
                        objectMapper,
                        request.outputSchemaJson()
                );
                if (!outputContract.matchesSql(select, inspector.plainSelects())) {
                    return rejected();
                }
            }
            if (request.dataScope() == QueryDataScope.TENANT
                    && request.dataSourceVersion().tenantIsolationMode() == TenantIsolationMode.SQL_GUARD
                    && !tenantPredicateValidator.isGuarded(inspector.plainSelects(), physicalRelations)) {
                return rejected();
            }
            if (!validSecurityContract(request)) {
                return rejected();
            }
            return SqlValidationResult.accepted();
        } catch (RuntimeException | Error exception) {
            return rejected();
        } catch (Exception exception) {
            return rejected();
        }
    }

    private boolean databaseSyntaxIsSafe(SqlValidationRequest request) {
        if ("POSTGRESQL".equals(request.dataSourceVersion().databaseType())) return true;
        var parser = CCJSqlParserUtil.newParser(request.sql());
        Token token;
        do {
            token = parser.getNextToken();
            String word = token.image == null ? "" : token.image.toLowerCase(java.util.Locale.ROOT);
            // MySQL's default || is OR; the parser treats it as concatenation. Never accept ambiguous guards.
            if (Set.of("||", "settings", "format", "outfile", "dumpfile", "prewhere", "final", "sample", "global").contains(word)
                    || word.contains("\\") || word.startsWith("@") || "`".equals(word)) return false;
        } while (token.kind != CCJSqlParserConstants.EOF);
        return true;
    }

    private boolean safeDatabaseFunctions(SqlValidationRequest request, Set<String> functions) {
        if ("POSTGRESQL".equals(request.dataSourceVersion().databaseType())) return true;
        Set<String> denied = Set.of("sleep", "sleep_each_row", "sleepeachrow", "benchmark", "get_lock", "release_lock",
                "release_all_locks", "load_file", "sys_eval", "sys_exec", "url", "urlcluster", "remote", "remotesecure",
                "s3", "s3cluster", "mysql", "postgresql", "jdbc", "odbc", "file", "hdfs", "azureblobstorage", "executable");
        return functions.stream().noneMatch(name -> denied.contains(name.toLowerCase(java.util.Locale.ROOT)));
    }

    private Set<String> approvedGuardFunctions(SqlValidationRequest request) {
        QuerySecurityScopeContract contract = request.securityScopeContract();
        if (contract != null && contract.enforcementMode() == QueryScopeEnforcementMode.SQL_GUARD) {
            return Set.of("any");
        }
        return Set.of();
    }

    private boolean validSecurityContract(SqlValidationRequest request) {
        QuerySecurityScopeContract contract = request.securityScopeContract();
        if (contract == null) {
            return true;
        }
        if (!contract.dataSourceSecurityPolicyDigest().equals(
                ExchangeDataSourceSecurityPolicyDigest.calculate(request.dataSourceVersion()))) {
            return false;
        }
        if (contract.enforcementMode() == QueryScopeEnforcementMode.DATABASE_POLICY) {
            return request.dataSourceVersion().tenantIsolationMode() == TenantIsolationMode.DATABASE_POLICY;
        }
        return request.dataSourceVersion().tenantIsolationMode() == TenantIsolationMode.SQL_GUARD
                && dataScopeGuardValidator.validate(request.sql(), contract, request.dataSourceVersion().databaseType()).valid();
    }

    private boolean hasForbiddenSelectClause(PlainSelect select) {
        return (select.getIntoTables() != null && !select.getIntoTables().isEmpty())
                || select.getIntoTempTable() != null
                || select.getForClause() != null
                || select.getForMode() != null
                || select.getForUpdateTable() != null
                || select.isNoWait()
                || select.isSkipLocked()
                || select.getWait() != null;
    }

    private SqlValidationResult rejected() {
        return SqlValidationResult.rejected(VALIDATION_ERROR);
    }

    private boolean parserTokensAreSupported(String sql) {
        var parser = CCJSqlParserUtil.newParser(sql);
        Token token;
        do {
            token = parser.getNextToken();
            if (unsupportedParserToken(token)) {
                return false;
            }
        } while (token.kind != CCJSqlParserConstants.EOF);
        return true;
    }

    private boolean unsupportedParserToken(Token token) {
        return token.kind == CCJSqlParserConstants.ST_SEMICOLON
                || token.kind == CCJSqlParserConstants.S_QUOTED_IDENTIFIER
                || "[".equals(token.image)
                || "]".equals(token.image)
                || isDollarQuotedBody(token)
                || hasCommentSpecialToken(token);
    }

    private boolean hasCommentSpecialToken(Token token) {
        for (Token special = token.specialToken; special != null; special = special.specialToken) {
            if (special.kind == CCJSqlParserConstants.LINE_COMMENT
                    || special.kind == CCJSqlParserConstants.MULTI_LINE_COMMENT) {
                return true;
            }
        }
        return false;
    }

    private boolean isDollarQuotedBody(Token token) {
        if (token.kind != CCJSqlParserConstants.S_IDENTIFIER
                || token.image == null
                || !token.image.startsWith("$")) {
            return false;
        }
        int openingDelimiterEnd = token.image.indexOf('$', 1);
        if (openingDelimiterEnd < 0) {
            return false;
        }
        String tag = token.image.substring(1, openingDelimiterEnd);
        if (!validDollarQuoteTag(tag)) {
            return false;
        }
        String closingDelimiter = "$" + tag + "$";
        return token.image.length() > openingDelimiterEnd + closingDelimiter.length()
                && token.image.endsWith(closingDelimiter);
    }

    private boolean validDollarQuoteTag(String tag) {
        if (tag.isEmpty()) {
            return true;
        }
        if (!(tag.charAt(0) == '_' || Character.isLetter(tag.charAt(0)))) {
            return false;
        }
        for (int index = 1; index < tag.length(); index++) {
            char current = tag.charAt(index);
            if (!(current == '_' || Character.isLetterOrDigit(current))) {
                return false;
            }
        }
        return true;
    }

    private static final class SqlAstInspector extends TablesNamesFinder<Void> {

        private static final Set<String> FORBIDDEN_SESSION_VALUE_NAMES = Set.of(
                "current_catalog",
                "current_role",
                "current_schema",
                "current_user",
                "session_user",
                "system_user",
                "user"
        );

        private final List<PlainSelect> plainSelects = new ArrayList<>();
        private final Set<String> functions = new HashSet<>();
        private boolean safe = true;
        private final String databaseType;

        private SqlAstInspector(String databaseType) { this.databaseType = databaseType; }

        @Override
        public <S> Void visit(PlainSelect plainSelect, S context) {
            plainSelects.add(plainSelect);
            return super.visit(plainSelect, context);
        }

        @Override
        public <S> Void visit(Function function, S context) {
            if (function.isAllColumns() || !validQualifiedName("POSTGRESQL".equals(databaseType)
                    || function.getName() == null ? function.getName() : function.getName().toLowerCase(Locale.ROOT))) {
                safe = false;
            } else {
                functions.add(function.getName());
            }
            return super.visit(function, context);
        }

        @Override
        public <S> Void visit(Table table, S context) {
            if (!validQualifiedName(table.getFullyQualifiedName())
                    || (table.getAlias() != null && !validIdentifier(table.getAlias().getName()))) {
                safe = false;
            }
            return super.visit(table, context);
        }

        @Override
        public <S> Void visit(Column column, S context) {
            if (!validIdentifier(column.getColumnName())
                    || (isUnqualified(column)
                    && FORBIDDEN_SESSION_VALUE_NAMES.contains(column.getColumnName()))
                    || (column.getTable() != null
                    && column.getTable().getName() != null
                    && !column.getTable().getName().isBlank()
                    && !validIdentifier(column.getTable().getName()))) {
                safe = false;
            }
            return super.visit(column, context);
        }

        private boolean isUnqualified(Column column) {
            return column.getTable() == null
                    || column.getTable().getName() == null
                    || column.getTable().getName().isBlank();
        }

        @Override
        public <S> Void visit(AllColumns allColumns, S context) {
            safe = false;
            return super.visit(allColumns, context);
        }

        @Override
        public <S> Void visit(AllTableColumns allTableColumns, S context) {
            safe = false;
            return super.visit(allTableColumns, context);
        }

        @Override
        public <S> Void visit(JdbcParameter parameter, S context) {
            safe = false;
            return super.visit(parameter, context);
        }

        @Override
        public <S> Void visit(UserVariable variable, S context) {
            safe = false;
            return super.visit(variable, context);
        }

        @Override
        public <S> Void visit(NumericBind bind, S context) {
            safe = false;
            return super.visit(bind, context);
        }

        @Override
        public <S> Void visit(Values values, S context) {
            safe = false;
            return super.visit(values, context);
        }

        @Override
        public <S> Void visit(Delete delete, S context) {
            safe = false;
            return super.visit(delete, context);
        }

        @Override
        public <S> Void visit(Update update, S context) {
            safe = false;
            return super.visit(update, context);
        }

        @Override
        public <S> Void visit(Insert insert, S context) {
            safe = false;
            return super.visit(insert, context);
        }

        boolean safe() {
            return safe;
        }

        List<PlainSelect> plainSelects() {
            return List.copyOf(plainSelects);
        }

        Set<String> functions() {
            return Set.copyOf(functions);
        }

        private static boolean validQualifiedName(String value) {
            if (value == null || value.isBlank()) {
                return false;
            }
            String[] parts = value.split("\\.", -1);
            if (parts.length > 2) {
                return false;
            }
            for (String part : parts) {
                if (!validIdentifier(part)) {
                    return false;
                }
            }
            return true;
        }

        private static boolean validIdentifier(String value) {
            if (value == null
                    || value.isBlank()
                    || value.length() > POSTGRES_IDENTIFIER_LIMIT
                    || !value.equals(value.toLowerCase(Locale.ROOT))
                    || !(value.charAt(0) >= 'a' && value.charAt(0) <= 'z')) {
                return false;
            }
            for (int index = 1; index < value.length(); index++) {
                char current = value.charAt(index);
                if (!((current >= 'a' && current <= 'z')
                        || (current >= '0' && current <= '9')
                        || current == '_')) {
                    return false;
                }
            }
            return true;
        }
    }

    private record ResourcePolicy(
            Set<String> schemas,
            Set<String> relations,
            Set<String> functions
    ) {

        private static ResourcePolicy parse(ObjectMapper objectMapper, String json) throws Exception {
            JsonNode root = objectMapper.readTree(json);
            Set<String> schemas = textValues(root.path("schemas"));
            Set<String> relations = new HashSet<>(textValues(root.path("tables")));
            relations.addAll(textValues(root.path("views")));
            return new ResourcePolicy(
                    Set.copyOf(schemas),
                    Set.copyOf(relations),
                    textValues(root.path("functions"))
            );
        }

        private boolean allowsRelations(Set<String> usedRelations) {
            for (String relation : usedRelations) {
                if (!relations.contains(relation)) {
                    return false;
                }
                int delimiter = relation.indexOf('.');
                if (delimiter >= 0 && !schemas.contains(relation.substring(0, delimiter))) {
                    return false;
                }
            }
            return true;
        }

        private boolean allowsFunctions(Set<String> usedFunctions, Set<String> approvedGuardFunctions, String databaseType) {
            for (String function : usedFunctions) {
                if (!("MYSQL".equals(databaseType) ? functions.stream().anyMatch(function::equalsIgnoreCase) : functions.contains(function))
                        && !approvedGuardFunctions.contains(function)) {
                    return false;
                }
                int delimiter = function.indexOf('.');
                if (delimiter >= 0 && !schemas.contains(function.substring(0, delimiter))) {
                    return false;
                }
            }
            return true;
        }

        private static Set<String> textValues(JsonNode node) {
            Set<String> values = new HashSet<>();
            if (!node.isArray()) {
                return values;
            }
            for (JsonNode value : node) {
                if (!value.isTextual()) {
                    throw new IllegalArgumentException("Policy values must be strings");
                }
                values.add(value.textValue());
            }
            return values;
        }
    }
}
