package com.example.telegramjava;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class HelloWorldTest {

    @Test
    void greetingIsHelloWorld() {
        assertEquals("Hello world", HelloWorld.GREETING);
    }
}
