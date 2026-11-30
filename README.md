# telegram-java

A Maven / Java 17 command-line tool that scans a directory and writes smaller
copies of photos that are larger than a size threshold. It keeps the original
pixel dimensions (so prints are still possible), preserves EXIF/ICC metadata and
filenames, and never modifies the originals unless you explicitly ask it to.
Despite the repository name there is no Telegram API integration.

## Prerequisites

- JDK 17
- Maven 3.8.7 or newer (tested with 3.8.7)

## Quick start

Run these from the repository root:

```sh
mvn test
mvn exec:java -Dexec.args="--help"
mvn exec:java -Dexec.args="/path/to/photos"
```

By default, photos strictly larger than 2,000,000 bytes are written to
`/path/to/photos/compressed/`, keeping their relative subfolders and filenames.
Files at or below the threshold are left byte-for-byte untouched. Subfolders are
scanned recursively and the output folder is never scanned.

Sample output:

```
[COMPRESS] 2024/holiday.jpg (3,142,118 -> 934,112 bytes): quality 82%, 3142118 -> 934112 bytes
[SKIP] small.jpg (140,221 bytes): at or below the 2000000-byte threshold
[SKIP] scan.tiff (4,000,000 bytes): TIFF images are not supported (left unchanged)
Summary: 1 compressed, 0 would-compress, 2 skipped, 0 failed; 3,142,118 -> 934,112 bytes for changed files (70.3% smaller).
```

## Options

```
Usage: PhotoCompressor <input-directory> [options]

  <input-directory>       Required unless supplied via --input, --config or env var.
  -i, --input <dir>       Input directory (alternative to the positional argument).
  -o, --output-dir <dir>  Output folder (default: <input-directory>/compressed).
      --max-bytes <n>     Process files strictly larger than n bytes (default: 2000000).
      --target-bytes <n>  Soft aim for output size (default: 1000000, clamped to max-bytes).
      --min-quality <q>   Lowest JPEG quality, 0.01-1 or 1-100 (default: 0.82).
      --no-recursive      Do not descend into subdirectories.
      --in-place          Replace originals instead of writing copies.
      --dry-run           Report what would happen without writing any files.
      --lossless          Bit-exact pixels only: writes PNG even for JPEG input.
      --config <file>     Load defaults from a Java properties file.
  -h, --help              Print this help.
```

Byte values accept `K`, `KB`, `M`, `MB`, `G` and `GB` suffixes (decimal, so
`2MB` = 2,000,000 bytes). `min-quality` accepts either `0.82` or `82`.

Values are resolved in this order, lowest to highest precedence: built-in
defaults, environment variables, a `--config` properties file, then CLI
arguments. Supported environment variables are `PHOTO_COMPRESSOR_INPUT`,
`PHOTO_COMPRESSOR_OUTPUT_DIR`, `PHOTO_COMPRESSOR_MAX_BYTES`,
`PHOTO_COMPRESSOR_TARGET_BYTES`, `PHOTO_COMPRESSOR_MIN_QUALITY`,
`PHOTO_COMPRESSOR_RECURSIVE`, `PHOTO_COMPRESSOR_IN_PLACE`,
`PHOTO_COMPRESSOR_DRY_RUN` and `PHOTO_COMPRESSOR_LOSSLESS`. A config file uses
the same lowercase dashed keys, e.g.:

```properties
input=/photos
max-bytes=2MB
target-bytes=1MB
recursive=true
```

## Examples

Preview a dry run with a 1 MB threshold:

```sh
mvn exec:java -Dexec.args="/photos --dry-run --max-bytes 1MB"
```

Compress only the top-level folder into a custom output directory, stopping at
quality 85:

```sh
mvn exec:java -Dexec.args="/photos --no-recursive --output-dir /backup/photos-small --min-quality 85"
```

Replace originals in place (no `compressed/` folder is created):

```sh
mvn exec:java -Dexec.args="/photos --in-place"
```

Load everything from a config file:

```sh
mvn exec:java -Dexec.args="--config /etc/photo-compressor.properties"
```

## Quality, formats and the hard cap

- JPEGs are re-encoded at **full resolution** at quality 95, 90, 85 or 82,
  stopping as soon as the result is around 1 MB. EXIF (orientation, capture
  date, GPS), ICC profiles and XMP are copied byte-for-byte from the original.
- PNGs are re-encoded losslessly, with an exact-palette optimisation when
  possible. Nothing is written if the result is not smaller.
- HEIC/HEIF, TIFF and camera RAW files are detected and skipped with a clear
  message; they are not converted.
- `--lossless` means bit-exact pixels. Since JPEG cannot be re-encoded
  losslessly in the same format, this mode writes PNG files instead (same base
  name, `.png` extension). It generally cannot reach the 1-2 MB target for large
  originals. With `--in-place --lossless`, the PNG is written beside the
  original JPEG (which is left untouched).

**Important caveat:** "without losing quality" is interpreted as *visually*
lossless, not mathematically lossless. A high-quality JPEG re-encode can still
change pixels slightly, and very noisy originals may not fit under the cap even
at the quality floor. In that case the tool skips the file and reports why
instead of over-compressing it. Use `--lossless` when bit-exact pixels matter
more than size.

## Build configuration

`pom.xml` uses coordinates `com.example:telegram-java:0.1.0-SNAPSHOT`, targets
Java 17 with UTF-8 sources, and uses JUnit 5 for tests. Dependencies are
Thumbnailator (quality-controlled JPEG encoding) and metadata-extractor (used
by tests to verify EXIF); no external image binaries are required. The
`exec-maven-plugin` main class is `com.example.telegramjava.PhotoCompressor`.

Project structure:

```
telegram-java/
├── PROJECT.md                                     (single source of truth)
├── README.md                                      (this file)
├── pom.xml
├── .gitignore
└── src/
    ├── main/java/com/example/telegramjava/
    │   ├── PhotoCompressor.java
    │   ├── Options.java
    │   ├── Format.java
    │   ├── ImageEncoder.java
    │   ├── JpegSegments.java
    │   └── PngChunks.java
    └── test/java/com/example/telegramjava/
        └── PhotoCompressorTest.java
```

[PROJECT.md](PROJECT.md) is the authoritative specification for this repository.
