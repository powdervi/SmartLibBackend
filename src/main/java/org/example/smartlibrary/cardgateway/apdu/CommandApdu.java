package org.example.smartlibrary.cardgateway.apdu;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;

/**
 * ISO 7816-4 short command APDU: {@code CLA INS P1 P2 [Lc Data] [Le]}.
 *
 * <p>{@code sensitive} marks commands whose data carries secrets (PIN, PUK) or personal data.
 * {@link #toString()} never prints the data of any command; it is safe to log.
 */
public final class CommandApdu {

    private static final int MAX_SHORT_DATA = 255;
    private static final int MAX_SHORT_LE = 256;

    private final int cla;
    private final int ins;
    private final int p1;
    private final int p2;
    private final byte[] data;
    private final Integer le;
    private final boolean sensitive;

    private CommandApdu(int cla, int ins, int p1, int p2, byte[] data, Integer le, boolean sensitive) {
        requireByte("CLA", cla);
        requireByte("INS", ins);
        requireByte("P1", p1);
        requireByte("P2", p2);
        if (data.length > MAX_SHORT_DATA) {
            throw new IllegalArgumentException("Short APDU data must be at most 255 bytes, got " + data.length);
        }
        if (le != null && (le < 1 || le > MAX_SHORT_LE)) {
            throw new IllegalArgumentException("Le must be 1..256, got " + le);
        }
        this.cla = cla;
        this.ins = ins;
        this.p1 = p1;
        this.p2 = p2;
        this.data = data.clone();
        this.le = le;
        this.sensitive = sensitive;
    }

    /** Case 1 / case 2: no command data, optional expected length. */
    public static CommandApdu of(int cla, int ins, int p1, int p2, Integer le) {
        return new CommandApdu(cla, ins, p1, p2, new byte[0], le, false);
    }

    /** Case 3 / case 4 with non-secret data. */
    public static CommandApdu withData(int cla, int ins, int p1, int p2, byte[] data, Integer le) {
        return new CommandApdu(cla, ins, p1, p2, data, le, false);
    }

    /** Case 3 / case 4 whose data contains PIN/PUK or personal data. */
    public static CommandApdu withSensitiveData(int cla, int ins, int p1, int p2, byte[] data, Integer le) {
        return new CommandApdu(cla, ins, p1, p2, data, le, true);
    }

    /** Serialized bytes. Callers must not log the result of this method. */
    public byte[] toBytes() {
        ByteArrayOutputStream out = new ByteArrayOutputStream(5 + data.length + 1);
        out.write(cla);
        out.write(ins);
        out.write(p1);
        out.write(p2);
        if (data.length > 0) {
            out.write(data.length);
            out.writeBytes(data);
        }
        if (le != null) {
            out.write(le == MAX_SHORT_LE ? 0 : le);
        }
        return out.toByteArray();
    }

    /** Overwrites the internal copy of the data (best effort for secrets; the JVM may hold other copies). */
    public void wipe() {
        Arrays.fill(data, (byte) 0);
    }

    public int ins() {
        return ins;
    }

    public int dataLength() {
        return data.length;
    }

    public Integer le() {
        return le;
    }

    public boolean sensitive() {
        return sensitive;
    }

    @Override
    public String toString() {
        return String.format("CommandApdu[CLA=%02X INS=%02X P1=%02X P2=%02X Lc=%d Le=%s%s]",
                cla, ins, p1, p2, data.length, le == null ? "-" : String.valueOf(le), sensitive ? " sensitive" : "");
    }

    private static void requireByte(String name, int value) {
        if (value < 0 || value > 0xFF) {
            throw new IllegalArgumentException(name + " must be a byte value, got " + value);
        }
    }
}
