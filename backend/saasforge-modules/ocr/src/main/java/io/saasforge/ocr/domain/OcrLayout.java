package io.saasforge.ocr.domain;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Optional, versioned evidence; IDs are local to a page, never database identities. */
public record OcrLayout(int version, String providerCode, List<Page> pages) {
    public OcrLayout {
        if (version != 1) throw new IllegalArgumentException("Unsupported OCR layout version");
        requireText(providerCode);
        pages = immutable(pages);
        Set<String> ids = new HashSet<>();
        long count = 0;
        for (Page page : pages) {
            if (!ids.add(page.id())) throw new IllegalArgumentException("Duplicate OCR page identity");
            count += 1L + page.blocks().size() + page.fields().size() + page.tables().size() + page.groups().size();
            count += page.tables().stream().mapToLong(table -> table.cells().size()).sum();
        }
        if (count > 100_000) throw new IllegalArgumentException("OCR layout exceeds its node budget");
    }

    public enum Frame { INPUT_IMAGE, DESKEWED_IMAGE }
    public enum BlockKind { TEXT, FIELD_VALUE, TABLE_CELL }

    public record Point(double x, double y) {
        public Point {
            if (!Double.isFinite(x) || !Double.isFinite(y)) throw new IllegalArgumentException("Invalid OCR point");
        }
    }

    public record Region(Frame frame, List<Point> pixelPolygon, List<Point> normalizedPolygon) {
        public Region {
            if (frame == null) throw new IllegalArgumentException("OCR coordinate frame is required");
            pixelPolygon = immutable(pixelPolygon);
            normalizedPolygon = immutable(normalizedPolygon);
            if (pixelPolygon.size() < 3 || pixelPolygon.size() > 100
                    || (!normalizedPolygon.isEmpty() && (frame != Frame.INPUT_IMAGE
                    || normalizedPolygon.size() != pixelPolygon.size()))) {
                throw new IllegalArgumentException("Invalid OCR polygon");
            }
        }
    }

    public record Block(String id, BlockKind kind, String text, Double confidence, Region region,
            int readingOrder, String providerPath) {
        public Block {
            requireText(id); requirePath(providerPath); requireConfidence(confidence);
            if (kind == null || text == null || readingOrder < 0) throw new IllegalArgumentException("Invalid OCR block");
        }
    }

    public record Field(String id, String key, String value, Double confidence, List<String> sourceBlockIds,
            String providerPath, String derivedFrom) {
        public Field {
            requireText(id); requireText(key); requirePath(providerPath); requireConfidence(confidence);
            sourceBlockIds = immutable(sourceBlockIds);
            if (value == null || sourceBlockIds.isEmpty()) throw new IllegalArgumentException("OCR field requires evidence");
        }
    }

    public record Cell(String id, int row, int column, int rowSpan, int columnSpan, String text,
            Double confidence, List<String> sourceBlockIds, Region region, String providerPath) {
        public Cell {
            requireText(id); requirePath(providerPath); requireConfidence(confidence);
            sourceBlockIds = immutable(sourceBlockIds);
            if (row < 0 || column < 0 || rowSpan < 1 || columnSpan < 1 || text == null || sourceBlockIds.isEmpty()) {
                throw new IllegalArgumentException("Invalid OCR cell");
            }
        }
    }

    public record Table(String id, int rowCount, int columnCount, List<Cell> cells, Region region, String providerPath) {
        public Table {
            requireText(id); requirePath(providerPath); cells = immutable(cells);
            if (rowCount < 0 || columnCount < 0 || (long) rowCount * columnCount > 1_000_000) {
                throw new IllegalArgumentException("Invalid OCR table dimensions");
            }
            Set<String> ids = new HashSet<>();
            for (Cell cell : cells) {
                if (!ids.add(cell.id()) || (long) cell.row() + cell.rowSpan() > rowCount
                        || (long) cell.column() + cell.columnSpan() > columnCount) {
                    throw new IllegalArgumentException("Invalid OCR table cell bounds");
                }
            }
        }
    }

    /** A native document region, distinct from a field's own geometry. */
    public record Group(String id, String kind, Region region, List<String> fieldIds, String providerPath) {
        public Group {
            requireText(id); requireText(kind); requirePath(providerPath);
            fieldIds = immutable(fieldIds);
            if (new HashSet<>(fieldIds).size() != fieldIds.size()) throw new IllegalArgumentException("Duplicate OCR group field");
        }
    }

    public record Page(String id, Integer width, Integer height, Double rotationDegrees,
            List<Block> blocks, List<Field> fields, List<Table> tables,
            @JsonInclude(JsonInclude.Include.NON_EMPTY) List<Group> groups) {
        public Page(String id, Integer width, Integer height, Double rotationDegrees,
                List<Block> blocks, List<Field> fields, List<Table> tables) {
            this(id, width, height, rotationDegrees, blocks, fields, tables, List.of());
        }
        public Page {
            requireText(id);
            if ((width == null) != (height == null) || (width != null && (width < 1 || height < 1))
                    || (rotationDegrees != null && !Double.isFinite(rotationDegrees))) {
                throw new IllegalArgumentException("Invalid OCR page dimensions");
            }
            blocks = immutable(blocks); fields = immutable(fields); tables = immutable(tables); groups = immutable(groups);
            Set<String> blockIds = new HashSet<>();
            for (Block block : blocks) {
                if (!blockIds.add(block.id())) throw new IllegalArgumentException("Duplicate OCR block identity");
                validateRegion(block.region(), width, height);
            }
            Map<String, Field> fieldIds = new HashMap<>();
            for (Field field : fields) {
                if (fieldIds.putIfAbsent(field.id(), field) != null || !blockIds.containsAll(field.sourceBlockIds())) {
                    throw new IllegalArgumentException("Invalid OCR field evidence");
                }
            }
            // Direct sources make derivations acyclic; aliases preserve the original evidence exactly.
            for (Field field : fields) {
                if (field.derivedFrom() == null) continue;
                Field source = fieldIds.get(field.derivedFrom());
                if (source == null || source.derivedFrom() != null || source.id().equals(field.id())
                        || !source.value().equals(field.value()) || !source.sourceBlockIds().equals(field.sourceBlockIds())
                        || !source.providerPath().equals(field.providerPath())
                        || !Objects.equals(source.confidence(), field.confidence())) {
                    throw new IllegalArgumentException("Invalid OCR field derivation");
                }
            }
            Set<String> groupIds = new HashSet<>();
            for (Group group : groups) {
                if (!groupIds.add(group.id()) || !fieldIds.keySet().containsAll(group.fieldIds())) {
                    throw new IllegalArgumentException("Invalid OCR group evidence");
                }
                validateRegion(group.region(), width, height);
            }
            Set<String> tableIds = new HashSet<>();
            for (Table table : tables) {
                if (!tableIds.add(table.id())) throw new IllegalArgumentException("Duplicate OCR table identity");
                validateRegion(table.region(), width, height);
                for (Cell cell : table.cells()) {
                    if (!blockIds.containsAll(cell.sourceBlockIds())) throw new IllegalArgumentException("Invalid OCR cell evidence");
                    validateRegion(cell.region(), width, height);
                }
            }
        }
    }

    private static void validateRegion(Region region, Integer width, Integer height) {
        if (region == null || region.normalizedPolygon().isEmpty()) return;
        if (width == null) throw new IllegalArgumentException("Normalized OCR coordinates require page dimensions");
        for (int i = 0; i < region.pixelPolygon().size(); i++) {
            Point pixel = region.pixelPolygon().get(i);
            Point normalized = region.normalizedPolygon().get(i);
            if (Math.abs(pixel.x() / width - normalized.x()) > 0.000001
                    || Math.abs(pixel.y() / height - normalized.y()) > 0.000001) {
                throw new IllegalArgumentException("Inconsistent normalized OCR coordinates");
            }
        }
    }

    private static <T> List<T> immutable(List<T> values) { return values == null ? List.of() : List.copyOf(values); }
    private static void requireText(String value) {
        if (value == null || value.isBlank() || value.length() > 8192) throw new IllegalArgumentException("Invalid OCR identity");
    }
    private static void requirePath(String path) {
        requireText(path);
        if (!path.startsWith("/")) throw new IllegalArgumentException("OCR evidence requires a JSON pointer");
    }
    private static void requireConfidence(Double confidence) {
        if (confidence != null && (!Double.isFinite(confidence) || confidence < 0 || confidence > 1)) {
            throw new IllegalArgumentException("Invalid OCR confidence");
        }
    }
}
