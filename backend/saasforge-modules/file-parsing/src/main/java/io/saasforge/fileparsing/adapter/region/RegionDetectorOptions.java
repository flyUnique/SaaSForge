package io.saasforge.fileparsing.adapter.region;

import io.saasforge.fileparsing.core.region.FileParseNormalizedRectangle;
import java.math.BigDecimal;
import java.util.Map;
import java.util.Set;

/** Strict numeric parsing shared by bounded local/service detection mechanisms. */
final class RegionDetectorOptions {
    private RegionDetectorOptions() { }

    static void keys(Map<?, ?> options, String... keys) {
        if (!Set.of(keys).containsAll(options.keySet())) throw new IllegalArgumentException("unknown region detector option");
    }

    static int integer(Map<?, ?> options, String key, int fallback, int minimum, int maximum) {
        Object value = options.get(key);
        if (value == null) return fallback;
        try {
            if (!(value instanceof Number number)) throw new IllegalArgumentException("region option must be numeric: " + key);
            int parsed = new BigDecimal(number.toString()).intValueExact();
            if (parsed < minimum || parsed > maximum) throw new IllegalArgumentException("region option exceeds bounds: " + key);
            return parsed;
        } catch (ArithmeticException | NumberFormatException exception) {
            throw new IllegalArgumentException("region option must be a bounded integer: " + key);
        }
    }

    static double number(Map<?, ?> options, String key, double fallback, double minimum, double maximum) {
        Object value = options.get(key);
        if (value == null) return fallback;
        if (!(value instanceof Number number) || !Double.isFinite(number.doubleValue())
                || number.doubleValue() < minimum || number.doubleValue() > maximum) {
            throw new IllegalArgumentException("region option must be finite and bounded: " + key);
        }
        return number.doubleValue();
    }

    static String choice(Map<?, ?> options, String key, String... choices) {
        if (!(options.get(key) instanceof String text) || !Set.of(choices).contains(text)) {
            throw new IllegalArgumentException("region option requires explicit supported value: " + key);
        }
        return text;
    }

    static FileParseNormalizedRectangle pixels(double x, double y, double width, double height, int sourceWidth, int sourceHeight) {
        double left = origin(x, sourceWidth);
        double top = origin(y, sourceHeight);
        return new FileParseNormalizedRectangle(left, top, extent(left, x + width, sourceWidth), extent(top, y + height, sourceHeight));
    }

    // Preserve the intended floor/ceil pixel edges across double division and subtraction.
    // For example, 58 / 200 * 200 is 57.99999999999999 without this correction.
    private static double origin(double pixel, int size) {
        double normalized = pixel / size;
        double expected = Math.floor(pixel);
        for (int attempt = 0; attempt < 8; attempt++) {
            double actual = Math.floor(normalized * size);
            if (actual == expected) return normalized;
            normalized = actual < expected ? Math.nextUp(normalized) : Math.nextDown(normalized);
        }
        throw new IllegalArgumentException("region origin cannot preserve source pixel geometry");
    }

    private static double extent(double origin, double endPixel, int size) {
        double end = endPixel / size;
        double expected = Math.ceil(endPixel);
        for (int attempt = 0; attempt < 8; attempt++) {
            double extent = end - origin;
            double actual = Math.ceil((origin + extent) * size);
            if (actual == expected) return extent;
            end = actual < expected ? Math.nextUp(end) : Math.nextDown(end);
        }
        throw new IllegalArgumentException("region extent cannot preserve source pixel geometry");
    }
}
