package io.saasforge.fileparsing.adapter.preprocess;

import io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessIdentity;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure;
import io.saasforge.fileparsing.core.transform.FileParseImplementationDigests;
import io.saasforge.fileparsing.port.FileParsePreprocessOperation;
import io.saasforge.fileparsing.port.FileParseWorkloadGuard;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.rendering.ImageType;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.Map;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.ExecutionException;
import javax.imageio.ImageIO;

public final class PdfBoxPreprocessOperation implements FileParsePreprocessOperation {
    private final boolean normalize;
    private final FileParseWorkloadGuard guard;
    private final java.util.function.Function<PDDocument, PDFRenderer> renderers;
    public PdfBoxPreprocessOperation(boolean normalize, FileParseWorkloadGuard guard) { this(normalize, guard, PDFRenderer::new); }
    PdfBoxPreprocessOperation(boolean normalize, FileParseWorkloadGuard guard, java.util.function.Function<PDDocument, PDFRenderer> renderers) {
        this.normalize = normalize; this.guard = guard; this.renderers = java.util.Objects.requireNonNull(renderers);
    }
    public static FileParsePreprocessIdentity descriptor(boolean normalize) {
        return new FileParsePreprocessIdentity(normalize ? "pdfbox.normalize" : "pdfbox.render", "1-pdfbox-" + org.apache.pdfbox.util.Version.getVersion(),
                FileParseImplementationDigests.of(PdfBoxPreprocessOperation.class, PreprocessParameters.class, FileParseAffineGeometry.class, org.apache.pdfbox.rendering.PDFRenderer.class, org.apache.pdfbox.Loader.class));
    }
    @Override public FileParsePreprocessIdentity identity() { return descriptor(normalize); }
    @Override public Output executeAdmitted(Input input, Map<String,Object> parameters) {
        if (input.bytes().length > 67108864 || !"application/pdf".equals(input.contentType())) throw failure(FileParsePreprocessFailure.Kind.BUDGET,"FILE_PARSE_PDF_INPUT_LIMIT",null);
        PreprocessParameters.keys(parameters,"dpi","maxPages","maxPixels","maxOutputBytes","timeoutSeconds");
        PreprocessParameters.number(parameters,"timeoutSeconds",60,300);
        if(Thread.currentThread().isInterrupted())throw failure(FileParsePreprocessFailure.Kind.TEMPORARY,"FILE_PARSE_PREPROCESS_INTERRUPTED",null);
        return process(input,(int)PreprocessParameters.number(parameters,"dpi",150,600),(int)PreprocessParameters.number(parameters,"maxPages",200,10000),
                PreprocessParameters.number(parameters,"maxPixels",40000000,100000000),PreprocessParameters.number(parameters,"maxOutputBytes",67108864,67108864));
    }
    @Override public Output execute(Input input, Map<String, Object> parameters) {
        if (input.bytes().length > 67108864 || !"application/pdf".equals(input.contentType())) throw failure(FileParsePreprocessFailure.Kind.BUDGET, "FILE_PARSE_PDF_INPUT_LIMIT", null);
        PreprocessParameters.keys(parameters, "dpi", "maxPages", "maxPixels", "maxOutputBytes", "timeoutSeconds");
        int dpi = (int) PreprocessParameters.number(parameters, "dpi", 150, 600);
        int pages = (int) PreprocessParameters.number(parameters, "maxPages", 200, 10000);
        long pixels = PreprocessParameters.number(parameters, "maxPixels", 40000000, 100000000);
        long bytes = PreprocessParameters.number(parameters, "maxOutputBytes", 67108864, 67108864);
        long seconds = PreprocessParameters.number(parameters, "timeoutSeconds", 60, 300);
        var permit = new io.saasforge.fileparsing.adapter.capability.PdfRenderPermitLease(guard.acquirePdfRenderPermit());
        var executor = Executors.newSingleThreadExecutor(r -> { var thread = new Thread(r, "file-parse-pdf-unit"); thread.setDaemon(true); return thread; });
        var future = new java.util.concurrent.FutureTask<Output>(() -> {
            if (!permit.tryTransferToTask()) throw new java.util.concurrent.CancellationException();
            try { return process(input, dpi, pages, pixels, bytes); } finally { permit.releaseFromTask(); }
        }) {
            @Override protected void done() { if (isCancelled()) permit.releaseFromCaller(); }
        };
        executor.execute(future);
        try { return future.get(seconds, TimeUnit.SECONDS); }
        catch (TimeoutException exception) { throw failure(FileParsePreprocessFailure.Kind.TEMPORARY, "FILE_PARSE_PDF_RENDER_TIMEOUT", exception); }
        catch (InterruptedException exception) { Thread.currentThread().interrupt(); throw failure(FileParsePreprocessFailure.Kind.TEMPORARY, "FILE_PARSE_PREPROCESS_INTERRUPTED", exception); }
        catch (ExecutionException exception) {
            if (exception.getCause() instanceof RuntimeException runtime) throw runtime;
            throw failure(FileParsePreprocessFailure.Kind.CONFIGURATION, "FILE_PARSE_PDF_EXECUTION_FAILED", exception.getCause());
        } finally { future.cancel(true); executor.shutdownNow(); }
    }
    private Output process(Input input, int dpi, int pages, long pixels, long maximumBytes) {
        try (PDDocument document = Loader.loadPDF(input.bytes())) {
            if (document.isEncrypted() && !document.getCurrentAccessPermission().canExtractContent())
                throw failure(FileParsePreprocessFailure.Kind.AUTHORIZATION, "FILE_PARSE_PDF_ENCRYPTED", null);
            if (document.getNumberOfPages() < 1 || document.getNumberOfPages() > pages)
                throw failure(FileParsePreprocessFailure.Kind.BUDGET, "FILE_PARSE_PDF_PAGE_LIMIT_EXCEEDED", null);
            var output = new ByteArrayOutputStream();
            if (normalize) {
                var boxes = pageBoxes(document);
                document.save(output);
                if (output.size() > maximumBytes) throw failure(FileParsePreprocessFailure.Kind.BUDGET, "FILE_PARSE_PREPROCESS_BYTE_LIMIT", null);
                try (var checked = Loader.loadPDF(output.toByteArray())) {
                    if (!boxes.equals(pageBoxes(checked))) throw failure(FileParsePreprocessFailure.Kind.GEOMETRY, "FILE_PARSE_PDF_PAGE_MAPPING_CHANGED", null);
                }
                return new Output(output.toByteArray(), "application/pdf", null, Map.of("pageCount", document.getNumberOfPages(), "pageBoxes", boxes));
            }
            if (input.pageIndex() == null || input.pageIndex() < 0 || input.pageIndex() >= document.getNumberOfPages())
                throw failure(FileParsePreprocessFailure.Kind.SOURCE, "FILE_PARSE_PDF_PAGE_INVALID", null);
            var page = document.getPage(input.pageIndex());
            double w = page.getCropBox().getWidth() * dpi / 72d, h = page.getCropBox().getHeight() * dpi / 72d;
            if (!Double.isFinite(w * h) || w * h > pixels) throw failure(FileParsePreprocessFailure.Kind.BUDGET, "FILE_PARSE_PDF_PIXEL_LIMIT", null);
            java.awt.image.BufferedImage image;
            try { image = renderers.apply(document).renderImageWithDPI(input.pageIndex(), dpi, ImageType.RGB); }
            catch (IOException exception) { throw failure(FileParsePreprocessFailure.Kind.FONT_RENDER, "FILE_PARSE_PDF_RENDER_FAILED", exception); }
            ImageIO.write(image, "png", output);
            if (output.size() > maximumBytes) throw failure(FileParsePreprocessFailure.Kind.BUDGET, "FILE_PARSE_PREPROCESS_BYTE_LIMIT", null);
            return new Output(output.toByteArray(), "image/png", FileParseAffineGeometry.scale(image.getWidth(), image.getHeight(), image.getWidth(), image.getHeight()),
                    Map.of("pdfPageIndex", input.pageIndex(), "pdfPageBox", pageBoxes(document).get(input.pageIndex()), "dpi", dpi));
        } catch (InvalidPasswordException exception) { throw failure(FileParsePreprocessFailure.Kind.AUTHORIZATION, "FILE_PARSE_PDF_ENCRYPTED", exception); }
        catch (IOException exception) { throw failure(FileParsePreprocessFailure.Kind.STRUCTURE, "FILE_PARSE_PDF_DAMAGED", exception); }
    }
    private static List<List<BigDecimal>> pageBoxes(PDDocument document) {
        List<List<BigDecimal>> boxes = new ArrayList<>();
        for (var page : document.getPages()) {
            var box = page.getCropBox(); var media = page.getMediaBox();
            boxes.add(List.of(box.getLowerLeftX(), box.getLowerLeftY(), box.getWidth(), box.getHeight(),
                    media.getLowerLeftX(), media.getLowerLeftY(), media.getWidth(), media.getHeight(), (float) page.getRotation(), page.getUserUnit())
                    .stream().map(PdfBoxPreprocessOperation::metadataNumber).toList());
        }
        return List.copyOf(boxes);
    }
    private static BigDecimal metadataNumber(float value) {
        if (!Float.isFinite(value)) throw failure(FileParsePreprocessFailure.Kind.GEOMETRY, "FILE_PARSE_PDF_PAGE_MAPPING_CHANGED", null);
        // Match the Float decimal spelling persisted by JSON, rather than promoting its binary approximation.
        return new BigDecimal(Float.toString(value));
    }
    private static FileParsePreprocessFailure failure(FileParsePreprocessFailure.Kind kind, String code, Throwable error) { return new FileParsePreprocessFailure(kind, code, error); }
}
