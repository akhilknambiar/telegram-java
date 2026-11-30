# telegram-java

A minimal Maven / Java 17 console application that prints `Hello world` to
standard output. Despite the repository name, this project does **not** include
any Telegram API integration.

## Prerequisites

- JDK 17
- Maven 3.8.7 or newer (tested with 3.8.7)

## Quick start

Run all commands from the repository root.

Compile the project and run the JUnit 5 test suite:

```sh
mvn test
```

Run the application; it prints `Hello world`:

```sh
mvn exec:java
```

Expected output:

```
Hello world
```

Quiet equivalents used for verification:

```sh
mvn -q test
mvn -q exec:java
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
    │   └── java/
    │       └── com/example/telegramjava/
    │           └── HelloWorld.java              (app entry point; greeting constant + main)
    └── test/
        └── java/
            └── com/example/telegramjava/
                └── HelloWorldTest.java          (JUnit 5 test of the greeting)
```

## Build configuration

The Maven build (`pom.xml`) uses the coordinates
`com.example:telegram-java:0.1.0-SNAPSHOT`, targets Java 17
(`maven.compiler.release=17`), and uses UTF-8 source encoding.

Tests use JUnit 5 (Jupiter). The `exec-maven-plugin` is configured with
`mainClass=com.example.telegramjava.HelloWorld` so the application can be run
directly. The greeting is exposed as the public constant `HelloWorld.GREETING`,
whose value is exactly `Hello world`.

## Source of truth

[PROJECT.md](PROJECT.md) is the authoritative specification for this
repository. It describes the final/current state of the project and everything
needed to recreate it from scratch.
