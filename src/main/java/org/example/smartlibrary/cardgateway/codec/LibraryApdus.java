package org.example.smartlibrary.cardgateway.codec;

import org.example.smartlibrary.cardgateway.apdu.CommandApdu;
import org.example.smartlibrary.cardgateway.apdu.ResponseApdu;

import java.time.LocalDate;
import java.util.HexFormat;

/**
 * Encoder/decoder for the LibraryApplet commands that exist in the applet source today
 * (APDU Contract v1.0). Pure functions: no I/O, no Spring, no business rules.
 * Commands whose applet handler does not exist yet (RENEW_CARD, BORROW, RETURN, GET_BORROWED,
 * GET_HISTORY, TOPUP, PAY_FINE, GET_BALANCE) are deliberately absent.
 */
public final class LibraryApdus {

    /** Applet AID from TheThuVien.jcproj (Contract C-01). */
    public static final byte[] APPLET_AID = HexFormat.of().parseHex("F04C49420001");

    static final int CLA_ISO = 0x00;
    static final int CLA_LIB = 0x80;
    static final int INS_SELECT = 0xA4;
    static final int INS_ISSUE_CARD = 0x01;
    static final int INS_GET_STATUS = 0x04;
    static final int INS_VERIFY_PIN = 0x20;
    static final int INS_CHANGE_PIN = 0x24;
    static final int INS_UNBLOCK = 0x2C;
    static final int INS_SET_INFO = 0x31;
    static final int INS_GET_PHOTO = 0x32;
    static final int INS_SET_PHOTO = 0x33;
    static final int INS_GET_INFO = 0x30;

    static final int GET_STATUS_LENGTH = 11;
    static final int ISSUE_CARD_LENGTH = 131;
    /** SET_INFO data: fullName 48 + birthDate BCD 4 + classDepartment 32 (profile bytes 12..95). */
    public static final int SET_INFO_LENGTH = 84;
    /** Photo transfer block (P1P2 = block index 0..12). */
    public static final int PHOTO_BLOCK_LENGTH = 240;
    public static final int PHOTO_MAX_BLOCK_INDEX = 12;
    private static final int CARD_ID_LENGTH = 8;
    private static final int PIN_SLOT_LENGTH = 6;

    private LibraryApdus() {
    }

    /** {@code 00 A4 04 00 06 F0 4C 49 42 00 01}. */
    public static CommandApdu selectApplet() {
        return CommandApdu.withData(CLA_ISO, INS_SELECT, 0x04, 0x00, APPLET_AID, null);
    }

    /** {@code 80 04 00 00 0B}. */
    public static CommandApdu getStatus() {
        return CommandApdu.of(CLA_LIB, INS_GET_STATUS, 0x00, 0x00, GET_STATUS_LENGTH);
    }

    /** {@code 80 20 00 00 Lc PIN}. The returned command is sensitive; call {@link CommandApdu#wipe()} after sending. */
    public static CommandApdu verifyPin(CardSecret pin) {
        byte[] data = new byte[pin.length()];
        pin.copyTo(data, 0);
        try {
            return CommandApdu.withSensitiveData(CLA_LIB, INS_VERIFY_PIN, 0x00, 0x00, data, null);
        } finally {
            java.util.Arrays.fill(data, (byte) 0);
        }
    }

    /**
     * {@code 80 24 00 00 Lc [oldLen:1][oldPin:4..6][newLen:1][newPin:4..6]}, Lc = 10..14. Sensitive: carries both PINs;
     * call {@link CommandApdu#wipe()} after sending. The applet requires a verified PIN session (else 6982).
     */
    public static CommandApdu changePin(CardSecret oldPin, CardSecret newPin) {
        byte[] data = new byte[2 + oldPin.length() + newPin.length()];
        data[0] = (byte) oldPin.length();
        oldPin.copyTo(data, 1);
        data[1 + oldPin.length()] = (byte) newPin.length();
        newPin.copyTo(data, 2 + oldPin.length());
        try {
            return CommandApdu.withSensitiveData(CLA_LIB, INS_CHANGE_PIN, 0x00, 0x00, data, null);
        } finally {
            java.util.Arrays.fill(data, (byte) 0);
        }
    }

    /**
     * {@code 80 2C 00 00 Lc [PUK:8][newLen:1][newPin:4..6]}, Lc = 13..15. Sensitive (PUK + PIN); wipe after sending.
     * No PIN session needed; success ends the PIN session on the card.
     */
    public static CommandApdu unblock(CardSecret puk, CardSecret newPin) {
        byte[] data = new byte[puk.length() + 1 + newPin.length()];
        puk.copyTo(data, 0);
        data[puk.length()] = (byte) newPin.length();
        newPin.copyTo(data, puk.length() + 1);
        try {
            return CommandApdu.withSensitiveData(CLA_LIB, INS_UNBLOCK, 0x00, 0x00, data, null);
        } finally {
            java.util.Arrays.fill(data, (byte) 0);
        }
    }

    /**
     * {@code 80 31 00 00 54 [fullName:48 UTF-8][birthDate:4 BCD][classDepartment:32 UTF-8]}: replaces profile bytes 12..95;
     * studentCode, CardID and expiry are not part of the command. Personal data: sensitive.
     */
    public static CommandApdu setInfo(String fullName, LocalDate birthDate, String classDepartment) {
        byte[] data = new byte[SET_INFO_LENGTH];
        BinaryFields.putUtf8Truncated(data, 0, 48, fullName);
        BinaryFields.putBcdDate(data, 48, birthDate);
        BinaryFields.putUtf8Truncated(data, 52, 32, classDepartment);
        try {
            return CommandApdu.withSensitiveData(CLA_LIB, INS_SET_INFO, 0x00, 0x00, data, null);
        } finally {
            java.util.Arrays.fill(data, (byte) 0);
        }
    }

    /** {@code 80 33 P1 P2 Lc block}: P1P2 = block index (BE). Block 0 starts with the 2-byte image length. Sensitive. */
    public static CommandApdu setPhotoBlock(int index, byte[] block) {
        requirePhotoIndex(index);
        if (block.length < 1 || block.length > PHOTO_BLOCK_LENGTH) {
            throw new IllegalArgumentException("Photo block must be 1.." + PHOTO_BLOCK_LENGTH + " bytes");
        }
        return CommandApdu.withSensitiveData(CLA_LIB, INS_SET_PHOTO, (index >> 8) & 0xFF, index & 0xFF, block, null);
    }

    /** {@code 80 32 P1 P2 F0}: read up to 240 bytes of {@code [imageLength:2][jpeg]} at block {@code index}. */
    public static CommandApdu getPhotoBlock(int index) {
        requirePhotoIndex(index);
        return CommandApdu.of(CLA_LIB, INS_GET_PHOTO, (index >> 8) & 0xFF, index & 0xFF, PHOTO_BLOCK_LENGTH);
    }

    private static void requirePhotoIndex(int index) {
        if (index < 0 || index > PHOTO_MAX_BLOCK_INDEX) {
            throw new IllegalArgumentException("Photo block index must be 0.." + PHOTO_MAX_BLOCK_INDEX);
        }
    }

    /** {@code 80 30 00 00 64}: read the 100-byte profile (requires a verified PIN). */
    public static CommandApdu getInfo() {
        return CommandApdu.of(CLA_LIB, INS_GET_INFO, 0x00, 0x00, ProfileCodec.LENGTH);
    }

    /**
     * {@code 80 01 00 00 83 [cardId:8][pinLen:1][pinSlot:6 00-padded][puk:8][policy:8][profile:100]}.
     * Sensitive: contains PIN, PUK and personal data.
     */
    public static CommandApdu issueCard(String cardUidHex, CardSecret pin, CardSecret puk,
                                        IssuePolicy policy, CardProfile profile) {
        byte[] cardId = BinaryFields.fromHex(cardUidHex);
        if (cardId.length != CARD_ID_LENGTH) {
            throw new IllegalArgumentException("Card ID must be 8 bytes");
        }
        if (puk.length() != 8) {
            throw new IllegalArgumentException("PUK must be 8 digits");
        }
        byte[] data = new byte[ISSUE_CARD_LENGTH];
        try {
            System.arraycopy(cardId, 0, data, 0, CARD_ID_LENGTH);
            data[8] = (byte) pin.length();
            pin.copyTo(data, 9);                       // remaining bytes of the 6-byte slot stay 00
            puk.copyTo(data, 9 + PIN_SLOT_LENGTH);     // offset 15
            System.arraycopy(policy.encode(), 0, data, 23, 8);
            System.arraycopy(ProfileCodec.encode(profile), 0, data, 31, ProfileCodec.LENGTH);
            return CommandApdu.withSensitiveData(CLA_LIB, INS_ISSUE_CARD, 0x00, 0x00, data, null);
        } finally {
            java.util.Arrays.fill(data, (byte) 0);
        }
    }

    /** Parses GET_STATUS data: {@code state:1 | pinTries:1 | pukTries:1 | cardId:8}. */
    public static ChipStatus decodeStatus(ResponseApdu response) {
        byte[] data = response.data();
        if (data.length != GET_STATUS_LENGTH) {
            throw new MalformedCardResponseException("GET_STATUS", GET_STATUS_LENGTH, data.length);
        }
        byte[] cardId = java.util.Arrays.copyOfRange(data, 3, 11);
        return new ChipStatus(ChipState.fromCode(data[0] & 0xFF), data[1] & 0xFF, data[2] & 0xFF,
                BinaryFields.toHex(cardId));
    }

    public static CardProfile decodeProfile(ResponseApdu response) {
        byte[] data = response.data();
        if (data.length != ProfileCodec.LENGTH) {
            throw new MalformedCardResponseException("GET_INFO", ProfileCodec.LENGTH, data.length);
        }
        try {
            return ProfileCodec.decode(data);
        } catch (IllegalArgumentException | java.time.DateTimeException ex) {
            // invalid BCD digit or impossible date; the message names the offset, never the bytes
            throw new MalformedCardResponseException("GET_INFO", ex.getClass().getSimpleName());
        }
    }
}
