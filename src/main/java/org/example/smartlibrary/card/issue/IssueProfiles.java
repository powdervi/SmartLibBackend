package org.example.smartlibrary.card.issue;

import org.example.smartlibrary.cardgateway.codec.CardProfile;
import org.example.smartlibrary.common.api.FieldViolation;
import org.example.smartlibrary.exception.BusinessException;
import org.example.smartlibrary.exception.ErrorCode;
import org.example.smartlibrary.student.entity.Student;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Builds the 100-byte chip profile (APDU Contract 3.2) from MySQL student data BEFORE anything is journaled or sent.
 * Nothing is ever truncated or invented (Master Spec §7.4, M2-D4, M2-D5): every problem is a 422
 * {@code CARD_PROFILE_NOT_ENCODABLE} listing each field in {@code fieldErrors}.
 * <ul>
 *   <li>studentCode: printable ASCII, 1..12 bytes;</li>
 *   <li>fullName (required) ≤ 48 and classDepartment (optional) ≤ 32 UTF-8 bytes, measured after Unicode NFC, which is
 *       what is written; U+0000 is rejected (it is the padding byte);</li>
 *   <li>dateOfBirth: required, 1900-01-01 .. today, so the chip never gets {@code 00000000}.</li>
 * </ul>
 */
final class IssueProfiles {

    static final int FULL_NAME_BYTES = 48;
    static final int CLASS_BYTES = 32;
    static final LocalDate MIN_BIRTH_DATE = LocalDate.of(1900, 1, 1);
    private static final Pattern STUDENT_CODE = Pattern.compile("^[\\x21-\\x7E]{1,12}$");

    private IssueProfiles() {
    }

    static CardProfile build(Student student, LocalDate expiresOn, LocalDate today) {
        List<FieldViolation> errors = new ArrayList<>();
        String code = student.getStudentCode();
        if (code == null || !STUDENT_CODE.matcher(code).matches()) {
            errors.add(new FieldViolation("studentCode", "must be 1-12 printable ASCII characters"));
        }
        String fullName = text("fullName", student.getFullName(), FULL_NAME_BYTES, true, errors);
        String classDepartment = text("classDepartment", student.getClassDepartment(), CLASS_BYTES, false, errors);
        LocalDate birthDate = student.getDateOfBirth();
        if (birthDate == null) {
            errors.add(new FieldViolation("dateOfBirth", "is required to issue a card"));
        } else if (birthDate.isBefore(MIN_BIRTH_DATE) || birthDate.isAfter(today)) {
            errors.add(new FieldViolation("dateOfBirth", "must be between " + MIN_BIRTH_DATE + " and today"));
        }
        if (!errors.isEmpty()) {
            throw new BusinessException(ErrorCode.CARD_PROFILE_NOT_ENCODABLE,
                    ErrorCode.CARD_PROFILE_NOT_ENCODABLE.getDefaultMessage(), Map.of(), errors);
        }
        return new CardProfile(code, fullName, birthDate, classDepartment, expiresOn);
    }

    /** NFC-normalised, stripped value; violations are added to {@code errors} and null returned. */
    private static String text(String field, String value, int maxBytes, boolean required, List<FieldViolation> errors) {
        String normalized = value == null ? null : Normalizer.normalize(value.strip(), Normalizer.Form.NFC);
        if (normalized == null || normalized.isEmpty()) {
            if (required) {
                errors.add(new FieldViolation(field, "is required"));
            }
            return null;
        }
        if (normalized.indexOf('\0') >= 0) {
            errors.add(new FieldViolation(field, "must not contain the NUL character"));
            return null;
        }
        int bytes = normalized.getBytes(StandardCharsets.UTF_8).length;
        if (bytes > maxBytes) {
            errors.add(new FieldViolation(field, "must be at most " + maxBytes + " UTF-8 bytes (Unicode NFC), got "
                    + bytes));
            return null;
        }
        return normalized;
    }
}
