# PROJECT.md

This file is the single source of truth for this repository. It describes the
final/current state of the project and everything needed to recreate it from
scratch. Git is the changelog; this document is not.

## Project

- Name: `telegram-java`
- Type: Maven / Java 17 command-line photo compressor.
- Purpose: scan a directory and write smaller copies of photos that exceed a
  size threshold, keeping full pixel resolution and metadata so prints remain
  possible. Despite the repository name there is no Telegram API integration.
- Toolchain: Java 17, Maven 3.8.7+, UTF-8 source encoding. No external image
  binaries are invoked; all work is done in the JVM.

## Requirements now in effect

### Input and scanning

- There is no hardcoded directory. The input directory is a required positional
  argument, also accepted as `-i/--input <dir>`, as `input=` in a `--config`
  properties file, or via the `PHOTO_COMPRESSOR_INPUT` environment variable.
- Resolution order (lowest to highest precedence): built-in defaults,
  environment variables, `--config` file, CLI arguments. The positional input
  argument beats `--config`.
- Subdirectories are scanned recursively by default; `--no-recursive` limits the
  scan to files directly inside the input directory.
- The scan collects all files before writing anything, and the output folder is
  excluded from the walk, so compressed copies are never re-processed.
- The input must exist and be a directory; otherwise parsing fails with a clear
  error and usage text.

### Trigger and target

- A file is processed only when `Files.size(file) > --max-bytes` (strictly
  larger). The default is `2,000,000` bytes; `MB` always means `1,000,000`
  bytes, not MiB. Suffixes `K`, `KB`, `M`, `MB`, `G`, `GB` are accepted.
- Files at or below the threshold are left byte-for-byte untouched and are
  reported as skipped.
- `--target-bytes` is the soft aim (`1,000,000` by default) and `--max-bytes` is
  the hard ceiling. If the target is set above the cap it is clamped to the cap.

### Compression strategy

- Pixel dimensions are never reduced: the user may print photos later.
- JPEG: the same-format re-encode tries qualities `0.95, 0.90, 0.85, 0.82`
  (filtered by `--min-quality`, default `0.82`). It accepts the highest quality
  that reaches the soft target, otherwise the smallest result that fits under
  the hard cap. If no quality at or above the floor fits, the file is skipped
  and reported rather than over-compressed.
- JPEG metadata is preserved by copying APP1..APP15 and COM segments from the
  original into the new JPEG using a pure-JDK segment copier: this includes
  EXIF orientation, capture date and GPS (APP1), ICC profiles (APP2) and XMP.
- PNG: re-encoded losslessly, with an exact-palette optimisation when the image
  uses at most 256 opaque colours, plus lossless transfer of ancillary chunks
  (`iCCP`, `pHYs`, `tEXt`, `iTXt`, `zTXt`, `gAMA`, `cHRM`, `sRGB`, `sBIT`,
  `tIME`, `eXIf`). If the result is not smaller, the file is skipped.
- `--lossless` is a bit-exact-pixel mode. JPEG pixels cannot be re-encoded
  losslessly in JPEG format, so this mode writes PNG (same base name, `.png`
  extension) instead. It is documented as generally unable to reach the 1-2 MB
  target for large originals. When combined with `--in-place`, the `.png` is
  written beside the original `.jpg`, which is left untouched.
- HEIC/HEIF, TIFF and camera RAW extensions are detected and skipped with a
  clear reason; other unrecognised extensions are skipped too.
- Any candidate whose bytes are not smaller than the original is skipped, so a
  "compression" run never makes a file larger.

### Output and reporting

- By default compressed copies go into `<input>/compressed/`, mirroring the
  source's relative subfolders and keeping original filenames. Originals are
  never modified. `--output-dir <dir>` overrides the destination.
- `--in-place` replaces originals instead (cannot be combined with
  `--output-dir`); `--dry-run` performs the encode and reports projected sizes
  but writes nothing.
- Every file prints one status line (`COMPRESS`, `WOULD-COMPRESS`, `SKIP`,
  `ERROR`) with before/after sizes and a reason or quality used. A final summary
  gives counts and total bytes saved for changed files.

## Directory layout

```
telegram-java/
├── PROJECT.md                                     (this file; single source of truth)
├── README.md                                      (front page: usage, flags, examples, caveat)
├── pom.xml                                        (Maven build + dependencies)
├── .gitignore                                     (build output + compressed/ folder)
└── src/
    ├── main/
    │   └── java/
    │       └── com/example/telegramjava/
    │           ├── PhotoCompressor.java           (main, CLI run, directory walk, reporting)
    │           ├── Options.java                   (CLI/config/env parsing and validation)
    │           ├── Format.java                    (extension classification and skip reasons)
    │           ├── ImageEncoder.java              (quality ladder, JPEG/PNG/lossless encoding)
    │           ├── JpegSegments.java              (pure-JDK JPEG APPn/COM metadata copy)
    │           └── PngChunks.java                 (pure-JDK PNG ancillary chunk copy)
    └── test/
        └── java/
            └── com/example/telegramjava/
                └── PhotoCompressorTest.java       (11 JUnit 5 behavioural tests)
```

## Class responsibilities

- `PhotoCompressor`: entry point (`main`), `run(Options, PrintStream)`, the
  pre-write directory scan, per-file processing, and the text report. It exposes
  `Status`, `FileResult` and `Report` records so tests can assert on results.
- `Options`: immutable configuration with defaults, environment/config/CLI
  precedence, byte-suffix and quality parsing, and `usage()` help text.
- `Format`: maps extensions to JPEG/PNG/HEIC/TIFF/RAW/OTHER and skip reasons.
- `ImageEncoder`: full-resolution JPEG quality ladder, lossless PNG encoding
  with exact-palette optimisation, and the bit-exact PNG mode.
- `JpegSegments` / `PngChunks`: low-level metadata preservation without native
  tools. `JpegSegments` removes encoder-produced APPn/COM segments before
  inserting the originals, avoiding duplicates.
- `PhotoCompressorTest`: threshold boundaries, untouched small files, full
  resolution, EXIF/filename preservation, PNG losslessness, dry-run, in-place,
  recursion, output-folder exclusion, config file, quality floor, skip reasons
  and help/summary.

## Build configuration (`pom.xml`)

- Coordinates: `com.example:telegram-java:0.1.0-SNAPSHOT`.
- Properties: `project.build.sourceEncoding=UTF-8`, `maven.compiler.release=17`.
- Dependencies: JUnit Jupiter `5.10.2` (test scope), Thumbnailator `0.4.21`
  (quality-controlled JPEG encoding), metadata-extractor `2.22.0` (reads EXIF in
  tests to verify preservation; the application itself uses pure-JDK segment
  copying).
- Plugins: `maven-compiler-plugin` 3.13.0, `maven-surefire-plugin` 3.2.5,
  `exec-maven-plugin` 3.3.0 with
  `mainClass=com.example.telegramjava.PhotoCompressor`.

## Build, test, and run commands

Run these from the repository root:

- `mvn test` — compile and run the JUnit 5 suite (11 tests).
- `mvn exec:java -Dexec.args="--help"` — print CLI help.
- `mvn exec:java -Dexec.args="/path/to/photos"` — compress photos larger than
  2 MB into `/path/to/photos/compressed/`.
- `mvn exec:java -Dexec.args="/path/to/photos --dry-run --max-bytes 1MB"` —
  preview with a 1 MB threshold and no writes.

Quiet equivalents used for verification: `mvn -q test`.

## Caveat: visually lossless vs. hard cap

JPEG re-encoding at full resolution and high quality is *visually* lossless,
not mathematically lossless. A very noisy original may still be larger than the
cap even at the quality floor; in that case the tool skips the file and says so
instead of degrading it further. Use `--lossless` only when bit-exact pixels
matter more than file size; its PNG output is normally much larger than 1-2 MB.
