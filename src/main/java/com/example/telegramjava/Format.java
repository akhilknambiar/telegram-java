package com.example.telegramjava;

import java.nio.file.Path;
import java.util.Locale;

/** Format classification from a file extension; decides what the compressor may do. */
enum Format {

    JPEG, PNG, HEIC, TIFF, RAW, OTHER;

    boolean isSupported() {
        return this == JPEG || this == PNG;
    }

    String skipReason() {
        return switch (this) {
            case HEIC -> "HEIC/HEIF images are not supported by the JDK image readers";
            case TIFF -> "TIFF images are not supported (left unchanged)";
            case RAW -> "Camera RAW files are not supported (left unchanged)";
            case OTHER -> "unsupported file type";
            default -> "supported format";
        };
    }

    static Format of(Path file) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        String extension = dot < 0 ? "" : name.substring(dot + 1);
        return switch (extension) {
            case "jpg", "jpeg", "jpe" -> JPEG;
            case "png" -> PNG;
            case "heic", "heif", "hif", "hevc" -> HEIC;
            case "tif", "tiff" -> TIFF;
            case "3fr", "arw", "cr2", "cr3", "crw", "dng", "fff", "iiq", "k25", "kdc",
                 "mos", "mrw", "nef", "nrw", "orf", "pef", "ptx", "raf", "raw", "rw2",
                 "rwl", "sr2", "srf", "srw", "x3f" -> RAW;
            default -> OTHER;
        };
    }

    static String extensionOf(Path file) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1);
    }
}
