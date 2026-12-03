package org.example.smartlibrary.cardgateway.apdu;

/**
 * Response APDU split into data and the 2-byte status word. {@link #toString()} omits the data,
 * which can contain personal information (GET_INFO) or photo bytes.
 */
public final class ResponseApdu {

    private final byte[] data;
    private final int sw;

    public ResponseApdu(byte[] data, int sw) {
        if (sw < 0 || sw > 0xFFFF) {
            throw new IllegalArgumentException("SW must be 2 bytes");
        }
        this.data = data.clone();
        this.sw = sw;
    }

    /** Parses raw bytes as received from the card: {@code data || SW1 SW2}. */
    public static ResponseApdu fromBytes(byte[] raw) {
        if (raw.length < 2) {
            throw new IllegalArgumentException("Response APDU must contain at least SW1 SW2");
        }
        byte[] data = java.util.Arrays.copyOf(raw, raw.length - 2);
        int sw = ((raw[raw.length - 2] & 0xFF) << 8) | (raw[raw.length - 1] & 0xFF);
        return new ResponseApdu(data, sw);
    }

    public byte[] data() {
        return data.clone();
    }

    public int dataLength() {
        return data.length;
    }

    public int sw() {
        return sw;
    }

    public String swHex() {
        return String.format("%04X", sw);
    }

    @Override
    public String toString() {
        return "ResponseApdu[len=" + data.length + " SW=" + swHex() + "]";
    }
}
