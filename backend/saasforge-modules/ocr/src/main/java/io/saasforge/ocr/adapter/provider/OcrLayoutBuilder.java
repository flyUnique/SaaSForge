package io.saasforge.ocr.adapter.provider;

import io.saasforge.ocr.domain.OcrLayout;
import io.saasforge.ocr.domain.OcrLayout.Block;
import io.saasforge.ocr.domain.OcrLayout.BlockKind;
import io.saasforge.ocr.domain.OcrLayout.Cell;
import io.saasforge.ocr.domain.OcrLayout.Field;
import io.saasforge.ocr.domain.OcrLayout.Frame;
import io.saasforge.ocr.domain.OcrLayout.Group;
import io.saasforge.ocr.domain.OcrLayout.Point;
import io.saasforge.ocr.domain.OcrLayout.Region;
import io.saasforge.ocr.domain.OcrLayout.Table;
import io.saasforge.ocr.domain.OcrRecognitionType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Builds evidence for one submitted image without guessing fields or matching equal text. */
public final class OcrLayoutBuilder {
    private final String provider;
    private final Integer width;
    private final Integer height;
    private final Double rotation;
    private final List<Block> blocks = new ArrayList<>();
    private final List<Field> fields = new ArrayList<>();
    private final List<Table> tables = new ArrayList<>();
    private final List<Group> groups = new ArrayList<>();
    private int cells;

    public OcrLayoutBuilder(String provider, Integer width, Integer height, Number rotation) {
        this.provider = provider;
        boolean known = width != null && height != null && width > 0 && height > 0;
        this.width = known ? width : null; this.height = known ? height : null;
        this.rotation = rotation == null || !Double.isFinite(rotation.doubleValue()) ? null : rotation.doubleValue();
    }

    public Region region(List<Point> points) { return region(points, Frame.INPUT_IMAGE); }
    public Region region(List<Point> points, Frame frame) { return OcrGeometry.polygon(points, frame, width, height); }

    public String block(BlockKind kind, String text, Number confidence, Region region, String path) {
        String id = "b" + (blocks.size() + 1);
        blocks.add(new Block(id, kind, text, confidence(confidence), region, blocks.size(), path));
        return id;
    }

    public void field(String key, String text, Number confidence, Region region, String path) {
        fieldWithId(key, text, confidence, region, path);
    }

    public String fieldWithId(String key, String text, Number confidence, Region region, String path) {
        if (text == null || text.isBlank()) return null;
        String blockId = block(BlockKind.FIELD_VALUE, text, confidence, region, path);
        fields.add(new Field("f" + (fields.size() + 1), key, text, confidence(confidence), List.of(blockId), path, null));
        return fields.getLast().id();
    }

    public void group(String kind, Region region, List<String> fieldIds, String path) {
        groups.add(new Group("g" + (groups.size() + 1), kind, region, fieldIds, path));
    }

    public Cell cell(int row, int column, int rowSpan, int columnSpan, String text, Number confidence,
            Region region, String path, List<String> nativeBlockIds) {
        String value = text == null ? "" : text;
        List<String> refs = new ArrayList<>();
        refs.add(block(BlockKind.TABLE_CELL, value, confidence, region, path));
        if (nativeBlockIds != null) refs.addAll(nativeBlockIds);
        return new Cell("c" + (++cells), row, column, rowSpan, columnSpan, value, confidence(confidence),
                refs.stream().distinct().toList(), region, path);
    }

    public void table(int rowCount, int columnCount, List<Cell> values, Region region, String path) {
        tables.add(new Table("t" + (tables.size() + 1), rowCount, columnCount, values, region, path));
    }

    public OcrLayout build(OcrRecognitionType type) {
        Map<String, Field> byKey = new LinkedHashMap<>();
        fields.forEach(field -> byKey.putIfAbsent(field.key(), field));
        for (var alias : OcrDocumentFields.aliasesFor(type)) {
            copyAlias(byKey, alias.canonical(), alias.alias());
            copyAlias(byKey, alias.alias(), alias.canonical());
        }
        return new OcrLayout(1, provider, List.of(new OcrLayout.Page("p1", width, height, rotation, blocks, fields, tables, groups)));
    }

    private void copyAlias(Map<String, Field> byKey, String source, String target) {
        Field original = byKey.get(source);
        if (original == null || byKey.containsKey(target)) return;
        Field alias = new Field("f" + (fields.size() + 1), target, original.value(), original.confidence(),
                original.sourceBlockIds(), original.providerPath(), original.derivedFrom() == null ? original.id() : original.derivedFrom());
        fields.add(alias); byKey.put(target, alias);
    }

    private static Double confidence(Number value) {
        if (value == null || !Double.isFinite(value.doubleValue()) || value.doubleValue() < 0 || value.doubleValue() > 100) return null;
        return value.doubleValue() / 100;
    }

    public static String pointerToken(String value) { return value.replace("~", "~0").replace("/", "~1"); }
}
