package io.saasforge.pdf.adapter.pdf;

import java.awt.geom.AffineTransform;
import java.awt.geom.Area;
import java.awt.geom.Rectangle2D;
import java.io.IOException;
import java.io.Serial;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType3Font;
import org.apache.pdfbox.pdmodel.font.PDVectorFont;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.apache.pdfbox.util.Matrix;
import org.apache.pdfbox.util.Vector;

/** Native glyph layout in the displayed page's effective CropBox. */
public final class PdfBoxPageLayout {

    private static final int MAX_GLYPHS = 100_000;
    private static final int MAX_TEXT_CHARS = 256_000;
    private static final int MAX_BLOCKS = 10_000;
    private static final int MAX_CACHED_OUTLINES = 4_096;

    private PdfBoxPageLayout() {
    }

    public static Page extract(PDDocument document, int pageIndex) throws IOException {
        Objects.requireNonNull(document, "document");
        checkInterrupted();
        if (pageIndex < 0 || pageIndex >= document.getNumberOfPages()) {
            throw new IllegalArgumentException("PDF_PAGE_INDEX_INVALID");
        }
        if (document.isEncrypted() && !document.getCurrentAccessPermission().canExtractContent()) {
            throw new IllegalArgumentException("PDF_EXTRACTION_DENIED");
        }

        var page = document.getPage(pageIndex);
        PDRectangle crop = page.getCropBox();
        if (!Float.isFinite(crop.getWidth()) || crop.getWidth() <= 0
                || !Float.isFinite(crop.getHeight()) || crop.getHeight() <= 0) {
            throw new IllegalArgumentException("PDF_PAGE_GEOMETRY_INVALID");
        }
        var stripper = new LayoutStripper(page, crop);
        stripper.setStartPage(pageIndex + 1);
        stripper.setEndPage(pageIndex + 1);
        stripper.writeText(document, Writer.nullWriter());
        checkInterrupted();
        return stripper.layout();
    }

    public record Page(List<Block> blocks) {
        public Page {
            blocks = List.copyOf(blocks);
        }
    }

    /** Normalized top-left coordinates in the effective CropBox after page rotation. */
    public record Block(String text, double left, double top, double right, double bottom) {
    }

    public static final class TextClipUnsupportedException extends IOException {

        @Serial
        private static final long serialVersionUID = 1L;

        TextClipUnsupportedException() {
            super("PDF_LAYOUT_TEXT_CLIP_UNSUPPORTED");
        }
    }

    private static final class LayoutStripper extends PDFTextStripper {
        private final PdfBoxLayoutGraphics graphicsOperators;
        private final AffineTransform display;
        private final Map<GlyphCode, Rectangle2D> outlines = new HashMap<>();
        private final Map<TextPosition, Rectangle2D> visibleBounds = new IdentityHashMap<>();
        private final List<PositionedBlock> blocks = new ArrayList<>();
        private final StringBuilder text = new StringBuilder();
        private Rectangle2D glyphBounds;
        private Rectangle2D blockBounds;
        private TextPosition previous;
        private int glyphCount;
        private int textChars;
        private boolean wordSeparator;
        private double blockBaseline;

        private LayoutStripper(PDPage page, PDRectangle crop) {
            this.graphicsOperators = new PdfBoxLayoutGraphics(page, this);
            this.display = displayTransform(crop, page.getRotation());
            setSortByPosition(true);
            setShouldSeparateByBeads(false);
        }

        @Override
        protected void processOperator(Operator operator, List<COSBase> operands) throws IOException {
            checkInterrupted();
            if (!graphicsOperators.process(operator, operands)) {
                super.processOperator(operator, operands);
            }
        }

        @Override
        protected void operatorException(Operator operator, List<COSBase> operands, IOException error)
                throws IOException {
            throw error;
        }

        @Override
        protected void showGlyph(Matrix matrix, PDFont font, int code, Vector displacement) throws IOException {
            checkInterrupted();
            if (++glyphCount > MAX_GLYPHS) {
                throw layoutLimit();
            }
            var graphics = getGraphicsState();
            var mode = graphics.getTextState().getRenderingMode();
            if (mode.isClip()) {
                throw new TextClipUnsupportedException();
            }
            if (!(mode.isFill() && graphics.getNonStrokeAlphaConstant() > 0)
                    && !(mode.isStroke() && graphics.getAlphaConstant() > 0)) {
                return;
            }

            Rectangle2D outline = outline(font, code);
            if (!hasArea(outline)) {
                return;
            }
            var transform = glyphTransform(matrix, font, code, displacement);
            Rectangle2D pageBounds = transform.createTransformedShape(outline).getBounds2D();
            Area clip = graphics.getCurrentClippingPath();
            if (!hasArea(pageBounds) || !clip.intersects(pageBounds)) {
                return;
            }
            if (!clip.contains(pageBounds)) {
                var shape = font instanceof PDVectorFont vectorFont ? vectorFont.getNormalizedPath(code) : outline;
                if (shape == null) {
                    return;
                }
                var visible = new Area(transform.createTransformedShape(shape));
                visible.intersect(clip);
                pageBounds = visible.getBounds2D();
            }
            glyphBounds = pageBounds;
            super.showGlyph(matrix, font, code, displacement);
        }

        private Rectangle2D outline(PDFont font, int code) throws IOException {
            var key = new GlyphCode(font, code);
            Rectangle2D bounds = outlines.get(key);
            if (bounds != null) {
                return bounds;
            }
            bounds = new Rectangle2D.Double();
            if (font instanceof PDVectorFont vectorFont) {
                var path = vectorFont.getNormalizedPath(code);
                if (path != null) {
                    bounds = new Area(path).getBounds2D();
                }
            } else if (font instanceof PDType3Font type3) {
                var procedure = type3.getCharProc(code);
                var bbox = procedure == null ? null : procedure.getGlyphBBox();
                if (bbox != null) {
                    bounds.setRect(bbox.getLowerLeftX(), bbox.getLowerLeftY(), bbox.getWidth(), bbox.getHeight());
                } else if (procedure != null) {
                    // Type 3 glyphs using d0 do not declare a character box.
                    var fontBounds = type3.getBoundingBox();
                    bounds.setRect(fontBounds.getLowerLeftX(), fontBounds.getLowerLeftY(),
                            fontBounds.getWidth(), fontBounds.getHeight());
                }
            }
            if (outlines.size() < MAX_CACHED_OUTLINES) {
                outlines.put(key, bounds);
            }
            return bounds;
        }

        @Override
        protected void processTextPosition(TextPosition position) {
            String unicode = position.getUnicode();
            if (unicode == null || unicode.isBlank() || !hasArea(glyphBounds)) {
                return;
            }
            if (unicode.length() > MAX_TEXT_CHARS - textChars) {
                throw layoutLimit();
            }
            textChars += unicode.length();
            visibleBounds.put(position, display.createTransformedShape(glyphBounds).getBounds2D());
            super.processTextPosition(position);
        }

        @Override
        protected void writeString(String word, List<TextPosition> positions) {
            TextPosition first = positions.getFirst();
            if (previous != null && separatesBlock(previous, first)) {
                flushBlock();
            }
            if (blockBounds == null) {
                blockBaseline = first.getY();
            } else if (wordSeparator) {
                text.append(' ');
            }
            text.append(word);
            for (TextPosition position : positions) {
                Rectangle2D bounds = visibleBounds.get(position);
                if (blockBounds == null) {
                    blockBounds = (Rectangle2D) bounds.clone();
                } else {
                    blockBounds.add(bounds);
                }
                blockBaseline = Math.min(blockBaseline, position.getY());
            }
            previous = positions.getLast();
            wordSeparator = false;
        }

        @Override
        protected void writeLineSeparator() {
            flushBlock();
        }

        @Override
        protected void writeWordSeparator() {
            wordSeparator = true;
        }

        private void flushBlock() {
            if (blockBounds != null) {
                if (blocks.size() >= MAX_BLOCKS) {
                    throw layoutLimit();
                }
                var block = new Block(text.toString().strip(),
                        clamp(blockBounds.getMinX()), clamp(blockBounds.getMinY()),
                        clamp(blockBounds.getMaxX()), clamp(blockBounds.getMaxY()));
                blocks.add(new PositionedBlock(block, blockBaseline));
                text.setLength(0);
                blockBounds = null;
            }
            previous = null;
            wordSeparator = false;
        }

        private Page layout() {
            flushBlock();
            blocks.sort(Comparator.comparingDouble(PositionedBlock::baseline)
                    .thenComparingDouble(positioned -> positioned.block().left()));
            return new Page(blocks.stream().map(PositionedBlock::block).toList());
        }
    }

    private static boolean separatesBlock(TextPosition previous, TextPosition next) {
        double gap = next.getXDirAdj() - previous.getXDirAdj() - previous.getWidthDirAdj();
        double height = Math.max(previous.getHeight(), next.getHeight());
        double space = Math.max(previous.getWidthOfSpace(), next.getWidthOfSpace());
        return previous.getDir() != next.getDir() || gap > Math.max(1.5 * height, 3 * space);
    }

    private static boolean hasArea(Rectangle2D bounds) {
        return !bounds.isEmpty() && Double.isFinite(bounds.getMinX()) && Double.isFinite(bounds.getMaxX())
                && Double.isFinite(bounds.getMinY()) && Double.isFinite(bounds.getMaxY());
    }

    private static AffineTransform displayTransform(PDRectangle crop, int rotation) {
        double left = crop.getLowerLeftX();
        double bottom = crop.getLowerLeftY();
        double right = crop.getUpperRightX();
        double top = crop.getUpperRightY();
        double inverseWidth = 1.0 / crop.getWidth();
        double inverseHeight = 1.0 / crop.getHeight();
        return switch (rotation) {
            case 90 -> new AffineTransform(0, inverseWidth, inverseHeight, 0,
                    -bottom * inverseHeight, -left * inverseWidth);
            case 180 -> new AffineTransform(-inverseWidth, 0, 0, inverseHeight,
                    right * inverseWidth, -bottom * inverseHeight);
            case 270 -> new AffineTransform(0, -inverseWidth, -inverseHeight, 0,
                    top * inverseHeight, right * inverseWidth);
            default -> new AffineTransform(inverseWidth, 0, 0, -inverseHeight,
                    -left * inverseWidth, top * inverseHeight);
        };
    }

    private static double clamp(double value) {
        return Math.clamp(value, 0.0, 1.0);
    }

    private static AffineTransform glyphTransform(Matrix matrix, PDFont font, int code, Vector displacement)
            throws IOException {
        var transform = matrix.createAffineTransform();
        transform.concatenate(font.getFontMatrix().createAffineTransform());
        if (font instanceof PDVectorFont && !font.isEmbedded() && !font.isVertical()
                && !font.isStandard14() && font.hasExplicitWidth(code)) {
            // Match PDFBox's renderer when a substitute font's outline uses a different advance.
            float fontWidth = font.getWidthFromFont(code);
            float declaredWidth = displacement.getX() * 1000;
            if (declaredWidth > 0 && fontWidth > 0 && Math.abs(fontWidth - declaredWidth) > 0.0001) {
                transform.scale(declaredWidth / fontWidth, 1);
            }
        }
        return transform;
    }

    private static void checkInterrupted() throws IOException {
        if (Thread.currentThread().isInterrupted()) {
            throw new IOException("PDF_NATIVE_LAYOUT_INTERRUPTED");
        }
    }

    static IllegalArgumentException layoutLimit() {
        return new IllegalArgumentException("PDF_NATIVE_LAYOUT_LIMIT");
    }

    private record GlyphCode(PDFont font, int code) {
    }

    private record PositionedBlock(Block block, double baseline) {
    }
}
