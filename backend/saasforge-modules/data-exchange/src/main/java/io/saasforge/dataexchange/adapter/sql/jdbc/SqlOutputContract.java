package io.saasforge.dataexchange.adapter.sql.jdbc;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import net.sf.jsqlparser.statement.select.ParenthesedSelect;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.SelectItem;
import net.sf.jsqlparser.statement.select.SetOperationList;

import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

final class SqlOutputContract {

    private static final int POSTGRES_IDENTIFIER_LIMIT = 63;
    private static final Set<String> REQUIRED_COLUMN_KEYS = Set.of("name", "type");
    private static final Set<String> COLUMN_KEYS = Set.of("name", "type", "sensitive");

    private final List<OutputColumn> columns;

    private SqlOutputContract(List<OutputColumn> columns) {
        this.columns = List.copyOf(columns);
    }

    static SqlOutputContract parse(ObjectMapper objectMapper, String outputSchemaJson) {
        try {
            JsonNode root = objectMapper.readTree(outputSchemaJson);
            if (!root.isArray() || root.isEmpty()) {
                throw new IllegalArgumentException("Output schema must be a non-empty column array");
            }
            List<OutputColumn> columns = new ArrayList<>();
            Set<String> names = new HashSet<>();
            for (JsonNode column : root) {
                if (!column.isObject()
                        || !column.propertyNames().iterator().hasNext()
                        || !column.has("name")
                        || !column.has("type")
                        || column.size() < REQUIRED_COLUMN_KEYS.size()
                        || column.size() > COLUMN_KEYS.size()
                        || !fieldsAllowed(column)
                        || !column.get("name").isTextual()
                        || !column.get("type").isTextual()
                        || (column.has("sensitive") && !column.get("sensitive").isBoolean())) {
                    throw new IllegalArgumentException("Output column schema is invalid");
                }
                String name = column.get("name").textValue();
                if (!validIdentifier(name) || !names.add(name)) {
                    throw new IllegalArgumentException("Output column name is invalid");
                }
                columns.add(new OutputColumn(
                        name,
                        OutputType.fromSchemaName(column.get("type").textValue())
                ));
            }
            return new SqlOutputContract(columns);
        } catch (IllegalArgumentException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IllegalArgumentException("Output schema is invalid");
        }
    }

    private static boolean fieldsAllowed(JsonNode column) {
        java.util.Iterator<String> fields = column.propertyNames().iterator();
        while (fields.hasNext()) {
            if (!COLUMN_KEYS.contains(fields.next())) {
                return false;
            }
        }
        return true;
    }

    boolean matchesSql(Select select, List<PlainSelect> allSelects) {
        for (PlainSelect plainSelect : allSelects) {
            if (aliases(plainSelect) == null) {
                return false;
            }
        }
        List<String> expectedNames = columns.stream().map(OutputColumn::name).toList();
        List<PlainSelect> outputBranches = new ArrayList<>();
        collectOutputBranches(select, outputBranches);
        if (outputBranches.isEmpty()) {
            return false;
        }
        for (PlainSelect outputBranch : outputBranches) {
            if (!expectedNames.equals(aliases(outputBranch))) {
                return false;
            }
        }
        return true;
    }

    boolean matchesMetadata(ResultSetMetaData metadata) throws SQLException {
        if (metadata.getColumnCount() != columns.size()) {
            return false;
        }
        for (int index = 0; index < columns.size(); index++) {
            int jdbcIndex = index + 1;
            OutputColumn expected = columns.get(index);
            if (!expected.name().equals(metadata.getColumnLabel(jdbcIndex))
                    || !expected.type().accepts(
                    metadata.getColumnType(jdbcIndex),
                    metadata.getColumnTypeName(jdbcIndex)
            )) {
                return false;
            }
        }
        return true;
    }

    private List<String> aliases(PlainSelect select) {
        List<String> aliases = new ArrayList<>();
        Set<String> unique = new HashSet<>();
        for (SelectItem<?> item : select.getSelectItems()) {
            if (item.getAlias() == null
                    || !validIdentifier(item.getAlias().getName())
                    || !unique.add(item.getAlias().getName())) {
                return null;
            }
            aliases.add(item.getAlias().getName());
        }
        return aliases;
    }

    private void collectOutputBranches(Select select, List<PlainSelect> outputBranches) {
        if (select instanceof PlainSelect plainSelect) {
            outputBranches.add(plainSelect);
        } else if (select instanceof SetOperationList setOperationList) {
            for (Select branch : setOperationList.getSelects()) {
                collectOutputBranches(branch, outputBranches);
            }
        } else if (select instanceof ParenthesedSelect parenthesedSelect) {
            collectOutputBranches(parenthesedSelect.getSelect(), outputBranches);
        }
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

    private record OutputColumn(String name, OutputType type) {
    }

    private enum OutputType {
        STRING {
            @Override
            boolean accepts(int jdbcType, String typeName) {
                return switch (jdbcType) {
                    case Types.CHAR, Types.VARCHAR, Types.LONGVARCHAR,
                            Types.NCHAR, Types.NVARCHAR, Types.LONGNVARCHAR -> true;
                    case Types.OTHER -> "uuid".equals(normalized(typeName))
                            || "inet".equals(normalized(typeName));
                    default -> false;
                };
            }
        },
        INTEGER {
            @Override
            boolean accepts(int jdbcType, String typeName) {
                return JdbcScalarValues.isIntegerType(typeName) || jdbcType == Types.TINYINT
                        || jdbcType == Types.SMALLINT
                        || jdbcType == Types.INTEGER
                        || jdbcType == Types.BIGINT;
            }
        },
        NUMBER {
            @Override
            boolean accepts(int jdbcType, String typeName) {
                return INTEGER.accepts(jdbcType, typeName)
                        || jdbcType == Types.NUMERIC
                        || jdbcType == Types.DECIMAL
                        || jdbcType == Types.REAL
                        || jdbcType == Types.FLOAT
                        || jdbcType == Types.DOUBLE;
            }
        },
        BOOLEAN {
            @Override
            boolean accepts(int jdbcType, String typeName) {
                return jdbcType == Types.BOOLEAN || jdbcType == Types.BIT;
            }
        },
        DATE {
            @Override
            boolean accepts(int jdbcType, String typeName) {
                return jdbcType == Types.DATE;
            }
        },
        TIME {
            @Override
            boolean accepts(int jdbcType, String typeName) {
                return jdbcType == Types.TIME || jdbcType == Types.TIME_WITH_TIMEZONE;
            }
        },
        DATETIME {
            @Override
            boolean accepts(int jdbcType, String typeName) {
                return jdbcType == Types.TIMESTAMP || jdbcType == Types.TIMESTAMP_WITH_TIMEZONE;
            }
        },
        BINARY {
            @Override
            boolean accepts(int jdbcType, String typeName) {
                return jdbcType == Types.BINARY
                        || jdbcType == Types.VARBINARY
                        || jdbcType == Types.LONGVARBINARY;
            }
        },
        JSON {
            @Override
            boolean accepts(int jdbcType, String typeName) {
                return jdbcType == Types.OTHER
                        && ("json".equals(normalized(typeName))
                        || "jsonb".equals(normalized(typeName)));
            }
        };

        abstract boolean accepts(int jdbcType, String typeName);

        private static OutputType fromSchemaName(String name) {
            return switch (name) {
                case "string" -> STRING;
                case "integer" -> INTEGER;
                case "number" -> NUMBER;
                case "boolean" -> BOOLEAN;
                case "date" -> DATE;
                case "time" -> TIME;
                case "datetime" -> DATETIME;
                case "binary" -> BINARY;
                case "json" -> JSON;
                default -> throw new IllegalArgumentException("Output column type is unsupported");
            };
        }

        private static String normalized(String typeName) {
            return typeName == null ? "" : typeName.toLowerCase(Locale.ROOT);
        }
    }
}
