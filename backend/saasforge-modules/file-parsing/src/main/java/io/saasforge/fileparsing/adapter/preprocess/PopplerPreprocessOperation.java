package io.saasforge.fileparsing.adapter.preprocess;

import io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessIdentity;
import io.saasforge.fileparsing.core.transform.FileParseImplementationDigests;
import io.saasforge.fileparsing.port.FileParsePreprocessOperation;
import io.saasforge.common.crypto.Sha256Digests;
import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Server-only fixed argv adapter. No shell, uploaded executable, configurable URL or implicit fallback. */
public final class PopplerPreprocessOperation implements FileParsePreprocessOperation {
    private final Path executable;
    private final String version;
    private final Path workRoot;
    private final FileParsePreprocessIdentity identity;
    public PopplerPreprocessOperation(Path executable, String version, Path workRoot) {
        if (executable == null || !executable.isAbsolute() || workRoot == null || !workRoot.isAbsolute()
                || version == null || !version.matches("[0-9]+\\.[0-9]+\\.[0-9]+")) throw new IllegalArgumentException("Poppler requires absolute server paths and exact version");
        this.executable = executable.normalize(); this.version = version; this.workRoot = workRoot.normalize();
        String binaryDigest;
        try { binaryDigest = Files.isRegularFile(executable) ? Sha256Digests.bytes(Files.readAllBytes(executable)) : "missing"; }
        catch (IOException error) { throw failure(FileParsePreprocessFailure.Kind.CONFIGURATION, "FILE_PARSE_POPPLER_UNAVAILABLE", error); }
        identity = new FileParsePreprocessIdentity("poppler.render", version, Sha256Digests.framed(binaryDigest, version,
                FileParseImplementationDigests.of(PopplerPreprocessOperation.class, PreprocessParameters.class)));
    }
    @Override public FileParsePreprocessIdentity identity() { return identity; }
    @Override public void requireAvailable() {
        if (!Files.isExecutable(executable) || !Files.isDirectory(workRoot) || !Files.isWritable(workRoot))
            throw failure(FileParsePreprocessFailure.Kind.CONFIGURATION, "FILE_PARSE_POPPLER_UNAVAILABLE", null);
        Path work = null;
        try {
            work = Files.createTempDirectory(workRoot, "poppler-probe-");
            Path log = work.resolve("version.txt");
            run(List.of(executable.toString(), "-v"), work, log, null, Duration.ofSeconds(5), 8192);
            if (!Files.readString(log).contains("pdftoppm version " + version + "\n"))
                throw failure(FileParsePreprocessFailure.Kind.CONFIGURATION, "FILE_PARSE_POPPLER_VERSION_CHANGED", null);
            String digest = Sha256Digests.framed(Sha256Digests.bytes(Files.readAllBytes(executable)), version,
                    FileParseImplementationDigests.of(PopplerPreprocessOperation.class, PreprocessParameters.class));
            if (!digest.equals(identity.digest())) throw failure(FileParsePreprocessFailure.Kind.CONFIGURATION, "FILE_PARSE_POPPLER_BINARY_CHANGED", null);
        } catch (IOException error) { throw failure(FileParsePreprocessFailure.Kind.CONFIGURATION, "FILE_PARSE_POPPLER_UNAVAILABLE", error); }
        finally { cleanup(work); }
    }
    @Override public Output execute(Input input, Map<String, Object> parameters) {
        requireAvailable();
        PreprocessParameters.keys(parameters, "dpi", "maxPixels", "maxOutputBytes", "timeoutSeconds");
        int dpi = (int) PreprocessParameters.number(parameters, "dpi", 150, 600);
        long pixels = PreprocessParameters.number(parameters, "maxPixels", 40000000, 40000000);
        long maximumBytes = PreprocessParameters.number(parameters, "maxOutputBytes", 67108864, 67108864);
        long seconds = PreprocessParameters.number(parameters, "timeoutSeconds", 60, 300);
        if (!"application/pdf".equals(input.contentType()) || input.pageIndex() == null || input.pageIndex() < 0 || input.pageIndex() > 9999 || input.bytes().length > 67108864)
            throw failure(FileParsePreprocessFailure.Kind.SOURCE, "FILE_PARSE_POPPLER_INPUT_INVALID", null);
        Path work = null;
        try {
            work = Files.createTempDirectory(workRoot, "poppler-page-");
            Path source = work.resolve("source.pdf"), prefix = work.resolve("page"), output = work.resolve("page.png");
            Files.write(source, input.bytes());
            String page = Integer.toString(input.pageIndex() + 1);
            PageRaster raster;
            try (var document = org.apache.pdfbox.Loader.loadPDF(input.bytes())) {
                if (document.isEncrypted() && !document.getCurrentAccessPermission().canExtractContent())
                    throw failure(FileParsePreprocessFailure.Kind.AUTHORIZATION, "FILE_PARSE_PDF_ENCRYPTED", null);
                if (input.pageIndex() >= document.getNumberOfPages()) throw failure(FileParsePreprocessFailure.Kind.SOURCE, "FILE_PARSE_PDF_PAGE_INVALID", null);
                raster = PageRaster.from(document.getPage(input.pageIndex()), dpi, pixels);
            }
            run(List.of(executable.toString(), "-f", page, "-l", page, "-singlefile", "-cropbox", "-r", Integer.toString(dpi), "-png",
                    source.toString(), prefix.toString()),
                    work, work.resolve("stderr.txt"), output, Duration.ofSeconds(seconds), maximumBytes);
            if (!Files.isRegularFile(output) || Files.size(output) > maximumBytes) throw failure(FileParsePreprocessFailure.Kind.BUDGET, "FILE_PARSE_POPPLER_OUTPUT_BUDGET", null);
            byte[] bytes = Files.readAllBytes(output);
            try (var stream = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
                var readers = ImageIO.getImageReaders(stream);
                if (!readers.hasNext()) throw failure(FileParsePreprocessFailure.Kind.ENCODING, "FILE_PARSE_POPPLER_OUTPUT_INVALID", null);
                var reader = readers.next();
                try {
                    reader.setInput(stream); int width = reader.getWidth(0), height = reader.getHeight(0);
                    if ((long) width * height > pixels) throw failure(FileParsePreprocessFailure.Kind.BUDGET, "FILE_PARSE_POPPLER_OUTPUT_BUDGET", null);
                    if (width != raster.outputWidth() || height != raster.outputHeight())
                        throw failure(FileParsePreprocessFailure.Kind.GEOMETRY, "FILE_PARSE_POPPLER_PAGE_GEOMETRY_MISMATCH", null);
                    return new Output(bytes, "image/png", FileParseAffineGeometry.scale(raster.referenceWidth(), raster.referenceHeight(), width, height),
                            Map.of("pdfPageIndex", input.pageIndex(), "renderer", "poppler", "rendererVersion", version, "dpi", dpi,
                                    "pdfPageGeometry", raster.facts()));
                } finally { reader.dispose(); }
            }
        } catch (org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException error) {
            throw failure(FileParsePreprocessFailure.Kind.AUTHORIZATION, "FILE_PARSE_PDF_ENCRYPTED", error);
        } catch (IOException error) { throw failure(FileParsePreprocessFailure.Kind.STRUCTURE, "FILE_PARSE_POPPLER_RENDER_FAILED", error); }
        finally { cleanup(work); }
    }
    /** Poppler rounds its CropBox raster up; PDFBox's reference grid rounds down at the same DPI. */
    private record PageRaster(int referenceWidth, int referenceHeight, int outputWidth, int outputHeight, Map<String,Object> facts) {
        static PageRaster from(org.apache.pdfbox.pdmodel.PDPage page, int dpi, long maximumPixels) {
            var crop = page.getCropBox();
            double width = crop.getWidth() * dpi / 72d, height = crop.getHeight() * dpi / 72d;
            int rotation = page.getRotation();
            if (!Double.isFinite(width) || !Double.isFinite(height) || width <= 0 || height <= 0
                    || rotation != 0 && rotation != 90 && rotation != 180 && rotation != 270)
                throw failure(FileParsePreprocessFailure.Kind.GEOMETRY, "FILE_PARSE_POPPLER_PAGE_GEOMETRY_INVALID", null);
            double pixelWidth = Math.ceil(width), pixelHeight = Math.ceil(height);
            if (pixelWidth * pixelHeight > maximumPixels)
                throw failure(FileParsePreprocessFailure.Kind.BUDGET, "FILE_PARSE_POPPLER_OUTPUT_BUDGET", null);
            int outputWidth = (int)pixelWidth, outputHeight = (int)pixelHeight;
            int referenceWidth = Math.max(1,(int)Math.floor(crop.getWidth() * (dpi / 72f)));
            int referenceHeight = Math.max(1,(int)Math.floor(crop.getHeight() * (dpi / 72f)));
            if (rotation == 90 || rotation == 270) {
                int swap = outputWidth; outputWidth = outputHeight; outputHeight = swap;
                swap = referenceWidth; referenceWidth = referenceHeight; referenceHeight = swap;
            }
            Map<String,Object> facts = Map.of("coordinateSpace","ROTATED_CROP_BOX","cropBox",box(crop),"mediaBox",box(page.getMediaBox()),
                    "rotation",rotation,"userUnit",page.getUserUnit(),"dpi",dpi,
                    "referenceRaster",Map.of("width",referenceWidth,"height",referenceHeight),
                    "outputRaster",Map.of("width",outputWidth,"height",outputHeight));
            return new PageRaster(referenceWidth,referenceHeight,outputWidth,outputHeight,facts);
        }
        private static Map<String,Object> box(org.apache.pdfbox.pdmodel.common.PDRectangle box) {
            return Map.of("x",box.getLowerLeftX(),"y",box.getLowerLeftY(),"width",box.getWidth(),"height",box.getHeight());
        }
    }
    private static void run(List<String> argv, Path work, Path log, Path output, Duration timeout, long maximumBytes) throws IOException {
        Process process = new ProcessBuilder(argv).directory(work.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        long deadline = System.nanoTime() + timeout.toNanos();
        try {
            while (!process.waitFor(25, TimeUnit.MILLISECONDS)) {
                if (System.nanoTime() >= deadline) throw failure(FileParsePreprocessFailure.Kind.TEMPORARY, "FILE_PARSE_POPPLER_TIMEOUT", null);
                if (Files.size(log) > 65536 || output != null && Files.exists(output) && Files.size(output) > maximumBytes)
                    throw failure(FileParsePreprocessFailure.Kind.BUDGET, "FILE_PARSE_POPPLER_OUTPUT_BUDGET", null);
            }
            if (Files.size(log) > Math.min(maximumBytes, 65536) || output != null && Files.exists(output) && Files.size(output) > maximumBytes)
                throw failure(FileParsePreprocessFailure.Kind.BUDGET, "FILE_PARSE_POPPLER_OUTPUT_BUDGET", null);
            if (process.exitValue() != 0) throw failure(FileParsePreprocessFailure.Kind.STRUCTURE, "FILE_PARSE_POPPLER_PROCESS_FAILED", null);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt(); throw failure(FileParsePreprocessFailure.Kind.TEMPORARY, "FILE_PARSE_PREPROCESS_INTERRUPTED", error);
        } finally {
            process.descendants().forEach(child -> child.destroyForcibly());
            if (process.isAlive()) {
                process.destroyForcibly();
                boolean interrupted = Thread.interrupted();
                try {
                    if (!process.waitFor(2, TimeUnit.SECONDS)) throw failure(FileParsePreprocessFailure.Kind.TEMPORARY, "FILE_PARSE_POPPLER_TERMINATION_FAILED", null);
                } catch (InterruptedException error) { interrupted = true; }
                finally { if (interrupted) Thread.currentThread().interrupt(); }
            }
        }
    }
    private static void cleanup(Path work) {
        if (work == null) return;
        try (var files = Files.walk(work)) {
            for (Path path : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        } catch (IOException error) { throw failure(FileParsePreprocessFailure.Kind.TEMPORARY, "FILE_PARSE_POPPLER_CLEANUP_FAILED", error); }
    }
    private static FileParsePreprocessFailure failure(FileParsePreprocessFailure.Kind kind, String code, Throwable cause) { return new FileParsePreprocessFailure(kind, code, cause); }
}
