package io.saasforge.fileparsing.core.layout;

import tools.jackson.databind.JsonNode;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The single current, bounded declarative layout contract. */
final class LayoutRules {
    enum Direction { RIGHT, BELOW, LEFT, ABOVE, SELF }
    enum Match { EXACT, CONTAINS, PREFIX }
    enum Repeat { ERROR, FIRST, JOIN }
    enum Selection { WHOLE, AFTER_ANCHOR }
    record Anchor(List<String> fragments, Match match, double maxGap, double tolerance) {
        boolean matches(String text, int fragment) {
            String label = fragments.get(fragment);
            return switch (match) {
                case EXACT -> text.equals(label);
                case CONTAINS -> text.contains(label);
                case PREFIX -> text.startsWith(label);
            };
        }
    }
    record Value(Selection selection, String delimiter, List<String> endBefore, boolean trim) { }
    record Field(String target, Anchor anchor, Direction direction, double maxDistance, double tolerance,
            boolean multiline, Repeat repeat, boolean required, String separator, String lineSeparator, Value value, Scope scope) { }
    record Column(String target, Anchor anchor, boolean required, String separator) { }
    record Table(String target, List<Column> columns, double rowTolerance, double headerTolerance,
            double maxDistance, int maxRows, Anchor stopAnchor, Scope scope) { }
    record Offset(double x, double y, double width, double height) { }
    record Scope(OcrLayoutBounds rectangle, Anchor anchor, Offset offset, String digest) { }
    record Plan(List<Field> fields, List<Table> tables) { }

    static Plan parse(JsonNode rules) {
        checkBudget(rules);
        require(rules != null && rules.isObject(), "Rules must be an object");
        keys(rules, Set.of("version", "fields", "tables"));
        require("v2".equals(text(rules, "version", null, 32)), "Unsupported layout rule version; v2 is required");
        JsonNode fields = rules.path("fields"), tables = rules.path("tables");
        require(fields.isMissingNode() || fields.isArray(), "fields must be an array");
        require(tables.isMissingNode() || tables.isArray(), "tables must be an array");
        require(fields.size() + tables.size() > 0, "Rules require fields or tables");
        if (fields.size() + tables.size() > 128) throw new LimitExceeded();
        Set<String> targets = new HashSet<>();
        List<Field> parsedFields = new ArrayList<>();
        for (JsonNode field : fields) {
            keys(field, Set.of("target", "anchor", "direction", "maxDistance", "tolerance", "multiline", "repeat",
                    "required", "separator", "lineSeparator", "value", "scope"));
            String target = target(field, targets, true);
            JsonNode value = field.path("value");
            Value parsedValue = new Value(Selection.WHOLE, "", List.of(), false);
            if (!value.isMissingNode()) {
                keys(value, Set.of("selection", "delimiter", "endBefore", "trim"));
                List<String> ends = strings(value.path("endBefore"), false, 32);
                parsedValue = new Value(enumeration(value, "selection", Selection.WHOLE, Selection.class),
                        text(value, "delimiter", "", 128), ends, bool(value, "trim", false));
            }
            Direction direction = enumeration(field, "direction", Direction.RIGHT, Direction.class);
            require(parsedValue.selection() != Selection.AFTER_ANCHOR || direction == Direction.SELF,
                    "AFTER_ANCHOR requires SELF selection");
            parsedFields.add(new Field(target, anchor(field.path("anchor")), direction,
                    fraction(field, "maxDistance", .25), fraction(field, "tolerance", .02), bool(field, "multiline", false),
                    enumeration(field, "repeat", Repeat.ERROR, Repeat.class), bool(field, "required", false),
                    text(field, "separator", " ", 128), text(field, "lineSeparator", "\n", 128), parsedValue, scope(field.path("scope"))));
        }
        List<Table> parsedTables = new ArrayList<>();
        for (JsonNode table : tables) {
            keys(table, Set.of("target", "columns", "rowTolerance", "headerTolerance", "maxDistance", "maxRows", "stopAnchor", "scope"));
            String target = target(table, targets, true);
            JsonNode columns = table.path("columns");
            require(columns.isArray() && !columns.isEmpty(), "Table requires columns");
            if (columns.size() > 64) throw new LimitExceeded();
            Set<String> columnTargets = new HashSet<>();
            List<Column> parsedColumns = new ArrayList<>();
            for (JsonNode column : columns) {
                keys(column, Set.of("target", "anchor", "required", "separator"));
                parsedColumns.add(new Column(target(column, columnTargets, false), anchor(column.path("anchor")),
                        bool(column, "required", true), text(column, "separator", " ", 128)));
            }
            JsonNode maxRows = table.path("maxRows");
            require(maxRows.isIntegralNumber() && maxRows.canConvertToInt() && maxRows.intValue() > 0, "maxRows must be a positive integer");
            if (maxRows.intValue() > 1000) throw new LimitExceeded();
            parsedTables.add(new Table(target, List.copyOf(parsedColumns), fraction(table, "rowTolerance", .02),
                    fraction(table, "headerTolerance", .02), fraction(table, "maxDistance", .8), maxRows.intValue(),
                    table.has("stopAnchor") ? anchor(table.path("stopAnchor")) : null, scope(table.path("scope"))));
        }
        return new Plan(List.copyOf(parsedFields), List.copyOf(parsedTables));
    }

    private static Scope scope(JsonNode node) {
        if (node.isMissingNode()) return null;
        keys(node, Set.of("rectangle", "anchor", "offset"));
        require(node.has("rectangle") != node.has("anchor"), "Scope requires a rectangle or title anchor");
        if (node.has("rectangle")) {
            require(node.size() == 1, "Rectangle scope cannot contain a title offset");
            Offset rectangle = offset(node.path("rectangle"), false);
            require(rectangle.x() + rectangle.width() <= 1 && rectangle.y() + rectangle.height() <= 1,
                    "Scope rectangle must be inside the input page");
            return new Scope(new OcrLayoutBounds(rectangle.x(), rectangle.y(),
                    rectangle.x() + rectangle.width(), rectangle.y() + rectangle.height()), null, null, CanonicalJson.sha256Hex(node));
        }
        require(node.has("offset"), "Title scope requires an explicit offset");
        Anchor title = anchor(node.path("anchor"));
        Offset offset = offset(node.path("offset"), true);
        return new Scope(null, title, offset, CanonicalJson.sha256Hex(node));
    }

    private static Offset offset(JsonNode node, boolean signed) {
        keys(node, Set.of("x", "y", "width", "height"));
        double x = coordinate(node, "x", signed ? -1 : 0), y = coordinate(node, "y", signed ? -1 : 0);
        double width = coordinate(node, "width", 0), height = coordinate(node, "height", 0);
        require(width > 0 && height > 0, "Scope area must be positive");
        return new Offset(x, y, width, height);
    }

    private static double coordinate(JsonNode node, String key, double minimum) {
        JsonNode value = node.path(key);
        require(value.isNumber(), "Scope coordinates must be explicit numbers");
        double number = value.doubleValue();
        require(Double.isFinite(number) && number >= minimum && number <= 1, "Scope coordinate is outside its allowed range");
        return number;
    }

    private static Anchor anchor(JsonNode node) {
        keys(node, Set.of("text", "fragments", "match", "maxGap", "tolerance"));
        require(node.has("text") != node.has("fragments"), "Anchor requires text or ordered fragments");
        List<String> labels = node.has("text") ? List.of(text(node, "text", null, 8192)) : strings(node.path("fragments"), true, 16);
        require(labels.stream().noneMatch(String::isBlank), "Anchor text must not be blank");
        return new Anchor(labels, enumeration(node, "match", Match.EXACT, Match.class), fraction(node, "maxGap", .05),
                fraction(node, "tolerance", .02));
    }

    private static List<String> strings(JsonNode node, boolean required, int maximum) {
        if (node.isMissingNode() && !required) return List.of();
        require(node.isArray() && (!required || !node.isEmpty()), "Expected literal text array");
        if (node.size() > maximum) throw new LimitExceeded();
        List<String> result = new ArrayList<>();
        for (JsonNode value : node) {
            require(value.isString() && !value.stringValue().isBlank(), "Expected nonblank literal text");
            if (value.stringValue().length() > 8192) throw new LimitExceeded();
            result.add(value.stringValue());
        }
        return List.copyOf(result);
    }

    private static String target(JsonNode node, Set<String> targets, boolean root) {
        String value = text(node, "target", null, 1024);
        require(pointer(value), "Target must be a nonempty JSON pointer");
        if (root) {
            String first = value.substring(1).split("/", -1)[0].replace("~1", "/").replace("~0", "~");
            require(!Set.of("ocrSource", "fieldEvidence", "layout", "warnings", "layoutIssues", "nativeEvidence").contains(first),
                    "Targets must not replace source metadata");
        }
        for (String previous : targets) require(!value.equals(previous) && !value.startsWith(previous + "/") && !previous.startsWith(value + "/"),
                "Targets must not overlap");
        targets.add(value);
        return value;
    }

    static boolean pointer(String value) {
        if (value == null || !value.startsWith("/") || value.length() < 2) return false;
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) < 32) return false;
            if (value.charAt(i) == '~' && (++i == value.length() || (value.charAt(i) != '0' && value.charAt(i) != '1'))) return false;
        }
        return true;
    }
    private static void checkBudget(JsonNode rules) {
        if (rules == null) return;
        Deque<NodeDepth> queue = new ArrayDeque<>();
        queue.add(new NodeDepth(rules, 0));
        long textSize = 0;
        int count = 0;
        while (!queue.isEmpty()) {
            NodeDepth next = queue.removeFirst();
            if (++count > 5000 || next.depth() > 16) throw new LimitExceeded();
            JsonNode node = next.node();
            if (node.isString()) textSize += node.stringValue().length();
            if (node.isObject()) for (String key : node.propertyNames()) textSize += key.length();
            if (textSize > 65_536) throw new LimitExceeded();
            if (node.isContainer()) for (JsonNode child : node) {
                if (count + queue.size() >= 5000) throw new LimitExceeded();
                queue.addLast(new NodeDepth(child, next.depth() + 1));
            }
        }
    }
    private static void keys(JsonNode node, Set<String> allowed) {
        require(node.isObject(), "Expected layout rule object");
        for (String key : node.propertyNames()) require(allowed.contains(key), "Unknown layout rule property");
    }
    private static String text(JsonNode node, String key, String fallback, int maximum) {
        JsonNode value = node.path(key);
        if (value.isMissingNode() && fallback != null) return fallback;
        require(value.isString(), "Expected text for " + key);
        if (value.stringValue().length() > maximum) throw new LimitExceeded();
        return value.stringValue();
    }
    private static boolean bool(JsonNode node, String key, boolean fallback) {
        JsonNode value = node.path(key);
        if (value.isMissingNode()) return fallback;
        require(value.isBoolean(), "Expected boolean for " + key);
        return value.booleanValue();
    }
    private static double fraction(JsonNode node, String key, double fallback) {
        JsonNode value = node.path(key);
        if (value.isMissingNode()) return fallback;
        require(value.isNumber(), "Expected normalized number for " + key);
        double number = value.doubleValue();
        require(Double.isFinite(number) && number >= 0 && number <= 1, "Normalized distances must be between zero and one");
        return number;
    }
    private static <E extends Enum<E>> E enumeration(JsonNode node, String key, E fallback, Class<E> type) {
        try { return Enum.valueOf(type, text(node, key, fallback.name(), 32)); }
        catch (IllegalArgumentException exception) { throw new InvalidRules("Unsupported " + key); }
    }
    private static void require(boolean valid, String message) { if (!valid) throw new InvalidRules(message); }
    private record NodeDepth(JsonNode node, int depth) { }
    static final class InvalidRules extends RuntimeException { InvalidRules(String message) { super(message); } }
    static final class LimitExceeded extends RuntimeException { }
}
