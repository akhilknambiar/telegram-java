package com.example.telegramjava;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Pure-JDK transfer of JPEG metadata segments. APP1 (EXIF/XMP), APP2 (ICC) and COM
 * segments are copied byte-for-byte from the original into a freshly encoded JPEG,
 * so orientation, capture date, GPS and colour profiles survive the re-encode.
 */
final class JpegSegments {

    private JpegSegments() {
    }

    private record Segment(int marker, int start, int end, byte[] bytes) {
    }

    private static final class Headers {
        final List<Segment> segments = new ArrayList<>();
        int sosStart = -1;
    }

    /** Returns every APP1..APP15 and COM segment from the original, in file order. */
    static List<byte[]> readMetadata(byte[] jpeg) {
        List<byte[]> metadata = new ArrayList<>();
        for (Segment segment : parse(jpeg).segments) {
            if (isMetadata(segment.marker())) {
                metadata.add(segment.bytes().clone());
            }
        }
        return metadata;
    }

    /**
     * Rebuilds a JPEG with the given metadata inserted just after the JFIF APP0 header.
     * Any APPn/COM segments produced by the encoder are dropped first so metadata is
     * never duplicated. If the bytes are not a parseable JPEG stream they are returned
     * untouched.
     */
    static byte[] writeWithMetadata(byte[] jpeg, List<byte[]> metadata) {
        Headers headers = parse(jpeg);
        if (headers.sosStart < 0) {
            return jpeg;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(jpeg.length + 1024);
        out.write(0xFF);
        out.write(0xD8);
        // Keep the JFIF/JFXX APP0 segment(s) from the encoded image first.
        for (Segment segment : headers.segments) {
            if (segment.marker() == 0xE0) {
                out.writeBytes(segment.bytes());
            }
        }
        for (byte[] segment : metadata) {
            out.writeBytes(segment);
        }
        for (Segment segment : headers.segments) {
            int marker = segment.marker();
            // The SOS header is written separately with the scan data below.
            if (marker == 0xE0 || marker == 0xD8 || marker == 0xDA || isMetadata(marker)) {
                continue;
            }
            out.writeBytes(segment.bytes());
        }
        out.write(jpeg, headers.sosStart, jpeg.length - headers.sosStart);
        return out.toByteArray();
    }

    private static boolean isMetadata(int marker) {
        return (marker >= 0xE1 && marker <= 0xEF) || marker == 0xFE;
    }

    /** Parses only the header portion, stopping at the start-of-scan marker. */
    private static Headers parse(byte[] data) {
        Headers headers = new Headers();
        if (data.length < 4 || (data[0] & 0xFF) != 0xFF || (data[1] & 0xFF) != 0xD8) {
            return headers;
        }
        int position = 2;
        while (position + 1 < data.length) {
            if ((data[position] & 0xFF) != 0xFF) {
                break;
            }
            int start = position;
            while (position < data.length && (data[position] & 0xFF) == 0xFF) {
                position++;
            }
            if (position >= data.length) {
                break;
            }
            int marker = data[position++] & 0xFF;
            if (marker == 0x00 || marker == 0xD8 || (marker >= 0xD0 && marker <= 0xD7)) {
                headers.segments.add(new Segment(marker, start, position,
                        Arrays.copyOfRange(data, start, position)));
                continue;
            }
            if (marker == 0xD9 || position + 2 > data.length) {
                break;
            }
            int length = ((data[position] & 0xFF) << 8) | (data[position + 1] & 0xFF);
            if (length < 2 || position + length > data.length) {
                break;
            }
            int end = position + length;
            headers.segments.add(new Segment(marker, start, end,
                    Arrays.copyOfRange(data, start, end)));
            position = end;
            if (marker == 0xDA) {
                headers.sosStart = start;
                break;
            }
        }
        return headers;
    }
}
