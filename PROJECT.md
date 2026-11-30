# PROJECT.md

This file is the single source of truth for this repository. It describes the
final/current state of the project and everything needed to recreate it from
scratch. Git is the changelog; this document is not.

## Project

- Name: `telegram-java` (Maven coordinates `com.example:telegram-java:0.1.0-SNAPSHOT`).
- Type: Maven / Java 17 console application.
- Purpose: scan a directory of photos and compress only the large ones so each
  result lands at or under ~2 MB, with no loss of original files. The repository
  name is historical; there is no Telegram API integration.
- Everything runs offline: image I/O uses the JDK's built-in `javax.imageio`.

## CLI and usage

The program takes exactly one argument: the directory to scan.

```sh
mvn exec:java -Dexec.args=/path/to/photos
```

Equivalent when running the compiled classes directly:

```sh
java -cp target/classes com.example.telegramjava.PhotoCompressorApp /path/to/photos
```

`com.example.telegramjava.PhotoCompressorApp.main` validates that the argument
is present and is an existing directory. On bad input it prints
`Usage: PhotoCompressorApp <directory>` (plus a reason when applicable) to
stderr and exits with status `2`. On success it prints a summary to stdout and
exits `0`; an unexpected I/O failure prints the reason and exits `1`.

The exit-safe, testable entry point is the package-private static method
`PhotoCompressorApp.run(String[] args, PrintStream out, PrintStream err)`, which
returns the status instead of terminating the JVM; `main` delegates to it and
calls `System.exit` only for non-zero status.

Summary lines printed on success (counts are for this run only):

```
Scanned: <absolute normalized directory>
Compressed: <n>
Skipped: <n>
Untouched: <n>
Errors: <n>
Bytes saved: <n>
```

"Bytes saved" is the sum of `(original size - compressed size)` over photos
successfully written to `success/`.

## Size rules

- 1 MB means `1024 * 1024` bytes.
- Only supported image files strictly larger than `2 MB` are processed.
  Files of `2 MB` or less are counted as `untouched` and left exactly where
  they are.
- The compression target ceiling is `2 MB` (the upper bound of the 1-2 MB
  band). A highly compressible photo may end up below 1 MB; that is fine,
  smaller is better.
- The target is applied only as an upper bound, never as a reason to inflate a
  small result.

## Compression behavior

`com.example.telegramjava.PhotoCompressor` is the testable core. For each
candidate file:

1. Read the image with `ImageIO.read`. If it cannot be read, treat it as
   uncompressible and take step 5.
2. Best-effort EXIF orientation: parse the `Orientation` tag (values 1-8) from
   a JPEG APP1/EXIF segment and physically apply the corresponding rotate/flip
   to a copy. Parse failures simply leave the image as-is.
3. Re-encode at full pixel resolution, keeping the original format. JPEG is
   written at high quality `0.90`; PNG/BMP/GIF are encoded losslessly with
   their standard ImageIO writers.
4. If the encoded bytes still exceed `2 MB`, downscale by a factor of `0.85`
   per step (bicubic interpolation) and re-encode, repeating until the encoded
   size is at most `2 MB`. Dimensions never increase. The loop is bounded by
   `MAX_SCALE_STEPS = 100` and stops at 1x1 if that is reached.
5. If no encoding fits, or the best encoding is not smaller than the original,
   copy the original unchanged into `skipped/`.
6. Otherwise write the result into `success/`, preserving the original
   filename and format. A filename that already exists in the output folder is
   given a `-1`, `-2`, ... suffix before the extension.

Originals are never overwritten, modified, or deleted. Malformed images,
unreadable files, and write failures are handled without aborting the scan;
write failures increment `Errors`.

## Output layout

Both output folders are created inside the scanned directory on every run,
even when there is nothing to compress:

```
<scanned-directory>/
├── success/   compressed photos (original filenames, format preserved)
└── skipped/   byte-for-byte copies of photos that could not be reduced
```

The scan is recursive (`Files.walk`) but excludes `success/` and `skipped/`, so
re-running the CLI never reprocesses its own output. Output folders are flat:
subdirectory structure from the source tree is not mirrored, and collisions are
resolved with numbered suffixes.

## Supported formats and limits

- Supported (JDK `ImageIO`, no added runtime dependency): JPEG (`.jpg`,
  `.jpeg`), PNG, BMP, GIF. Case-insensitive extension matching.
- Each file keeps its original format; no format conversion is performed.
- HEIC, WebP, RAW and other formats are out of scope and are ignored.
- JPEG/BMP/GIF metadata such as EXIF, ICC profiles and comments is not carried
  into encoded output; only orientation is honored. Animated GIFs are reduced
  to their first frame by `ImageIO.read`.
- BMP/GIF have no quality parameter, so their size is reduced only by
  downscaling.

## Configurable assumptions

These are named constants in `PhotoCompressor`, so they are easy to change:

| Constant | Value | Meaning |
| --- | --- | --- |
| `MB` | `1024L * 1024L` | Binary megabyte |
| `THRESHOLD_BYTES` | `2 * MB` | Only larger files are processed |
| `TARGET_BYTES` | `2 * MB` | Ceiling for a compressed result |
| `JPEG_QUALITY` | `0.90` | High quality kept for possible prints |
| `SCALE_STEP` | `0.85` | Per-step dimension reduction |
| `MAX_SCALE_STEPS` | `100` | Safety bound on the downscale loop |
| `SUCCESS_DIR` / `SKIPPED_DIR` | `"success"` / `"skipped"` | Output folder names |
| `SUPPORTED_FORMATS` | `jpg, jpeg, png, bmp, gif` | Recognized extensions |

## Directory layout

```
telegram-java/
├── PROJECT.md                                   (this file, single source of truth)
├── README.md                                    (front-page overview derived from this file)
├── pom.xml                                      (Maven build configuration)
├── .gitignore
└── src/
    ├── main/
    │   └── java/com/example/telegramjava/
    │       ├── PhotoCompressorApp.java          (CLI entry point, validation, summary)
    │       └── PhotoCompressor.java             (scan + compression core, constants)
    └── test/
        └── java/com/example/telegramjava/
            └── PhotoCompressorTest.java         (JUnit 5 tests using @TempDir)
```

## Build configuration (`pom.xml`)

- Model version `4.0.0`, coordinates `com.example:telegram-java:0.1.0-SNAPSHOT`.
- Properties: `project.build.sourceEncoding=UTF-8`,
  `maven.compiler.release=17`, `junit.version=5.10.2`.
- Plugins: `maven-compiler-plugin` 3.13.0, `maven-surefire-plugin` 3.2.5, and
  `exec-maven-plugin` 3.3.0 with
  `mainClass=com.example.telegramjava.PhotoCompressorApp`.
- Dependencies: JUnit Jupiter 5.10.2 (`org.junit.jupiter:junit-jupiter`,
  test scope) only. There are no runtime dependencies.

## Build, test, and run commands

Run from the repository root:

- `mvn test` — compile and run the JUnit 5 suite.
- `mvn -q test` — quiet form used for verification.
- `mvn exec:java -Dexec.args=/path/to/photos` — scan and compress that directory.
- `mvn -q exec:java -Dexec.args=/path/to/photos` — quiet form used for verification.

## Automated tests

`PhotoCompressorTest` uses JUnit 5 `@TempDir` and generated `BufferedImage`s
(incompressible noise for large files) to cover: processing only files larger
than 2 MB; compressed output at or below the target with dimensions no larger
than the original; small files untouched; unreadable/unshrinkable files copied
to `skipped/`; recursive scanning that skips the output folders; filename
collisions; JPEG format preservation and the CLI summary; invalid directory /
missing / extra arguments producing a usage error; and EXIF orientation
handling. Output-folder creation is asserted as part of these tests.
