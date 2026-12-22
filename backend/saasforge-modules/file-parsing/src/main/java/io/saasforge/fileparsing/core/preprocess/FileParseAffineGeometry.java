package io.saasforge.fileparsing.core.preprocess;

/** Finite invertible output-pixel to source-pixel mapping; dimensions are part of the evidence. */
public record FileParseAffineGeometry(int sourceWidth, int sourceHeight, int outputWidth, int outputHeight,
        double a, double b, double c, double d, double tx, double ty) {
    public FileParseAffineGeometry {
        if (sourceWidth < 1 || sourceHeight < 1 || outputWidth < 1 || outputHeight < 1
                || !Double.isFinite(a) || !Double.isFinite(b) || !Double.isFinite(c) || !Double.isFinite(d)
                || !Double.isFinite(tx) || !Double.isFinite(ty) || Math.abs(a * d - b * c) < 1e-12) {
            throw new IllegalArgumentException("invalid affine image geometry");
        }
        for (double x : new double[]{0, outputWidth}) for (double y : new double[]{0, outputHeight}) {
            double sx = a * x + c * y + tx, sy = b * x + d * y + ty;
            if (sx < -1e-6 || sy < -1e-6 || sx > sourceWidth + 1e-6 || sy > sourceHeight + 1e-6)
                throw new IllegalArgumentException("affine output exceeds source bounds");
        }
    }
    public double[] toSource(double x, double y) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || x < 0 || y < 0 || x > outputWidth || y > outputHeight)
            throw new IllegalArgumentException("point outside output");
        return new double[]{a * x + c * y + tx, b * x + d * y + ty};
    }
    public FileParseAffineGeometry compose(FileParseAffineGeometry next) {
        if (outputWidth != next.sourceWidth || outputHeight != next.sourceHeight)
            throw new IllegalArgumentException("geometry chain dimensions differ");
        return new FileParseAffineGeometry(sourceWidth, sourceHeight, next.outputWidth, next.outputHeight,
                a * next.a + c * next.b, b * next.a + d * next.b,
                a * next.c + c * next.d, b * next.c + d * next.d,
                a * next.tx + c * next.ty + tx, b * next.tx + d * next.ty + ty);
    }
    public static FileParseAffineGeometry scale(int sw, int sh, int ow, int oh) {
        return new FileParseAffineGeometry(sw, sh, ow, oh, (double) sw / ow, 0, 0, (double) sh / oh, 0, 0);
    }
}
