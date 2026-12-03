package org.example.smartlibrary.card.issue;

import org.example.smartlibrary.cardgateway.codec.CardProfile;
import org.example.smartlibrary.cardgateway.codec.ProfileCodec;
import org.example.smartlibrary.common.api.FieldViolation;
import org.example.smartlibrary.exception.BusinessException;
import org.example.smartlibrary.exception.ErrorCode;
import org.example.smartlibrary.student.entity.Student;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** M2-D4 (valid DOB required) and M2-D5 (422 instead of truncation, NFC kept). */
class IssueProfilesTest {

    private static final LocalDate EXPIRY = LocalDate.of(2030, 12, 31);
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 3);
    private static final LocalDate DOB = LocalDate.of(2005, 1, 2);

    @Test
    void shortVietnameseFields_areKeptWhole_andRoundTripThrough100Bytes() {
        CardProfile profile = IssueProfiles.build(
                Student.create("SV0001", "Nguyễn Văn An", DOB, "CNTT K65", null), EXPIRY, TODAY);

        byte[] bytes = ProfileCodec.encode(profile);
        assertThat(bytes).hasSize(100);
        assertThat(ProfileCodec.decode(bytes)).isEqualTo(profile);
        assertThat(profile.birthDate()).isEqualTo(DOB);
    }

    @Test
    void nfdInput_isNormalisedToNfc_whichAlsoSavesBytes() {
        String nfd = Normalizer.normalize("Đặng Thị Thuỷ", Normalizer.Form.NFD);
        CardProfile profile = IssueProfiles.build(Student.create("SV0002", nfd, DOB, null, null), EXPIRY, TODAY);

        assertThat(profile.fullName()).isEqualTo(Normalizer.normalize(nfd, Normalizer.Form.NFC));
        assertThat(profile.fullName().getBytes(StandardCharsets.UTF_8).length)
                .isLessThan(nfd.getBytes(StandardCharsets.UTF_8).length);
    }

    @Test
    void exactly48And32Bytes_areAccepted() {
        String name48 = "a".repeat(45) + "ễ";      // 45 + 3 = 48 bytes
        String dept32 = "b".repeat(29) + "ộ";      // 29 + 3 = 32 bytes
        CardProfile profile = IssueProfiles.build(Student.create("SV0003", name48, DOB, dept32, null), EXPIRY, TODAY);

        assertThat(profile.fullName()).isEqualTo(name48);
        assertThat(profile.classDepartment()).isEqualTo(dept32);
    }

    @Test
    void tooLongFields_are422_withEveryFieldListed_andNothingIsTruncated() {
        String name = "Nguyễn Thị Phương Thảo Hoàng Ngọc Diễm Quỳnh Trang";   // > 48 UTF-8 bytes
        String dept = "Khoa Công nghệ Thông tin và Truyền thông";            // > 32 UTF-8 bytes

        assertThatThrownBy(() -> IssueProfiles.build(Student.create("SV0003", name, DOB, dept, null), EXPIRY, TODAY))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.CARD_PROFILE_NOT_ENCODABLE);
                    assertThat(ex.getFieldErrors()).extracting(FieldViolation::field)
                            .containsExactly("fullName", "classDepartment");
                    assertThat(ex.getFieldErrors().get(0).message()).contains("48").contains("NFC");
                    assertThat(ex.getFieldErrors().get(1).message()).contains("32");
                });
    }

    @Test
    void missingOrImplausibleBirthDate_is422_soTheChipNeverGetsZeros() {
        assertField(Student.create("SV0004", "A", null, null, null), "dateOfBirth");
        assertField(Student.create("SV0004", "A", LocalDate.of(1899, 12, 31), null, null), "dateOfBirth");
        assertField(Student.create("SV0004", "A", TODAY.plusDays(1), null, null), "dateOfBirth");
        assertThat(IssueProfiles.build(Student.create("SV0004", "A", LocalDate.of(1900, 1, 1), null, null),
                EXPIRY, TODAY).birthDate()).isEqualTo(LocalDate.of(1900, 1, 1));
    }

    @Test
    void nonAsciiOrTooLongStudentCode_andNulOrBlankText_areNotEncodable() {
        assertField(Student.create("SVĐ001", "A", DOB, null, null), "studentCode");
        assertField(Student.create("SV00000000001", "A", DOB, null, null), "studentCode");
        assertField(Student.create("SV0005", "A\0B", DOB, null, null), "fullName");
        assertField(Student.create("SV0006", "   ", DOB, null, null), "fullName");
    }

    private static void assertField(Student s, String field) {
        assertThatThrownBy(() -> IssueProfiles.build(s, EXPIRY, TODAY))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.CARD_PROFILE_NOT_ENCODABLE);
                    assertThat(ex.getFieldErrors()).extracting(FieldViolation::field).contains(field);
                });
    }
}
