package com.example.telegramjava;

/** Runnable console application that prints the Hello world greeting. */
public final class HelloWorld {

    /** The exact greeting this application prints. */
    public static final String GREETING = "Hello world";

    private HelloWorld() {
    }

    public static void main(String[] args) {
        System.out.println(GREETING);
    }
}
