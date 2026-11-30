package com.example.telegramjava;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Random;
import java.util.stream.Stream;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PhotoCompressorTest {

    private static final int LARGE_PNG_SIDE = 1100;   // ~4-5 MB of incompressible noise
    private static final int LARGE_JPEG_SIDE = 1600;  // > 2 MB even at high quality
    private static final int SMALL_SIDE = 40;

    @TempDir
    Path tempDir;

    @Test
    void processesOnlyFilesLargerThanThreshold() throws IOException {
        Path large = writeImage(tempDir, "large.png", "png", noise(LARGE_PNG_SIDE, 1L));
        Path small = writeImage(tempDir, "small.png", "png", noise(SMALL_SIDE, 2L));
        long largeSize = Files.size(large);
        long smallSize = Files.size(small);
        assertTrue(largeSize > PhotoCompressor.THRESHOLD_BYTES);
        assertTrue(smallSize <= PhotoCompressor.THRESHOLD_BYTES);
        BufferedImage original = ImageIO.read(large.toFile());

        PhotoCompressor.Result result = new PhotoCompressor().compressDirectory(tempDir);

        assertEquals(1, result.compressed);
        assertEquals(1, result.untouched);
        assertEquals(0, result.skipped);
        assertEquals(0, result.errors);
        assertTrue(result.bytesSaved() > 0);

        Path output = tempDir.resolve("success/large.png");
        assertTrue(Files.exists(output));
        assertTrue(Files.size(output) <= PhotoCompressor.TARGET_BYTES);
        BufferedImage compressed = ImageIO.read(output.toFile());
        assertNotNull(compressed);
        assertTrue(compressed.getWidth() <= original.getWidth());
        assertTrue(compressed.getHeight() <= original.getHeight());

        // Originals are never touched, and small files get no output.
        assertEquals(largeSize, Files.size(large));
        assertEquals(smallSize, Files.size(small));
        assertFalse(Files.exists(tempDir.resolve("success/small.png")));
        assertEquals(0, countFiles(tempDir.resolve("skipped")));
    }

    @Test
    void smallFilesAreUntouchedAndOutputFoldersAreCreated() throws IOException {
        Path small = writeImage(tempDir, "tiny.png", "png", noise(SMALL_SIDE, 3L));
        long before = Files.size(small);

        PhotoCompressor.Result result = new PhotoCompressor().compressDirectory(tempDir);

        assertEquals(0, result.compressed);
        assertEquals(1, result.untouched);
        assertEquals(0, result.skipped);
        assertTrue(Files.isDirectory(tempDir.resolve(PhotoCompressor.SUCCESS_DIR)));
        assertTrue(Files.isDirectory(tempDir.resolve(PhotoCompressor.SKIPPED_DIR)));
        assertEquals(0, countFiles(tempDir.resolve(PhotoCompressor.SUCCESS_DIR)));
        assertEquals(0, countFiles(tempDir.resolve(PhotoCompressor.SKIPPED_DIR)));
        assertEquals(before, Files.size(small));
    }

    @Test
    void unreadableLargeFileIsCopiedToSkippedUnchanged() throws IOException {
        byte[] bytes = new byte[(int) PhotoCompressor.THRESHOLD_BYTES + 128];
        new Random(4L).nextBytes(bytes);
        Path broken = tempDir.resolve("broken.jpg");
        Files.write(broken, bytes);

        PhotoCompressor.Result result = new PhotoCompressor().compressDirectory(tempDir);

        assertEquals(0, result.compressed);
        assertEquals(1, result.skipped);
        Path copy = tempDir.resolve("skipped/broken.jpg");
        assertTrue(Files.exists(copy));
        assertArrayEquals(bytes, Files.readAllBytes(copy));
        assertEquals(bytes.length, Files.size(broken));
        assertEquals(0, countFiles(tempDir.resolve("success")));
    }

    @Test
    void imageThatCannotShrinkIsCopiedToSkipped() throws IOException {
        // A tiny, perfectly valid JPEG padded beyond the threshold. It is read
        // successfully, but the (overridden) encoder cannot make it smaller.
        Path padded = writeImage(tempDir, "padded.jpg", "jpg", noise(SMALL_SIDE, 5L));
        byte[] original = Files.readAllBytes(padded);
        byte[] inflated = Arrays.copyOf(original, (int) PhotoCompressor.THRESHOLD_BYTES + 64);
        Arrays.fill(inflated, original.length, inflated.length, (byte) 0x20);
        Files.write(padded, inflated);
        assertNotNull(ImageIO.read(padded.toFile()));

        PhotoCompressor compressor = new PhotoCompressor() {
            @Override
            byte[] findFittingEncoding(BufferedImage image, String format) {
                return inflated; // same size as the original: not an improvement
            }
        };

        PhotoCompressor.Result result = compressor.compressDirectory(tempDir);

        assertEquals(0, result.compressed);
        assertEquals(1, result.skipped);
        assertArrayEquals(inflated, Files.readAllBytes(tempDir.resolve("skipped/padded.jpg")));
        assertEquals(0, countFiles(tempDir.resolve("success")));
    }

    @Test
    void scanIsRecursiveAndSkipsOutputFolders() throws IOException {
        writeImage(tempDir.resolve("a/b"), "nested.png", "png", noise(LARGE_PNG_SIDE, 11L));
        Path alreadyInSuccess = writeImage(tempDir.resolve("success"), "in-success.png", "png",
                noise(SMALL_SIDE, 12L));
        Path alreadyInSkipped = writeImage(tempDir.resolve("skipped"), "in-skipped.png", "png",
                noise(SMALL_SIDE, 13L));
        long successSize = Files.size(alreadyInSuccess);
        long skippedSize = Files.size(alreadyInSkipped);

        PhotoCompressor.Result result = new PhotoCompressor().compressDirectory(tempDir);

        assertEquals(1, result.compressed);
        assertEquals(0, result.skipped);
        assertEquals(0, result.untouched);
        assertTrue(Files.exists(tempDir.resolve("success/nested.png")));
        assertEquals(successSize, Files.size(alreadyInSuccess));
        assertEquals(skippedSize, Files.size(alreadyInSkipped));
        assertEquals(2, countFiles(tempDir.resolve("success")));
    }

    @Test
    void filenameCollisionsAreMadeUnique() throws IOException {
        writeImage(tempDir.resolve("one"), "photo.png", "png", noise(LARGE_PNG_SIDE, 21L));
        writeImage(tempDir.resolve("two"), "photo.png", "png", noise(LARGE_PNG_SIDE, 22L));

        PhotoCompressor.Result result = new PhotoCompressor().compressDirectory(tempDir);

        assertEquals(2, result.compressed);
        assertTrue(Files.exists(tempDir.resolve("success/photo.png")));
        assertTrue(Files.exists(tempDir.resolve("success/photo-1.png")));
    }

    @Test
    void jpegKeepsItsFormatAndCliPrintsSummary() throws IOException {
        Path jpeg = tempDir.resolve("photo.jpg");
        writeJpeg(noise(LARGE_JPEG_SIDE, 31L), jpeg, 1.0f);
        assertTrue(Files.size(jpeg) > PhotoCompressor.THRESHOLD_BYTES);

        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(stdout, true, StandardCharsets.UTF_8);
        PrintStream err = new PrintStream(stderr, true, StandardCharsets.UTF_8);

        int status = PhotoCompressorApp.run(new String[] {tempDir.toString()}, out, err);

        assertEquals(0, status);
        String report = new String(stdout.toByteArray(), StandardCharsets.UTF_8);
        assertTrue(report.contains("Compressed: 1"));
        assertTrue(report.contains("Untouched: 0"));
        assertTrue(report.contains("Bytes saved:"));
        Path output = tempDir.resolve("success/photo.jpg");
        assertTrue(Files.exists(output));
        assertTrue(Files.size(output) <= PhotoCompressor.TARGET_BYTES);
        BufferedImage decoded = ImageIO.read(output.toFile());
        assertNotNull(decoded);
        assertTrue(decoded.getWidth() <= LARGE_JPEG_SIDE);
        assertTrue(decoded.getHeight() <= LARGE_JPEG_SIDE);
    }

    @Test
    void invalidDirectoryIsReportedAsUsageError() {
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(stdout, true, StandardCharsets.UTF_8);
        PrintStream err = new PrintStream(stderr, true, StandardCharsets.UTF_8);

        int missing = PhotoCompressorApp.run(
                new String[] {tempDir.resolve("does-not-exist").toString()}, out, err);
        assertNotEquals(0, missing);
        assertTrue(new String(stderr.toByteArray(), StandardCharsets.UTF_8).contains("Usage"));

        int noArgs = PhotoCompressorApp.run(new String[0], out, err);
        assertNotEquals(0, noArgs);
        assertTrue(new String(stderr.toByteArray(), StandardCharsets.UTF_8).contains("Usage"));

        int tooMany = PhotoCompressorApp.run(new String[] {"a", "b"}, out, err);
        assertNotEquals(0, tooMany);
    }

    @Test
    void orientationIsAppliedBestEffort() throws IOException {
        BufferedImage image = new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB);
        image.setRGB(0, 0, 0xFFFF0000); // top-left red
        image.setRGB(2, 1, 0xFF0000FF); // bottom-right blue

        assertSame(image, PhotoCompressor.applyOrientation(image, 1));

        BufferedImage rotated = PhotoCompressor.applyOrientation(image, 6); // 90 degrees CW
        assertEquals(2, rotated.getWidth());
        assertEquals(3, rotated.getHeight());
        assertEquals(0xFF0000FF, rotated.getRGB(0, 2)); // former bottom-right
        assertEquals(0xFFFF0000, rotated.getRGB(1, 0)); // former top-left

        Path plain = writeImage(tempDir, "plain.jpg", "jpg", image);
        assertEquals(1, PhotoCompressor.readExifOrientation(plain));
    }

    private static BufferedImage noise(int side, long seed) {
        Random random = new Random(seed);
        int[] pixels = new int[side * side];
        for (int i = 0; i < pixels.length; i++) {
            pixels[i] = 0xFF000000 | random.nextInt(0x1000000);
        }
        BufferedImage image = new BufferedImage(side, side, BufferedImage.TYPE_INT_RGB);
        image.setRGB(0, 0, side, side, pixels, 0, side);
        return image;
    }

    private static Path writeImage(Path directory, String name, String format, BufferedImage image)
            throws IOException {
        Files.createDirectories(directory);
        Path path = directory.resolve(name);
        assertTrue(ImageIO.write(image, format, path.toFile()), "No writer for " + format);
        return path;
    }

    private static void writeJpeg(BufferedImage image, Path path, float quality) throws IOException {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpg").next();
        try {
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(quality);
            try (ImageOutputStream output = ImageIO.createImageOutputStream(path.toFile())) {
                writer.setOutput(output);
                writer.write(null, new IIOImage(image, null, null), param);
            }
        } finally {
            writer.dispose();
        }
    }

    private static long countFiles(Path directory) throws IOException {
        try (Stream<Path> stream = Files.list(directory)) {
            return stream.count();
        }
    }
}
