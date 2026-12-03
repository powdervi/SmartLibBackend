package org.example.smartlibrary.card.issue;

import org.example.smartlibrary.cardgateway.codec.BinaryFields;
import org.example.smartlibrary.cardgateway.codec.CardProfile;
import org.example.smartlibrary.exception.BusinessException;
import org.example.smartlibrary.exception.ErrorCode;
import org.example.smartlibrary.student.entity.Student;

import java.text.Normalizer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Builds the 100-byte chip profile (Contract 3.2) from MySQL student data, BEFORE anything is journaled or sent:
 * <ul>
 *   <li>studentId: ASCII, 1..12 bytes, else 422 (never silently altered: it identifies the student);</li>
 *   <li>fullName (48 B) / classDepartment (32 B): Unicode NFC, then cut at the last whole UTF-8 character that
 *       fits; a cut is reported in {@code truncatedFields}; U+0000 is rejected (it is the padding byte);</li>
 *   <li>birthDate null → BCD 00000000 (D-3, pending approval); expiryDate from the request.</li>
 * </ul>
 */
final class IssueProfiles {

    static final int FULL_NAME_BYTES = 48;
    static final int CLASS_BYTES = 32;
    private static final Pattern STUDENT_CODE = Pattern.compile("^[\\x21-\\x7E]{1,12}$");

    record Draft(CardProfile profile, List<String> truncatedFields) {
        @Override
        public String toString() {
            return "Draft[truncatedFields=" + truncatedFields + "]";
        }
    }

    private IssueProfiles() {
    }

    static Draft build(Student student, LocalDate expiresOn) {
        List<String> truncated = new ArrayList<>();
        String code = student.getStudentCode();
        if (code == null || !STUDENT_CODE.matcher(code).matches()) {
            throw notEncodable("studentCode must be 1-12 printable ASCII characters");
        }
        String fullName = fit("fullName", student.getFullName(), FULL_NAME_BYTES, truncated);
        if (fullName == null || fullName.isEmpty()) {
            throw notEncodable("fullName is empty");
        }
        String classDepartment = fit("classDepartment", student.getClassDepartment(), CLASS_BYTES, truncated);
        return new Draft(new CardProfile(code, fullName, student.getDateOfBirth(), classDepartment, expiresOn),
                List.copyOf(truncated));
    }

    private static String fit(String field, String value, int width, List<String> truncated) {
        if (value == null) {
            return null;
        }
        String normalized = Normalizer.normalize(value.strip(), Normalizer.Form.NFC);
        if (normalized.indexOf('\0') >= 0) {
            throw notEncodable(field + " contains a NUL character");
        }
        String fitted = BinaryFields.utf8Prefix(normalized, width);
        if (!fitted.equals(normalized)) {
            truncated.add(field);
        }
        return fitted;
    }

    private static BusinessException notEncodable(String reason) {
        return new BusinessException(ErrorCode.CARD_PROFILE_NOT_ENCODABLE,
                ErrorCode.CARD_PROFILE_NOT_ENCODABLE.getDefaultMessage() + ": " + reason);
    }
}
