package io.saasforge.ocr.adapter.provider.aliyun;

import com.aliyun.ocr_api20210707.models.RecognizeAllTextResponseBody.RecognizeAllTextResponseBodyData;
import io.saasforge.ocr.adapter.provider.OcrGeometry;
import io.saasforge.ocr.adapter.provider.OcrLayoutBuilder;
import io.saasforge.ocr.domain.OcrLayout;
import io.saasforge.ocr.domain.OcrLayout.BlockKind;
import io.saasforge.ocr.domain.OcrLayout.Cell;
import io.saasforge.ocr.domain.OcrLayout.Point;
import io.saasforge.ocr.port.OcrProvider.OcrProviderRequest;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class AliyunOcrLayoutMapper {
    private AliyunOcrLayoutMapper() { }

    static OcrLayout map(RecognizeAllTextResponseBodyData data, OcrProviderRequest request) {
        var images = data.getSubImages();
        Number rotation = images != null && images.size() == 1 ? images.getFirst().getAngle() : null;
        var builder = new OcrLayoutBuilder("aliyun", request.imageWidth() == null ? data.getWidth() : request.imageWidth(),
                request.imageHeight() == null ? data.getHeight() : request.imageHeight(), rotation);
        boolean hasText = false;
        if (images != null) for (int imageIndex = 0; imageIndex < images.size(); imageIndex++) {
            var image = images.get(imageIndex);
            String prefix = "/Data/SubImages/" + imageIndex;
            Map<Integer, String> nativeBlocks = new LinkedHashMap<>();
            if (image.getBlockInfo() != null && image.getBlockInfo().getBlockDetails() != null) {
                var blocks = image.getBlockInfo().getBlockDetails();
                for (int i = 0; i < blocks.size(); i++) {
                    var block = blocks.get(i);
                    if (block.getBlockContent() == null || block.getBlockContent().isBlank()) continue;
                    List<Point> points = OcrGeometry.points(block.getBlockPoints(), p -> p.getX(), p -> p.getY());
                    var rect = block.getBlockRect();
                    if (points.isEmpty() && rect != null) points = OcrGeometry.centeredRectangle(rect.getCenterX(),
                            rect.getCenterY(), rect.getWidth(), rect.getHeight(), block.getBlockAngle());
                    String id = builder.block(BlockKind.TEXT, block.getBlockContent(), block.getBlockConfidence(),
                            builder.region(points), prefix + "/BlockInfo/BlockDetails/" + i);
                    if (block.getBlockId() != null) nativeBlocks.putIfAbsent(block.getBlockId(), id);
                    hasText = true;
                }
            }
            if (image.getKvInfo() != null && image.getKvInfo().getKvDetails() != null) {
                var entries = image.getKvInfo().getKvDetails().entrySet().stream().sorted(Map.Entry.comparingByKey()).toList();
                for (var entry : entries) {
                    var field = entry.getValue();
                    if (field == null || field.getValue() == null || field.getValue().isBlank()) continue;
                    List<Point> points = OcrGeometry.points(field.getValuePoints(), p -> p.getX(), p -> p.getY());
                    var rect = field.getValueRect();
                    if (points.isEmpty() && rect != null) points = OcrGeometry.centeredRectangle(rect.getCenterX(),
                            rect.getCenterY(), rect.getWidth(), rect.getHeight(), field.getValueAngle());
                    String key = field.getKeyName() == null || field.getKeyName().isBlank() ? entry.getKey() : field.getKeyName();
                    builder.field(key, field.getValue(), field.getValueConfidence(), builder.region(points),
                            prefix + "/KvInfo/KvDetails/" + OcrLayoutBuilder.pointerToken(entry.getKey()));
                }
            }
            if (image.getTableInfo() != null && image.getTableInfo().getTableDetails() != null) {
                var tables = image.getTableInfo().getTableDetails();
                for (int t = 0; t < tables.size(); t++) {
                    var table = tables.get(t);
                    String path = prefix + "/TableInfo/TableDetails/" + t;
                    List<Cell> cells = new ArrayList<>();
                    int rows = table.getRowCount() == null ? 0 : table.getRowCount();
                    int columns = table.getColumnCount() == null ? 0 : table.getColumnCount();
                    if (table.getCellDetails() != null) for (int c = 0; c < table.getCellDetails().size(); c++) {
                        var cell = table.getCellDetails().get(c);
                        int rowEnd = cell.getRowEnd() + 1, columnEnd = cell.getColumnEnd() + 1;
                        rows = Math.max(rows, rowEnd); columns = Math.max(columns, columnEnd);
                        List<Point> points = OcrGeometry.points(cell.getCellPoints(), p -> p.getX(), p -> p.getY());
                        var rect = cell.getCellRect();
                        if (points.isEmpty() && rect != null) points = OcrGeometry.centeredRectangle(rect.getCenterX(),
                                rect.getCenterY(), rect.getWidth(), rect.getHeight(), cell.getCellAngle());
                        List<String> refs = cell.getBlockList() == null ? List.of() : cell.getBlockList().stream()
                                .map(nativeBlocks::get).filter(java.util.Objects::nonNull).toList();
                        cells.add(builder.cell(cell.getRowStart(), cell.getColumnStart(), rowEnd - cell.getRowStart(),
                                columnEnd - cell.getColumnStart(), cell.getCellContent(), null, builder.region(points),
                                path + "/CellDetails/" + c, refs));
                    }
                    List<Point> points = OcrGeometry.points(table.getTablePoints(), p -> p.getX(), p -> p.getY());
                    var rect = table.getTableRect();
                    if (points.isEmpty() && rect != null) points = OcrGeometry.centeredRectangle(rect.getCenterX(),
                            rect.getCenterY(), rect.getWidth(), rect.getHeight(), 0);
                    builder.table(rows, columns, cells, builder.region(points), path);
                }
            }
        }
        if (!hasText && data.getContent() != null && !data.getContent().isBlank()) {
            builder.block(BlockKind.TEXT, data.getContent(), null, null, "/Data/Content");
        }
        return builder.build(request.recognitionType());
    }
}
