package org.example.smartlibrary.cardgateway.codec;

import java.nio.charset.StandardCharsets;

/**
 * 100-byte profile layout (Contract 3.2):
 * {@code studentId:12 ASCII | fullName:48 UTF-8 | birthDate:4 BCD | classDepartment:32 UTF-8 | expiryDate:4 BCD},
 * every text field 00-padded.
 */
public final class ProfileCodec {

    public static final int LENGTH = 100;
    private static final int STUDENT_ID = 0;
    private static final int FULL_NAME = 12;
    private static final int BIRTH_DATE = 60;
    private static final int CLASS_DEPARTMENT = 64;
    private static final int EXPIRY_DATE = 96;

    private ProfileCodec() {
    }

    public static byte[] encode(CardProfile profile) {
        byte[] out = new byte[LENGTH];
        BinaryFields.putAsciiPadded(out, STUDENT_ID, 12, profile.studentCode());
        BinaryFields.putUtf8Truncated(out, FULL_NAME, 48, profile.fullName());
        BinaryFields.putBcdDate(out, BIRTH_DATE, profile.birthDate());
        BinaryFields.putUtf8Truncated(out, CLASS_DEPARTMENT, 32, profile.classDepartment());
        BinaryFields.putBcdDate(out, EXPIRY_DATE, profile.expiryDate());
        return out;
    }

    public static CardProfile decode(byte[] data) {
        if (data.length != LENGTH) {
            throw new IllegalArgumentException("Profile must be " + LENGTH + " bytes, got " + data.length);
        }
        return new CardProfile(
                BinaryFields.getPaddedText(data, STUDENT_ID, 12, StandardCharsets.US_ASCII),
                BinaryFields.getPaddedText(data, FULL_NAME, 48, StandardCharsets.UTF_8),
                BinaryFields.getBcdDate(data, BIRTH_DATE),
                BinaryFields.getPaddedText(data, CLASS_DEPARTMENT, 32, StandardCharsets.UTF_8),
                BinaryFields.getBcdDate(data, EXPIRY_DATE));
    }
}
