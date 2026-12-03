package org.example.smartlibrary.cardgateway.codec;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HexFormat;

/** Big-endian unsigned integers, BCD dates, fixed-width padded text and hex, as defined by the Contract. */
public final class BinaryFields {

    private static final HexFormat HEX = HexFormat.of().withUpperCase();

    private BinaryFields() {
    }

    public static void putUnsigned(byte[] target, int offset, int width, long value) {
        requireRange("value", value, 0, width == 8 ? Long.MAX_VALUE : (1L << (8 * width)) - 1);
        for (int i = width - 1; i >= 0; i--) {
            target[offset + i] = (byte) (value & 0xFF);
            value >>>= 8;
        }
    }

    public static long getUnsigned(byte[] source, int offset, int width) {
        long value = 0;
        for (int i = 0; i < width; i++) {
            value = (value << 8) | (source[offset + i] & 0xFF);
        }
        return value;
    }

    /** {@code YYYYMMDD} as 4 BCD bytes, e.g. 2027-12-31 → 20 27 12 31. A null date is written as 00 00 00 00. */
    public static void putBcdDate(byte[] target, int offset, LocalDate date) {
        if (date == null) {
            return;
        }
        String digits = String.format("%04d%02d%02d", date.getYear(), date.getMonthValue(), date.getDayOfMonth());
        if (digits.length() != 8) {
            throw new IllegalArgumentException("Year out of BCD range: " + date);
        }
        for (int i = 0; i < 4; i++) {
            int high = digits.charAt(2 * i) - '0';
            int low = digits.charAt(2 * i + 1) - '0';
            target[offset + i] = (byte) ((high << 4) | low);
        }
    }

    /** Reverse of {@link #putBcdDate}; 00 00 00 00 decodes to null. */
    public static LocalDate getBcdDate(byte[] source, int offset) {
        StringBuilder digits = new StringBuilder(8);
        boolean allZero = true;
        for (int i = 0; i < 4; i++) {
            int b = source[offset + i] & 0xFF;
            int high = b >>> 4;
            int low = b & 0x0F;
            if (high > 9 || low > 9) {
                throw new IllegalArgumentException("Invalid BCD byte at offset " + (offset + i));
            }
            allZero &= b == 0;
            digits.append(high).append(low);
        }
        if (allZero) {
            return null;
        }
        return LocalDate.of(Integer.parseInt(digits.substring(0, 4)),
                Integer.parseInt(digits.substring(4, 6)), Integer.parseInt(digits.substring(6, 8)));
    }

    /** ASCII text left-aligned and 00-padded. Rejects non-ASCII and values that do not fit (no silent loss). */
    public static void putAsciiPadded(byte[] target, int offset, int width, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.US_ASCII);
        if (!new String(bytes, StandardCharsets.US_ASCII).equals(value)) {
            throw new IllegalArgumentException("Value must be ASCII");
        }
        if (bytes.length > width) {
            throw new IllegalArgumentException("Value exceeds " + width + " bytes");
        }
        System.arraycopy(bytes, 0, target, offset, bytes.length);
    }

    /**
     * UTF-8 text truncated to at most {@code width} bytes WITHOUT splitting a multi-byte character
     * (Contract 3.2), then 00-padded.
     */
    public static void putUtf8Truncated(byte[] target, int offset, int width, String value) {
        if (value == null) {
            return;
        }
        int written = 0;
        for (int i = 0; i < value.length(); ) {
            int codePoint = value.codePointAt(i);
            byte[] encoded = new String(Character.toChars(codePoint)).getBytes(StandardCharsets.UTF_8);
            if (written + encoded.length > width) {
                break;
            }
            System.arraycopy(encoded, 0, target, offset + written, encoded.length);
            written += encoded.length;
            i += Character.charCount(codePoint);
        }
    }

    /**
     * Longest prefix of {@code value} whose UTF-8 encoding fits in {@code width} bytes, cut on a code-point
     * boundary: exactly what {@link #putUtf8Truncated} writes. Lets callers report a truncation.
     */
    public static String utf8Prefix(String value, int width) {
        if (value == null) {
            return null;
        }
        int bytes = 0;
        int i = 0;
        while (i < value.length()) {
            int codePoint = value.codePointAt(i);
            int size = codePoint < 0x80 ? 1 : codePoint < 0x800 ? 2 : codePoint < 0x10000 ? 3 : 4;
            if (bytes + size > width) {
                break;
            }
            bytes += size;
            i += Character.charCount(codePoint);
        }
        return value.substring(0, i);
    }

    /** Reads a 00-padded text field (stops at the first 00). */
    public static String getPaddedText(byte[] source, int offset, int width, java.nio.charset.Charset charset) {
        int end = offset;
        while (end < offset + width && source[end] != 0) {
            end++;
        }
        return new String(source, offset, end - offset, charset);
    }

    public static String toHex(byte[] bytes) {
        return HEX.formatHex(bytes);
    }

    public static byte[] fromHex(String hex) {
        return HEX.parseHex(hex);
    }

    static void requireRange(String name, long value, long min, long max) {
        if (value < min || value > max) {
            throw new IllegalArgumentException(name + " must be in [" + min + ", " + max + "], got " + value);
        }
    }
}
