package com.example.telegramjava;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/** Console entry point: {@code PhotoCompressorApp <directory>}. */
public final class PhotoCompressorApp {

    /** Exact usage message printed for invalid input. */
    public static final String USAGE =
            "Usage: PhotoCompressorApp <directory>";

    private PhotoCompressorApp() {
    }

    public static void main(String[] args) {
        int status = run(args, System.out, System.err);
        if (status != 0) {
            System.exit(status);
        }
    }

    /**
     * Runs the CLI without terminating the JVM, so it can be tested directly.
     *
     * @return {@code 0} on success, non-zero when the argument is invalid
     */
    static int run(String[] args, PrintStream out, PrintStream err) {
        if (args == null || args.length != 1 || args[0] == null || args[0].isBlank()) {
            err.println(USAGE);
            return 2;
        }
        Path directory;
        try {
            directory = Paths.get(args[0]);
        } catch (RuntimeException e) {
            err.println("Invalid directory: " + args[0]);
            err.println(USAGE);
            return 2;
        }
        if (!Files.isDirectory(directory)) {
            err.println("Not a directory: " + args[0]);
            err.println(USAGE);
            return 2;
        }

        try {
            PhotoCompressor.Result result = new PhotoCompressor().compressDirectory(directory);
            out.println("Scanned: " + directory.toAbsolutePath().normalize());
            out.println("Compressed: " + result.compressed);
            out.println("Skipped: " + result.skipped);
            out.println("Untouched: " + result.untouched);
            out.println("Errors: " + result.errors);
            out.println("Bytes saved: " + result.bytesSaved());
            return 0;
        } catch (IOException e) {
            err.println("Compression failed: " + e.getMessage());
            return 1;
        }
    }
}
