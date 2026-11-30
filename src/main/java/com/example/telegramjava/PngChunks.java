package com.example.telegramjava;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/** Pure-JDK transfer of lossless PNG metadata chunks (ICC profile, EXIF, text, DPI). */
final class PngChunks {

    private static final byte[] SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};

    /** Ancillary chunks that are safe to copy even if the encoder changes the colour type. */
    private static final Set<String> KEEP = Set.of(
            "iCCP", "pHYs", "tEXt", "iTXt", "zTXt", "gAMA", "cHRM", "sRGB", "sBIT", "tIME", "eXIf");

    private PngChunks() {
    }

    private record Chunk(String type, byte[] bytes) {
    }

    static List<byte[]> readAncillary(byte[] png) {
        List<byte[]> chunks = new ArrayList<>();
        for (Chunk chunk : parse(png)) {
            if (KEEP.contains(chunk.type())) {
                chunks.add(chunk.bytes().clone());
            }
        }
        return chunks;
    }

    /** Inserts the copied chunks directly after IHDR, before PLTE/IDAT as PNG requires. */
    static byte[] writeWithAncillary(byte[] png, List<byte[]> chunks) {
        List<Chunk> parsed = parse(png);
        if (parsed.isEmpty()) {
            return png;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(png.length + 1024);
        out.writeBytes(SIGNATURE);
        out.writeBytes(parsed.get(0).bytes()); // IHDR
        for (byte[] chunk : chunks) {
            out.writeBytes(chunk);
        }
        for (int i = 1; i < parsed.size(); i++) {
            if (!KEEP.contains(parsed.get(i).type())) {
                out.writeBytes(parsed.get(i).bytes());
            }
        }
        return out.toByteArray();
    }

    private static List<Chunk> parse(byte[] data) {
        List<Chunk> chunks = new ArrayList<>();
        if (data.length < 8) {
            return chunks;
        }
        for (int i = 0; i < SIGNATURE.length; i++) {
            if (data[i] != SIGNATURE[i]) {
                return chunks;
            }
        }
        int position = 8;
        while (position + 12 <= data.length) {
            long length = ((long) (data[position] & 0xFF) << 24)
                    | ((long) (data[position + 1] & 0xFF) << 16)
                    | ((long) (data[position + 2] & 0xFF) << 8)
                    | (data[position + 3] & 0xFFL);
            if (length > Integer.MAX_VALUE - 12 || position + 12 + length > data.length) {
                break;
            }
            String type = new String(data, position + 4, 4, StandardCharsets.US_ASCII);
            int end = position + 12 + (int) length;
            chunks.add(new Chunk(type, Arrays.copyOfRange(data, position, end)));
            position = end;
            if ("IEND".equals(type)) {
                break;
            }
        }
        return chunks;
    }
}
