package org.example.smartlibrary.cardgateway.codec;

import java.util.Arrays;

/**
 * PIN or PUK as ASCII digits. Kept as bytes (not String) so it can be wiped after use, and never
 * printed: {@link #toString()} is redacted. Construction validates the Contract format.
 */
public final class CardSecret implements AutoCloseable {

    private final byte[] ascii;

    private CardSecret(char[] digits, int minLength, int maxLength, String label) {
        if (digits == null || digits.length < minLength || digits.length > maxLength) {
            throw new IllegalArgumentException(label + " must be " + minLength
                    + (minLength == maxLength ? "" : ".." + maxLength) + " digits");
        }
        byte[] bytes = new byte[digits.length];
        for (int i = 0; i < digits.length; i++) {
            if (digits[i] < '0' || digits[i] > '9') {
                Arrays.fill(bytes, (byte) 0);
                throw new IllegalArgumentException(label + " must contain only digits");
            }
            bytes[i] = (byte) digits[i];
        }
        this.ascii = bytes;
    }

    /** PIN: ASCII '0'..'9', 4–6 bytes. */
    public static CardSecret pin(char[] digits) {
        return new CardSecret(digits, 4, 6, "PIN");
    }

    /** PUK: ASCII '0'..'9', exactly 8 bytes. */
    public static CardSecret puk(char[] digits) {
        return new CardSecret(digits, 8, 8, "PUK");
    }

    public int length() {
        return ascii.length;
    }

    /** Copies the ASCII bytes into {@code target} at {@code offset}. */
    void copyTo(byte[] target, int offset) {
        System.arraycopy(ascii, 0, target, offset, ascii.length);
    }

    @Override
    public void close() {
        Arrays.fill(ascii, (byte) 0);
    }

    @Override
    public String toString() {
        return "CardSecret[***]";
    }
}
