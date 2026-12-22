package io.saasforge.ocr.adapter.provider;

import io.saasforge.ocr.domain.OcrLayout;
import io.saasforge.ocr.domain.OcrLayout.Block;
import io.saasforge.ocr.domain.OcrLayout.Cell;
import io.saasforge.ocr.domain.OcrLayout.Group;
import io.saasforge.ocr.domain.OcrLayout.Page;
import io.saasforge.ocr.domain.OcrLayout.Region;
import io.saasforge.ocr.domain.OcrLayout.Table;

import java.util.ArrayList;
import java.util.List;

/** Completes optional canonical geometry without changing text, IDs or provenance. */
public final class OcrLayoutNormalizer {
    private OcrLayoutNormalizer() { }

    public static OcrLayout normalize(OcrLayout layout, Integer inputWidth, Integer inputHeight) {
        if (layout == null) return null;
        List<Page> pages = new ArrayList<>();
        for (Page page : layout.pages()) {
            Integer width = page.width(), height = page.height();
            if (layout.pages().size() == 1 && inputWidth != null && inputHeight != null) {
                if (width != null && (!width.equals(inputWidth) || !height.equals(inputHeight))) {
                    throw new IllegalArgumentException("OCR layout dimensions disagree with the submitted image");
                }
                width = inputWidth; height = inputHeight;
            }
            final Integer w = width, h = height;
            List<Block> blocks = page.blocks().stream().map(block -> new Block(block.id(), block.kind(), block.text(),
                    block.confidence(), normalize(block.region(), w, h), block.readingOrder(), block.providerPath())).toList();
            List<Table> tables = page.tables().stream().map(table -> new Table(table.id(), table.rowCount(), table.columnCount(),
                    table.cells().stream().map(cell -> new Cell(cell.id(), cell.row(), cell.column(), cell.rowSpan(), cell.columnSpan(),
                            cell.text(), cell.confidence(), cell.sourceBlockIds(), normalize(cell.region(), w, h), cell.providerPath())).toList(),
                    normalize(table.region(), w, h), table.providerPath())).toList();
            List<Group> groups = page.groups().stream().map(group -> new Group(group.id(), group.kind(),
                    normalize(group.region(), w, h), group.fieldIds(), group.providerPath())).toList();
            pages.add(new Page(page.id(), width, height, page.rotationDegrees(), blocks, page.fields(), tables, groups));
        }
        return new OcrLayout(layout.version(), layout.providerCode(), pages);
    }

    private static Region normalize(Region region, Integer width, Integer height) {
        return region == null ? null : OcrGeometry.polygon(region.pixelPolygon(), region.frame(), width, height);
    }
}
