package io.saasforge.pdf.adapter.pdf;

import java.awt.geom.GeneralPath;
import java.awt.geom.Point2D;
import java.io.IOException;
import java.util.List;
import java.util.Set;

import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine;
import org.apache.pdfbox.contentstream.PDFStreamEngine;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.contentstream.operator.OperatorName;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroup;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.pdmodel.graphics.state.PDGraphicsState;

/** Interprets path operators against the text pass's graphics state without rendering the page. */
final class PdfBoxLayoutGraphics extends PDFGraphicsStreamEngine {

    private static final int MAX_CONTENT_OPERATORS = 200_000;
    private static final int MAX_CLIP_OPERATORS = 1_024;
    private static final int MAX_CLIP_SEGMENTS = 16_384;
    private static final int MAX_FORM_DEPTH = 50;
    private static final Set<String> PATH_OPERATORS = Set.of(
            OperatorName.APPEND_RECT, OperatorName.MOVE_TO, OperatorName.LINE_TO, OperatorName.CURVE_TO,
            OperatorName.CURVE_TO_REPLICATE_INITIAL_POINT, OperatorName.CURVE_TO_REPLICATE_FINAL_POINT,
            OperatorName.CLOSE_PATH, OperatorName.CLIP_NON_ZERO, OperatorName.CLIP_EVEN_ODD, OperatorName.ENDPATH,
            OperatorName.STROKE_PATH, OperatorName.CLOSE_AND_STROKE, OperatorName.FILL_NON_ZERO,
            OperatorName.LEGACY_FILL_NON_ZERO, OperatorName.FILL_EVEN_ODD, OperatorName.FILL_NON_ZERO_AND_STROKE,
            OperatorName.FILL_EVEN_ODD_AND_STROKE, OperatorName.CLOSE_FILL_NON_ZERO_AND_STROKE,
            OperatorName.CLOSE_FILL_EVEN_ODD_AND_STROKE);

    private final PDFStreamEngine textEngine;
    private PathState path = new PathState();
    private int contentOperators;
    private int clipOperators;
    private int clipSegments;

    PdfBoxLayoutGraphics(PDPage page, PDFStreamEngine textEngine) {
        super(page);
        this.textEngine = textEngine;
    }

    boolean process(Operator operator, List<COSBase> operands) throws IOException {
        if (++contentOperators > MAX_CONTENT_OPERATORS) {
            throw PdfBoxPageLayout.layoutLimit();
        }
        String name = operator.getName();
        if (PATH_OPERATORS.contains(name)) {
            processOperator(operator, operands);
            return true;
        }
        if (OperatorName.DRAW_OBJECT.equals(name)) {
            drawObject(resourceName(operands, "PDF_LAYOUT_XOBJECT_INVALID"));
            return true;
        }
        verifyTextResource(name, operands);
        return false;
    }

    @Override
    public PDGraphicsState getGraphicsState() {
        // The text engine owns q/Q, cm, resources, and the inherited form clipping state.
        return textEngine.getGraphicsState();
    }

    private void verifyTextResource(String operator, List<COSBase> operands) throws IOException {
        if (OperatorName.SET_FONT_AND_SIZE.equals(operator)) {
            var name = resourceName(operands, "PDF_LAYOUT_RESOURCE_INVALID");
            if (textEngine.getResources().getFont(name) == null) {
                throw new IOException("PDF_LAYOUT_RESOURCE_INVALID");
            }
        } else if (OperatorName.SET_GRAPHICS_STATE_PARAMS.equals(operator)) {
            var name = resourceName(operands, "PDF_LAYOUT_RESOURCE_INVALID");
            if (textEngine.getResources().getExtGState(name) == null) {
                throw new IOException("PDF_LAYOUT_RESOURCE_INVALID");
            }
        }
    }

    private static COSName resourceName(List<COSBase> operands, String failure) throws IOException {
        if (operands.isEmpty() || !(operands.getFirst() instanceof COSName name)) {
            throw new IOException(failure);
        }
        return name;
    }

    private void drawObject(COSName name) throws IOException {
        var resources = textEngine.getResources();
        if (resources.isImageXObject(name)) {
            return;
        }
        var object = resources.getXObject(name);
        if (object == null) {
            throw new IOException("PDF_LAYOUT_XOBJECT_INVALID");
        }
        if (object instanceof PDFormXObject form) {
            if (textEngine.getLevel() >= MAX_FORM_DEPTH) {
                throw PdfBoxPageLayout.layoutLimit();
            }
            textEngine.increaseLevel();
            PathState previous = path;
            path = new PathState();
            try {
                if (form instanceof PDTransparencyGroup transparency) {
                    textEngine.showTransparencyGroup(transparency);
                } else {
                    textEngine.showForm(form);
                }
            } finally {
                path = previous;
                textEngine.decreaseLevel();
            }
        }
    }

    @Override
    protected void operatorException(Operator operator, List<COSBase> operands, IOException error) throws IOException {
        throw error;
    }

    @Override
    public void appendRectangle(Point2D first, Point2D second, Point2D third, Point2D fourth) {
        moveTo((float) first.getX(), (float) first.getY());
        lineTo((float) second.getX(), (float) second.getY());
        lineTo((float) third.getX(), (float) third.getY());
        lineTo((float) fourth.getX(), (float) fourth.getY());
        closePath();
    }

    @Override
    public void moveTo(float x, float y) {
        path.outline.moveTo(x, y);
        path.segments++;
    }

    @Override
    public void lineTo(float x, float y) {
        path.outline.lineTo(x, y);
        path.segments++;
    }

    @Override
    public void curveTo(float x1, float y1, float x2, float y2, float x3, float y3) {
        path.outline.curveTo(x1, y1, x2, y2, x3, y3);
        path.segments++;
    }

    @Override
    public Point2D getCurrentPoint() {
        return path.outline.getCurrentPoint();
    }

    @Override
    public void closePath() {
        path.outline.closePath();
        path.segments++;
    }

    @Override
    public void clip(int windingRule) {
        path.windingRule = windingRule;
    }

    @Override
    public void endPath() {
        if (path.windingRule != -1 && path.segments > 0) {
            if (++clipOperators > MAX_CLIP_OPERATORS || path.segments > MAX_CLIP_SEGMENTS - clipSegments) {
                throw PdfBoxPageLayout.layoutLimit();
            }
            clipSegments += path.segments;
            path.outline.setWindingRule(path.windingRule);
            getGraphicsState().intersectClippingPath(path.outline);
        }
        path = new PathState();
    }

    @Override
    public void strokePath() {
        endPath();
    }

    @Override
    public void fillPath(int windingRule) {
        endPath();
    }

    @Override
    public void fillAndStrokePath(int windingRule) {
        endPath();
    }

    @Override
    public void drawImage(PDImage image) {
        // Native text layout does not decode or paint images.
    }

    @Override
    public void shadingFill(COSName shadingName) {
        // Shading paints without altering the current path.
    }

    private static final class PathState {
        private final GeneralPath outline = new GeneralPath();
        private int windingRule = -1;
        private int segments;
    }
}
