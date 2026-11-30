package com.example.telegramjava;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;

/**
 * Testable core of the photo compression CLI.
 *
 * <p>Only image files larger than {@link #THRESHOLD_BYTES} are candidates. A
 * candidate is re-encoded at high JPEG quality (or losslessly for non-JPEG
 * formats) and, if that is still larger than {@link #TARGET_BYTES}, progressively
 * downscaled until it fits. The compressed result is written to {@code success/};
 * if no version fits, the original is copied unchanged to {@code skipped/}.
 * Source files are never modified or deleted.</p>
 */
public class PhotoCompressor {

    /** One megabyte in bytes (binary, as used by the size rules). */
    public static final long MB = 1024L * 1024L;
    /** Files larger than this are processed; smaller/equal files are untouched. */
    public static final long THRESHOLD_BYTES = 2 * MB;
    /** Upper bound for a compressed photo (the 1-2 MB band). */
    public static final long TARGET_BYTES = 2 * MB;

    /** JPEG quality kept high for print-quality output. */
    public static final double JPEG_QUALITY = 0.90;
    /** Factor applied to each downscaling step. */
    public static final double SCALE_STEP = 0.85;
    /** Safety limit on the number of downscaling attempts. */
    public static final int MAX_SCALE_STEPS = 100;

    /** Name of the folder receiving compressed results. */
    public static final String SUCCESS_DIR = "success";
    /** Name of the folder receiving unchanged copies of photos that did not fit. */
    public static final String SKIPPED_DIR = "skipped";

    /** Supported formats (built into {@link ImageIO}; no extra dependency). */
    public static final Set<String> SUPPORTED_FORMATS =
            Set.of("jpg", "jpeg", "png", "bmp", "gif");

    /** Outcome counters and byte totals for one directory scan. */
    public static final class Result {
        public int compressed;
        public int skipped;
        public int untouched;
        public int errors;
        public long bytesBefore;
        public long bytesAfter;

        /** Total bytes saved across successfully compressed photos. */
        public long bytesSaved() {
            return bytesBefore - bytesAfter;
        }

        @Override
        public String toString() {
            return "compressed=" + compressed + ", skipped=" + skipped
                    + ", untouched=" + untouched + ", errors=" + errors
                    + ", bytesSaved=" + bytesSaved();
        }
    }

    /**
     * Recursively scans {@code root}, compresses qualifying photos and returns
     * the outcome. The {@code success/} and {@code skipped/} folders are created
     * inside {@code root} and are excluded from the scan on every run.
     */
    public Result compressDirectory(Path root) throws IOException {
        Path base = root.toAbsolutePath().normalize();
        Path success = Files.createDirectories(base.resolve(SUCCESS_DIR)).normalize();
        Path skipped = Files.createDirectories(base.resolve(SKIPPED_DIR)).normalize();

        Result result = new Result();
        List<Path> candidates;
        try (Stream<Path> stream = Files.walk(base)) {
            candidates = stream
                    .filter(Files::isRegularFile)
                    .filter(path -> !isInside(path, success) && !isInside(path, skipped))
                    .filter(PhotoCompressor::isSupportedImage)
                    .sorted(Comparator.comparing(Path::toString))
                    .collect(Collectors.toList());
        }

        for (Path path : candidates) {
            try {
                process(path, success, skipped, result);
            } catch (RuntimeException e) {
                result.errors++;
            }
        }
        return result;
    }

    private void process(Path path, Path successDir, Path skippedDir, Result result)
            throws IOException {
        long originalSize = Files.size(path);
        if (originalSize <= THRESHOLD_BYTES) {
            result.untouched++;
            return;
        }

        String format = formatOf(path);
        BufferedImage source;
        try {
            source = ImageIO.read(path.toFile());
        } catch (IOException | RuntimeException e) {
            source = null;
        }
        if (source == null) {
            // Corrupt or unsupported image: preserve it unchanged.
            copyToSkipped(path, skippedDir, result);
            return;
        }

        try {
            BufferedImage oriented = applyOrientation(source, readExifOrientation(path));
            byte[] best = findFittingEncoding(oriented, format);

            if (best == null || best.length >= originalSize) {
                copyToSkipped(path, skippedDir, result);
                return;
            }

            Path target = uniquePath(successDir, path.getFileName());
            Files.write(target, best);
            result.compressed++;
            result.bytesBefore += originalSize;
            result.bytesAfter += best.length;
        } catch (IOException | RuntimeException e) {
            result.errors++;
        }
    }

    private void copyToSkipped(Path path, Path skippedDir, Result result) {
        try {
            copyOriginal(path, skippedDir);
            result.skipped++;
        } catch (IOException e) {
            result.errors++;
        }
    }

    /**
     * Re-encodes at full resolution first, then downscales by {@link #SCALE_STEP}
     * per step until the encoded bytes are at most {@link #TARGET_BYTES}.
     *
     * @return the first fitting encoding, or {@code null} if none was found
     */
    byte[] findFittingEncoding(BufferedImage image, String format) throws IOException {
        double scale = 1.0;
        int previousWidth = -1;
        int previousHeight = -1;
        for (int step = 0; step < MAX_SCALE_STEPS; step++) {
            BufferedImage candidate = scale == 1.0 ? image : scale(image, scale);
            int width = candidate.getWidth();
            int height = candidate.getHeight();
            byte[] encoded = encode(candidate, format, JPEG_QUALITY);
            if (encoded.length <= TARGET_BYTES) {
                return encoded;
            }
            if (width <= 1 && height <= 1 || (width == previousWidth && height == previousHeight)) {
                break; // cannot get any smaller
            }
            previousWidth = width;
            previousHeight = height;
            scale *= SCALE_STEP;
        }
        return null;
    }

    /** Encodes an image into memory, keeping its original format. */
    private static byte[] encode(BufferedImage image, String format, double quality)
            throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        if (format.equals("jpg") || format.equals("jpeg")) {
            ImageWriter writer = ImageIO.getImageWritersByFormatName("jpg").next();
            try {
                ImageWriteParam param = writer.getDefaultWriteParam();
                if (param.canWriteCompressed()) {
                    param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                    param.setCompressionQuality((float) quality);
                }
                try (ImageOutputStream output = ImageIO.createImageOutputStream(bytes)) {
                    writer.setOutput(output);
                    writer.write(null, new IIOImage(image, null, null), param);
                }
            } finally {
                writer.dispose();
            }
        } else if (!ImageIO.write(image, format, bytes)) {
            throw new IOException("No ImageIO writer available for format: " + format);
        }
        return bytes.toByteArray();
    }

    /** High-quality bicubic downscaling; never enlarges. */
    private static BufferedImage scale(BufferedImage source, double factor) {
        int width = Math.max(1, Math.min(source.getWidth(),
                (int) Math.round(source.getWidth() * factor)));
        int height = Math.max(1, Math.min(source.getHeight(),
                (int) Math.round(source.getHeight() * factor)));
        BufferedImage result = new BufferedImage(width, height, imageType(source));
        Graphics2D graphics = result.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.drawImage(source, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        return result;
    }

    private static int imageType(BufferedImage source) {
        return source.getColorModel().hasAlpha()
                ? BufferedImage.TYPE_INT_ARGB
                : BufferedImage.TYPE_INT_RGB;
    }

    /**
     * Applies the EXIF orientation tag when present. Everything here is
     * deliberately best-effort: any parse problem simply leaves the image as-is.
     *
     * @return orientation value 1-8 (1 means "no change")
     */
    static int readExifOrientation(Path path) {
        try (InputStream in = Files.newInputStream(path)) {
            if (in.read() != 0xFF || in.read() != 0xD8) {
                return 1; // not a JPEG
            }
            while (true) {
                int marker = nextMarker(in);
                if (marker == -1 || marker == 0xD9 || marker == 0xDA) {
                    return 1;
                }
                if (marker == 0xD8 || marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) {
                    continue; // standalone markers have no length
                }
                int length = (in.read() << 8) | in.read();
                if (length < 2) {
                    return 1;
                }
                if (marker == 0xE1) {
                    byte[] data = in.readNBytes(length - 2);
                    if (data.length >= 6 && data[0] == 'E' && data[1] == 'x'
                            && data[2] == 'i' && data[3] == 'f'
                            && data[4] == 0 && data[5] == 0) {
                        return parseOrientation(data, 6);
                    }
                } else {
                    in.skipNBytes(length - 2L);
                }
            }
        } catch (IOException | RuntimeException e) {
            return 1;
        }
    }

    private static int nextMarker(InputStream in) throws IOException {
        int value;
        do {
            value = in.read();
            if (value == -1) {
                return -1;
            }
        } while (value != 0xFF);
        do {
            value = in.read();
        } while (value == 0xFF);
        return value;
    }

    private static int parseOrientation(byte[] data, int offset) {
        boolean littleEndian = data[offset] == 'I' && data[offset + 1] == 'I';
        boolean bigEndian = data[offset] == 'M' && data[offset + 1] == 'M';
        if (!littleEndian && !bigEndian) {
            return 1;
        }
        if (readShort(data, offset + 2, littleEndian) != 42) {
            return 1;
        }
        long ifd = readInt(data, offset + 4, littleEndian);
        long entryCountOffset = offset + ifd;
        if (ifd < 0 || entryCountOffset + 2 > data.length) {
            return 1;
        }
        int entries = readShort(data, (int) entryCountOffset, littleEndian);
        for (int i = 0; i < entries; i++) {
            long entry = entryCountOffset + 2 + i * 12L;
            if (entry + 12 > data.length) {
                break;
            }
            int tag = readShort(data, (int) entry, littleEndian);
            int type = readShort(data, (int) entry + 2, littleEndian);
            long count = readInt(data, (int) entry + 4, littleEndian);
            if (tag == 0x0112 && type == 3 && count >= 1) {
                int value = readShort(data, (int) entry + 8, littleEndian);
                return value >= 1 && value <= 8 ? value : 1;
            }
        }
        return 1;
    }

    private static int readShort(byte[] data, int offset, boolean littleEndian) {
        if (offset < 0 || offset + 2 > data.length) {
            return 0;
        }
        return littleEndian
                ? (data[offset] & 0xFF) | ((data[offset + 1] & 0xFF) << 8)
                : ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF);
    }

    private static long readInt(byte[] data, int offset, boolean littleEndian) {
        if (offset < 0 || offset + 4 > data.length) {
            return 0;
        }
        if (littleEndian) {
            return (data[offset] & 0xFFL)
                    | ((data[offset + 1] & 0xFFL) << 8)
                    | ((data[offset + 2] & 0xFFL) << 16)
                    | ((data[offset + 3] & 0xFFL) << 24);
        }
        return ((data[offset] & 0xFFL) << 24)
                | ((data[offset + 1] & 0xFFL) << 16)
                | ((data[offset + 2] & 0xFFL) << 8)
                | (data[offset + 3] & 0xFFL);
    }

    /** Applies an EXIF orientation transform to a copy of the image. */
    static BufferedImage applyOrientation(BufferedImage source, int orientation) {
        if (orientation < 2 || orientation > 8) {
            return source;
        }
        int w = source.getWidth();
        int h = source.getHeight();
        int destWidth = orientation >= 5 ? h : w;
        int destHeight = orientation >= 5 ? w : h;
        int[] input = new int[w * h];
        int[] output = new int[destWidth * destHeight];
        source.getRGB(0, 0, w, h, input, 0, w);
        for (int y = 0; y < destHeight; y++) {
            for (int x = 0; x < destWidth; x++) {
                int sx;
                int sy;
                switch (orientation) {
                    case 2: sx = w - 1 - x; sy = y; break;
                    case 3: sx = w - 1 - x; sy = h - 1 - y; break;
                    case 4: sx = x; sy = h - 1 - y; break;
                    case 5: sx = y; sy = x; break;
                    case 6: sx = y; sy = h - 1 - x; break;
                    case 7: sx = w - 1 - y; sy = h - 1 - x; break;
                    default: sx = w - 1 - y; sy = x; break; // 8
                }
                output[y * destWidth + x] = input[sy * w + sx];
            }
        }
        BufferedImage result = new BufferedImage(destWidth, destHeight, imageType(source));
        result.setRGB(0, 0, destWidth, destHeight, output, 0, destWidth);
        return result;
    }

    private static void copyOriginal(Path source, Path skippedDir) throws IOException {
        Path target = uniquePath(skippedDir, source.getFileName());
        Files.copy(source, target);
    }

    /** Keeps filenames but adds {@code -1}, {@code -2}, ... on collisions. */
    private static Path uniquePath(Path directory, Path fileName) {
        String name = fileName.getFileName().toString();
        Path candidate = directory.resolve(name);
        if (!Files.exists(candidate)) {
            return candidate;
        }
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String extension = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; ; i++) {
            candidate = directory.resolve(base + "-" + i + extension);
            if (!Files.exists(candidate)) {
                return candidate;
            }
        }
    }

    private static boolean isInside(Path path, Path directory) {
        return path.startsWith(directory);
    }

    private static boolean isSupportedImage(Path path) {
        String name = path.getFileName().toString();
        int dot = name.lastIndexOf('.');
        if (dot < 0) {
            return false;
        }
        return SUPPORTED_FORMATS.contains(name.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    private static String formatOf(Path path) {
        String name = path.getFileName().toString();
        String extension = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        return extension.equals("jpeg") ? "jpg" : extension;
    }
}
