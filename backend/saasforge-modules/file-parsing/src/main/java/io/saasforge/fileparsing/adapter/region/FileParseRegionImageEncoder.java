package io.saasforge.fileparsing.adapter.region;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;

/** Shared bounded PNG encoding for both direct and durable region processing. */
public final class FileParseRegionImageEncoder {
    private FileParseRegionImageEncoder() { }

    public static byte[] encode(BufferedImage image, long budget) {
        try {
            var output = new BoundedOutput(budget);
            if (!ImageIO.write(image, "png", output)) throw new IllegalArgumentException("region PNG encoder unavailable");
            return output.toByteArray();
        } catch (IOException exception) {
            throw new IllegalArgumentException("region encoding failed or exceeded byte budget", exception);
        }
    }

    // Named nested class so implementation fingerprints also cover the actual budget guards.
    private static final class BoundedOutput extends ByteArrayOutputStream {
        private final long budget;
        private BoundedOutput(long budget) { this.budget = budget; }

        @Override
        public synchronized void write(byte[] bytes, int offset, int length) {
            if ((long) count + length > budget) throw new IllegalArgumentException("region byte budget exceeded");
            super.write(bytes, offset, length);
        }

        @Override
        public synchronized void write(int value) {
            if ((long) count + 1 > budget) throw new IllegalArgumentException("region byte budget exceeded");
            super.write(value);
        }
    }
}
