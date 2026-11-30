package com.example.telegramjava;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;

/** Scans a directory and writes smaller copies of photos that exceed the size threshold. */
public final class PhotoCompressor {

    public enum Status {
        COMPRESSED, DRY_RUN, SKIPPED, FAILED
    }

    public record FileResult(Path source, Path target, Status status, long beforeBytes,
                             long afterBytes, String detail) {
    }

    public record Report(List<FileResult> results, long bytesBefore, long bytesAfter,
                         int compressed, int wouldCompress, int skipped, int failed) {
        public boolean hasFailures() {
            return failed > 0;
        }
    }

    private PhotoCompressor() {
    }

    public static void main(String[] args) {
        try {
            Options options = Options.parse(args);
            if (options.isHelp()) {
                System.out.println(Options.usage());
                return;
            }
            Report report = run(options, System.out);
            if (report.hasFailures()) {
                System.exit(1);
            }
        } catch (IllegalArgumentException e) {
            System.err.println("Error: " + e.getMessage());
            System.err.println(Options.usage());
            System.exit(2);
        } catch (IOException e) {
            System.err.println("I/O error: " + e.getMessage());
            System.exit(1);
        }
    }

    /**
     * Scans, compresses and reports. The scan happens before any write, so newly created
     * output files are never picked up during the same run.
     */
    public static Report run(Options options, PrintStream out) throws IOException {
        Path outputRoot = options.outputDir();
        if (!options.isDryRun() && !options.isInPlace()) {
            Files.createDirectories(outputRoot);
        }
        List<Path> files = scan(options, outputRoot);

        List<FileResult> results = new ArrayList<>();
        long beforeTotal = 0;
        long afterTotal = 0;
        int compressed = 0;
        int wouldCompress = 0;
        int skipped = 0;
        int failed = 0;

        for (Path file : files) {
            FileResult result = process(options, outputRoot, file);
            results.add(result);
            out.println(format(result, options));
            switch (result.status()) {
                case COMPRESSED -> {
                    compressed++;
                    beforeTotal += result.beforeBytes();
                    afterTotal += result.afterBytes();
                }
                case DRY_RUN -> {
                    wouldCompress++;
                    beforeTotal += result.beforeBytes();
                    afterTotal += result.afterBytes();
                }
                case SKIPPED -> skipped++;
                case FAILED -> failed++;
            }
        }

        double saved = beforeTotal == 0 ? 0 : 100.0 * (1.0 - (double) afterTotal / beforeTotal);
        out.printf("Summary: %d compressed, %d would-compress, %d skipped, %d failed; "
                        + "%,d -> %,d bytes for changed files (%.1f%% smaller).%n",
                compressed, wouldCompress, skipped, failed, beforeTotal, afterTotal, saved);
        return new Report(results, beforeTotal, afterTotal,
                compressed, wouldCompress, skipped, failed);
    }

    private static FileResult process(Options options, Path outputRoot, Path file) {
        long before = sizeOrZero(file);
        try {
            if (before <= options.getMaxBytes()) {
                return new FileResult(file, null, Status.SKIPPED, before, 0,
                        "at or below the " + options.getMaxBytes() + "-byte threshold");
            }
            Format format = Format.of(file);
            if (!format.isSupported()) {
                return new FileResult(file, null, Status.SKIPPED, before, 0, format.skipReason());
            }

            byte[] original = Files.readAllBytes(file);
            ImageEncoder.Encoded encoded;
            String extension;
            if (options.isLossless()) {
                encoded = ImageEncoder.lossless(file, original);
                extension = "png";
            } else if (format == Format.JPEG) {
                encoded = ImageEncoder.jpeg(file, original, options.getTargetBytes(),
                        options.getMaxBytes(), options.getMinQuality());
                extension = "jpg";
            } else {
                encoded = ImageEncoder.png(file, original);
                extension = "png";
            }

            if (encoded == null) {
                return new FileResult(file, null, Status.SKIPPED, before, 0,
                        String.format(Locale.ROOT,
                                "no JPEG quality at or above the %.0f%% floor fits under %d bytes",
                                options.getMinQuality() * 100, options.getMaxBytes()));
            }
            if (encoded.bytes().length >= before) {
                return new FileResult(file, null, Status.SKIPPED, before, 0,
                        "lossless re-encode did not reduce size ("
                                + encoded.bytes().length + " >= " + before + " bytes)");
            }

            Path target = targetPath(options, outputRoot, file, extension);
            Status status = options.isDryRun() ? Status.DRY_RUN : Status.COMPRESSED;
            if (!options.isDryRun()) {
                Files.createDirectories(target.getParent());
                Files.write(target, encoded.bytes());
            }
            String detail = String.format(Locale.ROOT, "quality %.0f%%, %d -> %d bytes%s",
                    encoded.quality() * 100, before, encoded.bytes().length,
                    encoded.pixelExact() ? ", pixel-exact PNG" : "");
            return new FileResult(file, target, status, before, encoded.bytes().length, detail);
        } catch (Exception e) {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return new FileResult(file, null, Status.FAILED, before, 0,
                    e.getClass().getSimpleName() + ": " + message);
        }
    }

    private static Path targetPath(Options options, Path outputRoot, Path file, String extension) {
        Path relative = options.getInput().relativize(file);
        Path parent = relative.getParent();
        Path root = options.isInPlace() ? options.getInput() : outputRoot;
        Path target = parent == null
                ? root.resolve(relative.getFileName())
                : root.resolve(parent).resolve(relative.getFileName());
        String originalExtension = Format.extensionOf(file);
        if (!extension.equals(originalExtension)) {
            String name = relative.getFileName().toString();
            int dot = name.lastIndexOf('.');
            String base = dot < 0 ? name : name.substring(0, dot);
            target = target.resolveSibling(base + "." + extension);
        }
        return target;
    }

    private static List<Path> scan(Options options, Path outputRoot) throws IOException {
        int maxDepth = options.isRecursive() ? Integer.MAX_VALUE : 1;
        Path output = outputRoot.toAbsolutePath().normalize();
        List<Path> files = new ArrayList<>();
        final boolean skipOutputTree = !options.isInPlace();
        Files.walkFileTree(options.getInput(), EnumSet.noneOf(FileVisitOption.class), maxDepth,
                new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attributes) {
                        if (skipOutputTree && dir.toAbsolutePath().normalize().equals(output)) {
                            return FileVisitResult.SKIP_SUBTREE;
                        }
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                        if (attributes.isRegularFile()) {
                            files.add(file);
                        }
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFileFailed(Path file, IOException exception) {
                        return FileVisitResult.CONTINUE;
                    }
                });
        files.sort(Comparator.comparing(Path::toString));
        return files;
    }

    private static String format(FileResult result, Options options) {
        String action = switch (result.status()) {
            case COMPRESSED -> "COMPRESS";
            case DRY_RUN -> "WOULD-COMPRESS";
            case SKIPPED -> "SKIP";
            case FAILED -> "ERROR";
        };
        String relative;
        try {
            relative = options.getInput().relativize(result.source()).toString();
        } catch (IllegalArgumentException e) {
            relative = result.source().toString();
        }
        String sizes = result.status() == Status.SKIPPED || result.status() == Status.FAILED
                ? Long.toString(result.beforeBytes()) + " bytes"
                : result.beforeBytes() + " -> " + result.afterBytes() + " bytes";
        return "[" + action + "] " + relative + " (" + sizes + "): " + result.detail();
    }

    private static long sizeOrZero(Path file) {
        try {
            return Files.size(file);
        } catch (IOException e) {
            return 0;
        }
    }
}
