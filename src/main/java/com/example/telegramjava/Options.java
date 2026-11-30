package com.example.telegramjava;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

/** Immutable, validated configuration for a {@link PhotoCompressor} run. */
public final class Options {

    /** 2 MB, where MB is decimal (1,000,000 bytes). Files larger than this are processed. */
    public static final long DEFAULT_MAX_BYTES = 2_000_000L;
    /** Soft aim for compressed output; never used to override the hard cap. */
    public static final long DEFAULT_TARGET_BYTES = 1_000_000L;
    /** Lowest JPEG quality that may be used; below it the file is skipped. */
    public static final double DEFAULT_MIN_QUALITY = 0.82;

    private final Path input;
    private final Path output;
    private final long maxBytes;
    private final long targetBytes;
    private final double minQuality;
    private final boolean recursive;
    private final boolean inPlace;
    private final boolean dryRun;
    private final boolean lossless;
    private final boolean help;

    public Options(Path input, Path output, long maxBytes, long targetBytes, double minQuality,
                   boolean recursive, boolean inPlace, boolean dryRun, boolean lossless, boolean help) {
        if (maxBytes <= 0) {
            throw new IllegalArgumentException("max-bytes must be greater than zero");
        }
        if (targetBytes <= 0) {
            throw new IllegalArgumentException("target-bytes must be greater than zero");
        }
        if (targetBytes > maxBytes) {
            throw new IllegalArgumentException("target-bytes must not exceed max-bytes");
        }
        if (minQuality <= 0 || minQuality > 1) {
            throw new IllegalArgumentException("min-quality must be in the range (0, 1]");
        }
        if (inPlace && output != null) {
            throw new IllegalArgumentException("--in-place cannot be combined with --output-dir");
        }
        this.input = input;
        this.output = output;
        this.maxBytes = maxBytes;
        this.targetBytes = targetBytes;
        this.minQuality = minQuality;
        this.recursive = recursive;
        this.inPlace = inPlace;
        this.dryRun = dryRun;
        this.lossless = lossless;
        this.help = help;
    }

    public Path getInput() {
        return input;
    }

    public Path getOutput() {
        return output;
    }

    /** Directory compressed copies are written to (the input itself in --in-place mode). */
    public Path outputDir() {
        if (inPlace) {
            return input;
        }
        return output != null ? output : input.resolve("compressed");
    }

    public long getMaxBytes() {
        return maxBytes;
    }

    public long getTargetBytes() {
        return targetBytes;
    }

    public double getMinQuality() {
        return minQuality;
    }

    public boolean isRecursive() {
        return recursive;
    }

    public boolean isInPlace() {
        return inPlace;
    }

    public boolean isDryRun() {
        return dryRun;
    }

    public boolean isLossless() {
        return lossless;
    }

    public boolean isHelp() {
        return help;
    }

    /**
     * Parses CLI arguments. Values are resolved in this order of increasing precedence:
     * built-in defaults, environment variables, a {@code --config} properties file, then
     * CLI arguments (including the positional input directory).
     */
    public static Options parse(String[] args) {
        Map<String, String> values = new LinkedHashMap<>();
        putEnv(values, "PHOTO_COMPRESSOR_INPUT", "input");
        putEnv(values, "PHOTO_COMPRESSOR_OUTPUT_DIR", "output-dir");
        putEnv(values, "PHOTO_COMPRESSOR_MAX_BYTES", "max-bytes");
        putEnv(values, "PHOTO_COMPRESSOR_TARGET_BYTES", "target-bytes");
        putEnv(values, "PHOTO_COMPRESSOR_MIN_QUALITY", "min-quality");
        putEnv(values, "PHOTO_COMPRESSOR_RECURSIVE", "recursive");
        putEnv(values, "PHOTO_COMPRESSOR_IN_PLACE", "in-place");
        putEnv(values, "PHOTO_COMPRESSOR_DRY_RUN", "dry-run");
        putEnv(values, "PHOTO_COMPRESSOR_LOSSLESS", "lossless");

        boolean help = false;
        String positionalInput = null;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "--help", "-h" -> help = true;
                case "--config" -> loadConfig(values, Path.of(valueAfter(args, ++i, arg)));
                case "--input", "-i" -> values.put("input", valueAfter(args, ++i, arg));
                case "--output-dir", "--output", "-o" -> values.put("output-dir", valueAfter(args, ++i, arg));
                case "--max-bytes" -> values.put("max-bytes", valueAfter(args, ++i, arg));
                case "--target-bytes" -> values.put("target-bytes", valueAfter(args, ++i, arg));
                case "--min-quality" -> values.put("min-quality", valueAfter(args, ++i, arg));
                case "--no-recursive" -> values.put("recursive", "false");
                case "--recursive" -> values.put("recursive", "true");
                case "--in-place" -> values.put("in-place", "true");
                case "--dry-run" -> values.put("dry-run", "true");
                case "--lossless" -> values.put("lossless", "true");
                default -> {
                    if (arg.startsWith("-")) {
                        throw new IllegalArgumentException("Unknown option: " + arg);
                    }
                    if (positionalInput != null) {
                        throw new IllegalArgumentException("Only one input directory may be given");
                    }
                    positionalInput = arg;
                }
            }
        }
        if (positionalInput != null) {
            values.put("input", positionalInput);
        }

        if (help) {
            return new Options(null, null, DEFAULT_MAX_BYTES, DEFAULT_TARGET_BYTES,
                    DEFAULT_MIN_QUALITY, true, false, false, false, true);
        }

        String rawInput = values.get("input");
        if (rawInput == null || rawInput.isBlank()) {
            throw new IllegalArgumentException(
                    "An input directory is required (positional argument, --input, --config, or PHOTO_COMPRESSOR_INPUT)");
        }
        Path input = Path.of(rawInput).toAbsolutePath().normalize();
        if (!Files.isDirectory(input)) {
            throw new IllegalArgumentException("Input directory does not exist or is not a directory: " + input);
        }
        Path output = values.containsKey("output-dir") && !values.get("output-dir").isBlank()
                ? Path.of(values.get("output-dir")).toAbsolutePath().normalize() : null;

        long maxBytes = parseBytes(values.getOrDefault("max-bytes", Long.toString(DEFAULT_MAX_BYTES)), "max-bytes");
        // A soft aim above the hard cap makes no sense; clamp it to the cap.
        long targetBytes = Math.min(maxBytes,
                parseBytes(values.getOrDefault("target-bytes", Long.toString(DEFAULT_TARGET_BYTES)), "target-bytes"));
        double minQuality = parseQuality(values.getOrDefault("min-quality", Double.toString(DEFAULT_MIN_QUALITY)));
        boolean recursive = parseBoolean(values.getOrDefault("recursive", "true"), "recursive");
        boolean inPlace = parseBoolean(values.getOrDefault("in-place", "false"), "in-place");
        boolean dryRun = parseBoolean(values.getOrDefault("dry-run", "false"), "dry-run");
        boolean lossless = parseBoolean(values.getOrDefault("lossless", "false"), "lossless");

        return new Options(input, output, maxBytes, targetBytes, minQuality,
                recursive, inPlace, dryRun, lossless, false);
    }

    public static String usage() {
        return """
                Usage: PhotoCompressor <input-directory> [options]

                Scans a directory and writes smaller copies of photos that are strictly
                larger than the threshold. Originals are never modified unless --in-place
                is given. Files at or below the threshold are left byte-for-byte untouched.

                Options:
                  <input-directory>       Required unless supplied via --input, --config or env var.
                  -i, --input <dir>       Input directory (alternative to the positional argument).
                  -o, --output-dir <dir>  Output folder (default: <input-directory>/compressed).
                      --max-bytes <n>     Process files strictly larger than n bytes (default: 2000000).
                      --target-bytes <n>  Soft aim for output size (default: 1000000, clamped to max-bytes).
                      --min-quality <q>   Lowest JPEG quality, 0.01-1 or 1-100 (default: 0.82).
                      --no-recursive      Do not descend into subdirectories.
                      --in-place          Replace originals instead of writing copies (no --output-dir).
                      --dry-run           Report what would happen without writing any files.
                      --lossless          Bit-exact pixels only: writes PNG even for JPEG input.
                      --config <file>     Load defaults from a Java properties file.
                  -h, --help              Print this help.

                Byte values accept K, KB, M, MB, G and GB suffixes (decimal, e.g. 2MB = 2000000).
                Environment variables: PHOTO_COMPRESSOR_INPUT, PHOTO_COMPRESSOR_OUTPUT_DIR,
                PHOTO_COMPRESSOR_MAX_BYTES, PHOTO_COMPRESSOR_TARGET_BYTES,
                PHOTO_COMPRESSOR_MIN_QUALITY, PHOTO_COMPRESSOR_RECURSIVE,
                PHOTO_COMPRESSOR_IN_PLACE, PHOTO_COMPRESSOR_DRY_RUN,
                PHOTO_COMPRESSOR_LOSSLESS.
                """;
    }

    private static void putEnv(Map<String, String> values, String envKey, String key) {
        String value = System.getenv(envKey);
        if (value != null && !value.isBlank()) {
            values.put(key, value.trim());
        }
    }

    private static void loadConfig(Map<String, String> values, Path file) {
        Properties properties = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            properties.load(in);
        } catch (IOException e) {
            throw new IllegalArgumentException("Cannot read config file: " + file, e);
        }
        copyProperty(values, properties, "input", "input");
        copyProperty(values, properties, "directory", "input");
        copyProperty(values, properties, "output-dir", "output-dir");
        copyProperty(values, properties, "output", "output-dir");
        copyProperty(values, properties, "max-bytes", "max-bytes");
        copyProperty(values, properties, "target-bytes", "target-bytes");
        copyProperty(values, properties, "min-quality", "min-quality");
        copyProperty(values, properties, "recursive", "recursive");
        copyProperty(values, properties, "in-place", "in-place");
        copyProperty(values, properties, "dry-run", "dry-run");
        copyProperty(values, properties, "lossless", "lossless");
    }

    private static void copyProperty(Map<String, String> values, Properties properties, String from, String to) {
        String value = properties.getProperty(from);
        if (value != null && !value.isBlank()) {
            values.put(to, value.trim());
        }
    }

    private static String valueAfter(String[] args, int index, String flag) {
        if (index >= args.length) {
            throw new IllegalArgumentException("Missing value for " + flag);
        }
        return args[index];
    }

    private static long parseBytes(String text, String name) {
        String value = text.trim().toUpperCase(Locale.ROOT);
        long multiplier = 1;
        if (value.endsWith("KB")) {
            multiplier = 1_000L;
            value = value.substring(0, value.length() - 2);
        } else if (value.endsWith("MB")) {
            multiplier = 1_000_000L;
            value = value.substring(0, value.length() - 2);
        } else if (value.endsWith("GB")) {
            multiplier = 1_000_000_000L;
            value = value.substring(0, value.length() - 2);
        } else if (value.endsWith("K")) {
            multiplier = 1_000L;
            value = value.substring(0, value.length() - 1);
        } else if (value.endsWith("M")) {
            multiplier = 1_000_000L;
            value = value.substring(0, value.length() - 1);
        } else if (value.endsWith("G")) {
            multiplier = 1_000_000_000L;
            value = value.substring(0, value.length() - 1);
        }
        try {
            return Math.multiplyExact(Long.parseLong(value.trim()), multiplier);
        } catch (NumberFormatException | ArithmeticException e) {
            throw new IllegalArgumentException("Invalid " + name + " value: " + text, e);
        }
    }

    private static double parseQuality(String text) {
        try {
            double value = Double.parseDouble(text.trim());
            if (value > 1 && value <= 100) {
                value /= 100;
            }
            if (value <= 0 || value > 1) {
                throw new IllegalArgumentException("Invalid min-quality value: " + text);
            }
            return value;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid min-quality value: " + text, e);
        }
    }

    private static boolean parseBoolean(String text, String name) {
        String value = text.trim().toLowerCase(Locale.ROOT);
        return switch (value) {
            case "true", "1", "yes", "on" -> true;
            case "false", "0", "no", "off" -> false;
            default -> throw new IllegalArgumentException("Invalid boolean value for " + name + ": " + text);
        };
    }
}
