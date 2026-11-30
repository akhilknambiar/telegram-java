# PROJECT.md

This file is the single source of truth for this repository. It describes the
final/current state of the project and everything needed to recreate it from
scratch. Git is the changelog; this document is not.

## Project

- Name: `telegram-java`
- Type: minimal Maven Java console application
- Purpose: print the greeting `Hello world` to standard output when run.
  Despite the repository name, no Telegram API integration is part of this
  project.

## Current state / requirements now in effect

- The Hello world feature is present: a runnable console application that
  prints exactly `Hello world`.
- `pom.xml` is present and defines the Maven build for the project.
- Toolchain: Java 17, built with Maven (tested with Maven 3.8.7).
- Source encoding is UTF-8.
- Automated tests exist and verify the greeting value.
- `README.md` is a complete front-page document describing the project (what it
  is and that there is no Telegram API integration), its prerequisites
  (JDK 17, Maven 3.8.7+), the build/test/run commands, the directory layout, and
  key build facts. It is derived from, and kept consistent with, this single
  source of truth; every statement in it matches this file and `pom.xml`.

## Directory layout

```
telegram-java/
├── PROJECT.md                                   (this file)
├── README.md                                    (complete front-page overview: description, prerequisites, build/test/run commands, layout)
├── pom.xml                                      (Maven build configuration)
├── .gitignore
└── src/
    ├── main/
    │   └── java/
    │       └── com/example/telegramjava/
    │           └── HelloWorld.java              (app entry point; greeting constant + main)
    └── test/
        └── java/
            └── com/example/telegramjava/
                └── HelloWorldTest.java          (JUnit 5 test of the greeting)
```

## Hello world requirement

`HelloWorld.main` prints exactly `Hello world` (followed by a newline) to
standard output. The greeting text is exposed as a public constant
`HelloWorld.GREETING` so it can be asserted directly in tests without
capturing stdout. The value of that constant is exactly `Hello world`.

## Build configuration (`pom.xml`)

- Model version: `4.0.0`.
- Coordinates: `com.example:telegram-java:0.1.0-SNAPSHOT`.
- Properties: `project.build.sourceEncoding=UTF-8`, `maven.compiler.release=17`.
- Plugins: `maven-compiler-plugin` (Java 17), `maven-surefire-plugin` (runs
  JUnit 5 tests), and `exec-maven-plugin` configured with
  `mainClass=com.example.telegramjava.HelloWorld` so the app runs directly.
- Test dependency: JUnit Jupiter 5 (`org.junit.jupiter:junit-jupiter`).

## Build, test, and run commands

Run all of these from the repository root:

- `mvn test` — compile the project and run the JUnit 5 test suite.
- `mvn exec:java` — run the application; it prints `Hello world`.

The quiet equivalents used for verification are `mvn -q test` and
`mvn -q exec:java`.
