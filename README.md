# telegram-java

A Maven / Java 17 console application that scans a directory of photos and
compresses the large ones to at most about 2 MB, without losing the originals.
The repository name is historical; there is no Telegram API integration. Image
processing uses the JDK's built-in `javax.imageio`, so there are no runtime
dependencies.

## Prerequisites

- JDK 17
- Maven 3.8.7 or newer (tested with 3.8.7)

## Usage

The directory to scan is passed as the single command-line argument:

```sh
mvn exec:java -Dexec.args=/path/to/photos
```

Or, without Maven:

```sh
java -cp target/classes com.example.telegramjava.PhotoCompressorApp /path/to/photos
```

If the argument is missing or is not an existing directory, the program prints
`Usage: PhotoCompressorApp <directory>` to stderr and exits non-zero.

Example summary for a successful run:

```
Scanned: /path/to/photos
Compressed: 1
Skipped: 0
Untouched: 1
Errors: 0
Bytes saved: 2707955
```

## What it does

- 1 MB = 1024 × 1024 bytes. Only photos **larger than 2 MB** are processed;
  smaller ones are left untouched.
- Photos are re-encoded at high quality (JPEG quality 0.90) in their original
  format. If the result is still over 2 MB, pixel dimensions are reduced by
  15% per step until it fits. Results are therefore at or below 2 MB (often
  within the 1-2 MB band), with quality kept high in case you want prints.
- Supported formats: JPEG (`.jpg`, `.jpeg`), PNG, BMP and GIF. HEIC, WebP and
  RAW are out of scope.
- Original files are never overwritten or deleted.

## Output folders

Running the CLI creates two folders inside the scanned directory:

| Folder | Contents |
| --- | --- |
| `success/` | Compressed photos, keeping their original names and formats. |
| `skipped/` | Byte-for-byte copies of photos that could not be reduced below the target. |

The scan is recursive but skips those two folders, so repeated runs never
reprocess the program's own output. Duplicate filenames get `-1`, `-2`, ...
suffixes. EXIF orientation is honored best-effort; other metadata (ICC
profiles, comments) is not preserved.

## Quick start

Run all commands from the repository root.

```sh
mvn test        # compile and run the JUnit 5 test suite
mvn -q test     # quiet verification
```

Quiet run verification:

```sh
mvn -q exec:java -Dexec.args=/path/to/photos
```

## Project structure

```
telegram-java/
├── PROJECT.md                                   (single source of truth)
├── README.md                                    (this file)
├── pom.xml                                      (Maven build configuration)
├── .gitignore
└── src/
    ├── main/
    │   └── java/com/example/telegramjava/
    │       ├── PhotoCompressorApp.java          (CLI entry point, validation, summary)
    │       └── PhotoCompressor.java             (scan + compression core)
    └── test/
        └── java/com/example/telegramjava/
            └── PhotoCompressorTest.java         (JUnit 5 tests)
```

## Build configuration

`pom.xml` uses coordinates `com.example:telegram-java:0.1.0-SNAPSHOT`, targets
Java 17 (`maven.compiler.release=17`), and uses UTF-8 source encoding. Tests use
JUnit 5 (Jupiter) and `exec-maven-plugin` runs
`com.example.telegramjava.PhotoCompressorApp`. There are no runtime dependencies.

## Source of truth

[PROJECT.md](PROJECT.md) is the authoritative specification for this
repository. It describes the final/current state of the project and everything
needed to recreate it from scratch.
