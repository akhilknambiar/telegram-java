package com.example.telegramjava;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.Random;
import java.util.zip.CRC32;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.drew.imaging.ImageMetadataReader;
import com.drew.metadata.Metadata;
import com.drew.metadata.exif.ExifIFD0Directory;
import com.drew.metadata.exif.ExifSubIFDDirectory;
import com.drew.metadata.exif.GpsDirectory;

import net.coobird.thumbnailator.Thumbnails;

import com.example.telegramjava.PhotoCompressor.FileResult;
import com.example.telegramjava.PhotoCompressor.Report;

/** Behavioural tests for the directory scanner and the quality-controlled encoder. */
class PhotoCompressorTest {

    @TempDir
    Path tempDir;

    @Test
    void thresholdIsStrictAndSmallFilesAreUntouched() throws Exception {
        Path input = directory("threshold");
        byte[] atThreshold = new byte[1000];
        Arrays.fill(atThreshold, (byte) 7);
        Files.write(input.resolve("at.jpg"), atThreshold);
        Files.write(input.resolve("over.jpg"), new byte[1001]);
        Files.write(input.resolve("notes.txt"), "hi".getBytes(StandardCharsets.UTF_8));

        Report report = run(options(input, "--max-bytes", "1000"), new ByteArrayOutputStream());

        assertEquals(3, report.results().size());
        FileResult at = result(report, "at.jpg");
        assertEquals(PhotoCompressor.Status.SKIPPED, at.status());
        assertTrue(at.detail().contains("threshold"));
        assertArrayEquals(atThreshold, Files.readAllBytes(input.resolve("at.jpg")));

        FileResult note = result(report, "notes.txt");
        assertEquals(PhotoCompressor.Status.SKIPPED, note.status());
        assertArrayEquals("hi".getBytes(StandardCharsets.UTF_8), Files.readAllBytes(input.resolve("notes.txt")));

        // The file just above the threshold was actually processed (it fails to decode).
        assertEquals(PhotoCompressor.Status.FAILED, result(report, "over.jpg").status());
        assertFalse(Files.exists(input.resolve("compressed/at.jpg")));
    }

    @Test
    void largeJpegIsCompressedAtFullResolutionWithOriginalNameAndExif() throws Exception {
        Path input = directory("jpeg");
        Path sub = Files.createDirectories(input.resolve("2024"));
        Path source = jpegWithExif(sub, "holiday photo.JPG", Options.DEFAULT_MAX_BYTES);
        long before = Files.size(source);

        Report report = run(options(input), new ByteArrayOutputStream());

        assertEquals(PhotoCompressor.Status.COMPRESSED, result(report, "holiday photo.JPG").status(),
                result(report, "holiday photo.JPG").detail());
        Path output = input.resolve("compressed/2024/holiday photo.JPG");
        assertTrue(Files.exists(output));
        assertTrue(Files.size(output) <= Options.DEFAULT_MAX_BYTES);
        assertTrue(Files.size(output) < before);

        BufferedImage original = ImageIO.read(source.toFile());
        BufferedImage compressed = ImageIO.read(output.toFile());
        assertEquals(original.getWidth(), compressed.getWidth());
        assertEquals(original.getHeight(), compressed.getHeight());

        Metadata metadata = ImageMetadataReader.readMetadata(output.toFile());
        ExifIFD0Directory ifd0 = metadata.getFirstDirectoryOfType(ExifIFD0Directory.class);
        assertNotNull(ifd0);
        assertEquals(1, ifd0.getInt(ExifIFD0Directory.TAG_ORIENTATION));
        assertEquals("TestMake", ifd0.getString(ExifIFD0Directory.TAG_MAKE));
        ExifSubIFDDirectory subIfd = metadata.getFirstDirectoryOfType(ExifSubIFDDirectory.class);
        assertNotNull(subIfd);
        assertEquals("2024:01:02 03:04:05",
                subIfd.getString(ExifSubIFDDirectory.TAG_DATETIME_ORIGINAL));
        GpsDirectory gps = metadata.getFirstDirectoryOfType(GpsDirectory.class);
        assertNotNull(gps);
        assertEquals("N", gps.getString(GpsDirectory.TAG_LATITUDE_REF));
    }

    @Test
    void dryRunReportsProjectedSizesWithoutWritingFiles() throws Exception {
        Path input = directory("dryrun");
        Path source = largeJpeg(input, "big.jpg", Options.DEFAULT_MAX_BYTES);
        byte[] originalBytes = Files.readAllBytes(source);
        ByteArrayOutputStream log = new ByteArrayOutputStream();

        Report report = run(options(input, "--dry-run"), log);

        FileResult result = result(report, "big.jpg");
        assertEquals(PhotoCompressor.Status.DRY_RUN, result.status());
        assertNotNull(result.target());
        assertTrue(result.afterBytes() < result.beforeBytes());
        assertFalse(Files.exists(input.resolve("compressed")));
        assertArrayEquals(originalBytes, Files.readAllBytes(source));
        assertTrue(log.toString(StandardCharsets.UTF_8).contains("WOULD-COMPRESS"));
        assertEquals(1, report.wouldCompress());
    }

    @Test
    void unsupportedFormatsAreSkippedWithClearReasons() throws Exception {
        Path input = directory("unsupported");
        Files.write(input.resolve("picture.heic"), new byte[2_100_000]);
        Files.write(input.resolve("scan.tiff"), new byte[2_100_000]);
        Files.write(input.resolve("camera.cr2"), new byte[2_100_000]);

        Report report = run(options(input), new ByteArrayOutputStream());

        assertEquals(3, report.skipped());
        assertTrue(result(report, "picture.heic").detail().contains("HEIC"));
        assertTrue(result(report, "scan.tiff").detail().contains("TIFF"));
        assertTrue(result(report, "camera.cr2").detail().contains("RAW"));
        assertFalse(Files.exists(input.resolve("compressed/picture.heic")));
        assertFalse(Files.exists(input.resolve("compressed/scan.tiff")));
        assertFalse(Files.exists(input.resolve("compressed/camera.cr2")));
    }

    @Test
    void pngIsOptimizedLosslesslyAndKeepsItsTextMetadata() throws Exception {
        Path input = directory("png");
        BufferedImage image = new BufferedImage(120, 120, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 120; y++) {
            for (int x = 0; x < 120; x++) {
                image.setRGB(x, y, 0x030201 * ((x + y) % 128));
            }
        }
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(image, "png", png);
        byte[] withText = PngChunks.writeWithAncillary(png.toByteArray(),
                List.of(textChunk("Comment", "hello-png")));
        Path source = Files.write(input.resolve("image.png"), withText);

        Report report = run(options(input, "--max-bytes", "100", "--target-bytes", "50"),
                new ByteArrayOutputStream());

        assertEquals(PhotoCompressor.Status.COMPRESSED, result(report, "image.png").status(),
                result(report, "image.png").detail() + " before=" + Files.size(source));
        Path output = input.resolve("compressed/image.png");
        assertTrue(Files.size(output) < Files.size(source));
        BufferedImage original = ImageIO.read(source.toFile());
        BufferedImage compressed = ImageIO.read(output.toFile());
        assertEquals(original.getWidth(), compressed.getWidth());
        assertEquals(original.getHeight(), compressed.getHeight());
        for (int y = 0; y < original.getHeight(); y++) {
            for (int x = 0; x < original.getWidth(); x++) {
                assertEquals(original.getRGB(x, y), compressed.getRGB(x, y));
            }
        }
        assertTrue(new String(Files.readAllBytes(output), StandardCharsets.ISO_8859_1)
                .contains("hello-png"));
    }

    @Test
    void losslessModeWritesBitExactPngInsteadOfJpeg() throws Exception {
        Path input = directory("lossless");
        BufferedImage image = new BufferedImage(200, 200, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 200; y++) {
            for (int x = 0; x < 200; x++) {
                image.setRGB(x, y, ((x / 10) % 2 == 0) ? 0x204080 : 0xF0E0C0);
            }
        }
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        Thumbnails.of(image).scale(1.0).outputFormat("jpg").outputQuality(1.0).toOutputStream(jpeg);
        Path source = Files.write(input.resolve("pattern.jpg"), jpeg.toByteArray());

        Report report = run(options(input, "--max-bytes", "100", "--target-bytes", "50",
                "--lossless"), new ByteArrayOutputStream());

        assertEquals(PhotoCompressor.Status.COMPRESSED, result(report, "pattern.jpg").status());
        Path output = input.resolve("compressed/pattern.png");
        assertTrue(Files.exists(output));
        assertFalse(Files.exists(input.resolve("compressed/pattern.jpg")));
        BufferedImage original = ImageIO.read(source.toFile());
        BufferedImage compressed = ImageIO.read(output.toFile());
        assertEquals(original.getWidth(), compressed.getWidth());
        assertEquals(original.getHeight(), compressed.getHeight());
        for (int y = 0; y < original.getHeight(); y++) {
            for (int x = 0; x < original.getWidth(); x++) {
                assertEquals(original.getRGB(x, y), compressed.getRGB(x, y));
            }
        }
        assertTrue(result(report, "pattern.jpg").detail().contains("pixel-exact"));
    }

    @Test
    void inPlaceReplacesTheOriginalAndCreatesNoCopyFolder() throws Exception {
        Path input = directory("inplace");
        Path source = largeJpeg(input, "big.jpg", Options.DEFAULT_MAX_BYTES);
        byte[] before = Files.readAllBytes(source);
        BufferedImage image = ImageIO.read(source.toFile());

        Report report = run(options(input, "--in-place"), new ByteArrayOutputStream());

        assertEquals(PhotoCompressor.Status.COMPRESSED, result(report, "big.jpg").status());
        assertNotSame(before.length, (int) Files.size(source));
        assertTrue(Files.size(source) < before.length);
        assertFalse(Files.exists(input.resolve("compressed")));
        BufferedImage after = ImageIO.read(source.toFile());
        assertEquals(image.getWidth(), after.getWidth());
        assertEquals(image.getHeight(), after.getHeight());
    }

    @Test
    void recursionIsOnByDefaultNoRecursiveLimitsTheScanAndOutputIsNeverRescanned()
            throws Exception {
        Path input = directory("recursive");
        largeJpeg(input, "root.jpg", Options.DEFAULT_MAX_BYTES);
        Path sub = Files.createDirectories(input.resolve("sub"));
        largeJpeg(sub, "nested.jpg", Options.DEFAULT_MAX_BYTES);

        Report shallow = run(options(input, "--no-recursive"), new ByteArrayOutputStream());
        assertEquals(1, shallow.compressed());
        assertTrue(Files.exists(input.resolve("compressed/root.jpg")));
        assertFalse(Files.exists(input.resolve("compressed/sub/nested.jpg")));

        Report deep = run(options(input), new ByteArrayOutputStream());
        assertEquals(2, deep.compressed());
        assertTrue(Files.exists(input.resolve("compressed/sub/nested.jpg")));
        assertEquals(2, deep.results().size(), "the compressed output folder must not be rescanned");
    }

    @Test
    void configFileSuppliesInputAndCliArgumentsOverrideIt() throws Exception {
        Path configured = directory("configured");
        Path overridden = directory("overridden");
        Path config = tempDir.resolve("settings.properties");
        Properties properties = new Properties();
        properties.setProperty("input", configured.toString());
        properties.setProperty("max-bytes", "2MB");
        try (var writer = Files.newBufferedWriter(config)) {
            properties.store(writer, null);
        }

        Options fromConfig = Options.parse(new String[]{"--config", config.toString()});
        assertEquals(configured, fromConfig.getInput());
        assertEquals(2_000_000L, fromConfig.getMaxBytes());
        assertEquals(1_000_000L, fromConfig.getTargetBytes());

        Options overriddenInput = Options.parse(new String[]{
                "--config", config.toString(), overridden.toString(), "--max-bytes", "3MB"});
        assertEquals(overridden, overriddenInput.getInput());
        assertEquals(3_000_000L, overriddenInput.getMaxBytes());
        assertTrue(fromConfig.isRecursive());
        assertFalse(fromConfig.isDryRun());
    }

    @Test
    void fileIsSkippedWhenNoQualityAtTheFloorFitsUnderTheCap() throws Exception {
        Path input = directory("floor");
        largeJpeg(input, "noise.jpg", 20_000);

        Report report = run(options(input, "--max-bytes", "1000", "--target-bytes", "500"),
                new ByteArrayOutputStream());

        FileResult result = result(report, "noise.jpg");
        assertEquals(PhotoCompressor.Status.SKIPPED, result.status());
        assertTrue(result.detail().contains("floor"));
        assertFalse(Files.exists(input.resolve("compressed/noise.jpg")));
    }

    @Test
    void helpIsAcceptedWithoutAnInputDirectoryAndSummaryIsPrinted() throws Exception {
        Options help = Options.parse(new String[]{"--help"});
        assertTrue(help.isHelp());
        assertTrue(Options.usage().contains("--no-recursive"));

        Path input = directory("summary");
        Files.write(input.resolve("tiny.jpg"), new byte[10]);
        ByteArrayOutputStream log = new ByteArrayOutputStream();
        Report report = run(options(input, "--max-bytes", "100"), log);
        assertEquals(0, report.compressed());
        assertTrue(log.toString(StandardCharsets.UTF_8).contains("Summary:"));
    }

    private Path directory(String name) throws IOException {
        return Files.createDirectories(tempDir.resolve(name));
    }

    private static Options options(Path input, String... extras) {
        List<String> arguments = new ArrayList<>();
        arguments.add(input.toString());
        arguments.addAll(Arrays.asList(extras));
        return Options.parse(arguments.toArray(new String[0]));
    }

    private static Report run(Options options, ByteArrayOutputStream log) throws IOException {
        PrintStream out = new PrintStream(log, true, StandardCharsets.UTF_8);
        return PhotoCompressor.run(options, out);
    }

    private static FileResult result(Report report, String fileName) {
        return report.results().stream()
                .filter(result -> result.source().getFileName().toString().equals(fileName))
                .findFirst()
                .orElseThrow(() -> new AssertionError("No result for " + fileName + ": " + report.results()));
    }

    private static Path largeJpeg(Path directory, String name, long minimumBytes) throws IOException {
        int side = 600;
        byte[] data;
        do {
            data = noiseJpeg(side);
            side += 300;
        } while (data.length <= minimumBytes && side <= 3000);
        assertTrue(data.length > minimumBytes, "test JPEG is too small: " + data.length + " bytes");
        return Files.write(directory.resolve(name), data);
    }

    private static Path jpegWithExif(Path directory, String name, long minimumBytes) throws IOException {
        Path jpeg = largeJpeg(directory, name, minimumBytes);
        byte[] withExif = JpegSegments.writeWithMetadata(Files.readAllBytes(jpeg),
                List.of(exifApp1()));
        assertTrue(withExif.length > Files.size(jpeg), "EXIF injection must add bytes");
        return Files.write(jpeg, withExif);
    }

    private static byte[] noiseJpeg(int side) throws IOException {
        BufferedImage image = new BufferedImage(side, side, BufferedImage.TYPE_INT_RGB);
        Random random = new Random(20240102L + side);
        for (int y = 0; y < side; y++) {
            for (int x = 0; x < side; x++) {
                image.setRGB(x, y, random.nextInt(0x1000000));
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Thumbnails.of(image).scale(1.0).outputFormat("jpg").outputQuality(1.0).toOutputStream(out);
        return out.toByteArray();
    }

    /** Minimal but valid EXIF APP1 with orientation, date, make, GPS latitude and SubIFD date. */
    private static byte[] exifApp1() {
        ByteBuffer tiff = ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN);
        tiff.put((byte) 'I').put((byte) 'I').putShort((short) 42).putInt(8);

        tiff.putShort((short) 5);
        entry(tiff, 0x0112, 3, 1, 1);                    // Orientation, inline SHORT 1
        entry(tiff, 0x0132, 2, 20, 74);                  // DateTime
        entry(tiff, 0x010F, 2, 9, 94);                   // Make
        entry(tiff, 0x8769, 4, 1, 103);                  // ExifIFD pointer
        entry(tiff, 0x8825, 4, 1, 141);                  // GPSIFD pointer
        tiff.putInt(0);

        tiff.position(74);
        tiff.put("2024:01:02 03:04:05\0".getBytes(StandardCharsets.US_ASCII));
        tiff.position(94);
        tiff.put("TestMake\0".getBytes(StandardCharsets.US_ASCII));

        tiff.position(103);
        tiff.putShort((short) 1);
        entry(tiff, 0x9003, 2, 20, 121);                 // DateTimeOriginal
        tiff.putInt(0);
        tiff.position(121);
        tiff.put("2024:01:02 03:04:05\0".getBytes(StandardCharsets.US_ASCII));

        tiff.position(141);
        tiff.putShort((short) 2);
        entry(tiff, 0x0001, 2, 2, 0x004E);               // GPSLatitudeRef = "N\0"
        entry(tiff, 0x0002, 5, 3, 171);                  // GPSLatitude, 3 RATIONALs
        tiff.putInt(0);
        tiff.position(171);
        rational(tiff, 40, 1);
        rational(tiff, 42, 1);
        rational(tiff, 0, 1);

        byte[] payload = Arrays.copyOf(tiff.array(), 195);
        ByteArrayOutputStream app1 = new ByteArrayOutputStream();
        app1.write(0xFF);
        app1.write(0xE1);
        int length = 2 + 6 + payload.length;
        app1.write(length >>> 8);
        app1.write(length & 0xFF);
        app1.writeBytes("Exif\0\0".getBytes(StandardCharsets.US_ASCII));
        app1.writeBytes(payload);
        return app1.toByteArray();
    }

    private static void entry(ByteBuffer buffer, int tag, int type, int count, int value) {
        buffer.putShort((short) tag).putShort((short) type).putInt(count).putInt(value);
    }

    private static void rational(ByteBuffer buffer, int numerator, int denominator) {
        buffer.putInt(numerator).putInt(denominator);
    }

    private static byte[] textChunk(String key, String text) {
        byte[] data = (key + "\0" + text).getBytes(StandardCharsets.ISO_8859_1);
        ByteArrayOutputStream chunk = new ByteArrayOutputStream();
        writeInt(chunk, data.length);
        chunk.writeBytes("tEXt".getBytes(StandardCharsets.US_ASCII));
        chunk.writeBytes(data);
        CRC32 crc = new CRC32();
        crc.update("tEXt".getBytes(StandardCharsets.US_ASCII));
        crc.update(data);
        writeInt(chunk, (int) crc.getValue());
        return chunk.toByteArray();
    }

    private static void writeInt(OutputStream stream, int value) throws AssertionError {
        try {
            stream.write((value >>> 24) & 0xFF);
            stream.write((value >>> 16) & 0xFF);
            stream.write((value >>> 8) & 0xFF);
            stream.write(value & 0xFF);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }
}
