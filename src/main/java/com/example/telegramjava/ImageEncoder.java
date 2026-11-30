package com.example.telegramjava;

import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.imageio.ImageIO;

import net.coobird.thumbnailator.Thumbnails;

/**
 * Encoding strategies. JPEGs are re-encoded at their original pixel dimensions at
 * successively lower qualities until the hard cap is met; PNGs are re-encoded losslessly.
 */
final class ImageEncoder {

    /** Visually lossless starting point, stepped down only as far as necessary. */
    static final double[] QUALITY_LADDER = {0.95, 0.90, 0.85, 0.82};

    private ImageEncoder() {
    }

    /** Encoded bytes plus the settings actually used, for reporting. */
    record Encoded(byte[] bytes, double quality, boolean pixelExact) {
    }

    /**
     * Re-encodes a JPEG at full resolution. Returns the smallest candidate that fits
     * under {@code maxBytes}, preferring the highest quality that reaches the soft
     * {@code targetBytes}, or {@code null} when even the quality floor exceeds the cap.
     */
    static Encoded jpeg(Path source, byte[] original, long targetBytes, long maxBytes,
                        double minQuality) throws IOException {
        BufferedImage image = requireImage(source);
        List<byte[]> metadata = JpegSegments.readMetadata(original);
        Encoded best = null;
        for (double quality : ladder(minQuality)) {
            byte[] bytes = encodeJpeg(image, quality);
            if (!metadata.isEmpty()) {
                bytes = JpegSegments.writeWithMetadata(bytes, metadata);
            }
            if (bytes.length > maxBytes) {
                continue;
            }
            if (bytes.length <= targetBytes) {
                return new Encoded(bytes, quality, false);
            }
            if (best == null || bytes.length < best.bytes().length) {
                best = new Encoded(bytes, quality, false);
            }
        }
        return best;
    }

    /** Lossless, pixel-exact re-encode of a PNG (metadata chunks are carried over). */
    static Encoded png(Path source, byte[] original) throws IOException {
        BufferedImage image = requireImage(source);
        byte[] bytes = encodePng(image);
        return new Encoded(PngChunks.writeWithAncillary(bytes, PngChunks.readAncillary(original)),
                1.0, true);
    }

    /**
     * Bit-exact pixel mode. JPEG cannot be re-encoded losslessly in the same format,
     * so the pixels are written as PNG; this usually cannot reach the 1-2 MB target.
     */
    static Encoded lossless(Path source, byte[] original) throws IOException {
        return png(source, original);
    }

    private static BufferedImage requireImage(Path source) throws IOException {
        BufferedImage image = ImageIO.read(source.toFile());
        if (image == null) {
            throw new IOException("unreadable or unsupported image data");
        }
        return image;
    }

    private static byte[] encodeJpeg(BufferedImage image, double quality) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Thumbnails.of(image)
                .scale(1.0)
                .outputFormat("jpg")
                .outputQuality(quality)
                .toOutputStream(out);
        return out.toByteArray();
    }

    private static byte[] encodePng(BufferedImage image) throws IOException {
        byte[] direct = writePng(image);
        // A palette is a genuine lossless win for screenshots, icons and simple photos.
        BufferedImage indexed = indexIfPossible(image);
        if (indexed == null) {
            return direct;
        }
        byte[] optimized = writePng(indexed);
        return optimized.length < direct.length ? optimized : direct;
    }

    private static byte[] writePng(BufferedImage image) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!ImageIO.write(image, "png", out)) {
            throw new IOException("no PNG writer is available");
        }
        return out.toByteArray();
    }

    /** Returns an exact-palette copy when the image uses at most 256 opaque colours. */
    private static BufferedImage indexIfPossible(BufferedImage image) {
        int width = image.getWidth();
        int height = image.getHeight();
        Map<Integer, Integer> palette = new LinkedHashMap<>();
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int argb = image.getRGB(x, y);
                if ((argb >>> 24) != 0xFF) {
                    return null;
                }
                if (!palette.containsKey(argb)) {
                    if (palette.size() == 256) {
                        return null;
                    }
                    palette.put(argb, palette.size());
                }
            }
        }
        byte[] red = new byte[palette.size()];
        byte[] green = new byte[palette.size()];
        byte[] blue = new byte[palette.size()];
        for (Map.Entry<Integer, Integer> entry : palette.entrySet()) {
            int argb = entry.getKey();
            int index = entry.getValue();
            red[index] = (byte) ((argb >>> 16) & 0xFF);
            green[index] = (byte) ((argb >>> 8) & 0xFF);
            blue[index] = (byte) (argb & 0xFF);
        }
        IndexColorModel colors = new IndexColorModel(8, palette.size(), red, green, blue);
        BufferedImage indexed = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_INDEXED, colors);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                indexed.setRGB(x, y, image.getRGB(x, y));
            }
        }
        return indexed;
    }

    private static double[] ladder(double minQuality) {
        List<Double> qualities = new ArrayList<>();
        for (double quality : QUALITY_LADDER) {
            if (quality >= minQuality - 1e-9) {
                qualities.add(quality);
            }
        }
        if (qualities.isEmpty()) {
            qualities.add(minQuality);
        }
        return qualities.stream().mapToDouble(Double::doubleValue).toArray();
    }
}
