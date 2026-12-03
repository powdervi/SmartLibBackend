package org.example.smartlibrary.card.issue;

import org.example.smartlibrary.cardgateway.codec.BinaryFields;
import org.example.smartlibrary.cardgateway.codec.ProfileCodec;
import org.example.smartlibrary.exception.BusinessException;
import org.example.smartlibrary.exception.ErrorCode;
import org.example.smartlibrary.student.entity.Student;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IssueProfilesTest {

    private static final LocalDate EXPIRY = LocalDate.of(2030, 12, 31);

    @Test
    void shortVietnameseFields_areKeptWhole_andRoundTripThrough100Bytes() {
        Student s = Student.create("SV0001", "Nguyễn Văn An", LocalDate.of(2005, 1, 2), "CNTT K65", null);
        IssueProfiles.Draft draft = IssueProfiles.build(s, EXPIRY);

        assertThat(draft.truncatedFields()).isEmpty();
        byte[] bytes = ProfileCodec.encode(draft.profile());
        assertThat(bytes).hasSize(100);
        assertThat(ProfileCodec.decode(bytes)).isEqualTo(draft.profile());
    }

    @Test
    void nfdInput_isNormalisedToNfc_whichAlsoSavesBytes() {
        String nfd = Normalizer.normalize("Đặng Thị Thuỷ", Normalizer.Form.NFD);
        IssueProfiles.Draft draft = IssueProfiles.build(Student.create("SV0002", nfd, null, null, null), EXPIRY);

        assertThat(draft.profile().fullName()).isEqualTo(Normalizer.normalize(nfd, Normalizer.Form.NFC));
        assertThat(draft.profile().fullName().getBytes(StandardCharsets.UTF_8).length)
                .isLessThan(nfd.getBytes(StandardCharsets.UTF_8).length);
    }

    @Test
    void longFields_areCutOnACharacterBoundary_andReported() {
        String name = "Nguyễn Thị Phương Thảo Hoàng Ngọc Diễm Quỳnh Trang";   // > 48 UTF-8 bytes
        String dept = "Khoa Công nghệ Thông tin và Truyền thông";            // > 32 UTF-8 bytes
        IssueProfiles.Draft draft = IssueProfiles.build(Student.create("SV0003", name, null, dept, null), EXPIRY);

        assertThat(draft.truncatedFields()).containsExactly("fullName", "classDepartment");
        assertThat(name).startsWith(draft.profile().fullName());
        assertThat(draft.profile().fullName().getBytes(StandardCharsets.UTF_8).length).isBetween(46, 48);
        assertThat(draft.profile().classDepartment().getBytes(StandardCharsets.UTF_8).length).isBetween(30, 32);
        // what the codec writes is exactly the reported prefix
        byte[] bytes = ProfileCodec.encode(draft.profile());
        assertThat(ProfileCodec.decode(bytes).fullName()).isEqualTo(draft.profile().fullName());
    }

    @Test
    void utf8Prefix_neverSplitsAMultiByteCharacter() {
        assertThat(BinaryFields.utf8Prefix("aễ", 3)).isEqualTo("a");      // ễ is 3 bytes
        assertThat(BinaryFields.utf8Prefix("aễ", 4)).isEqualTo("aễ");
        assertThat(BinaryFields.utf8Prefix("a😀", 4)).isEqualTo("a"); // emoji is 4 bytes
        assertThat(BinaryFields.utf8Prefix("", 4)).isEmpty();
    }

    @Test
    void missingBirthDate_isEncodedAsZeros_andDecodedAsNull() {
        IssueProfiles.Draft draft = IssueProfiles.build(Student.create("SV0004", "A", null, null, null), EXPIRY);
        byte[] bytes = ProfileCodec.encode(draft.profile());

        assertThat(java.util.Arrays.copyOfRange(bytes, 60, 64)).containsOnly(0);
        assertThat(ProfileCodec.decode(bytes).birthDate()).isNull();
        assertThat(ProfileCodec.decode(bytes).classDepartment()).isEmpty();
    }

    @Test
    void nonAsciiOrTooLongStudentCode_andNulInText_areNotEncodable() {
        assertNotEncodable(Student.create("SVĐ001", "A", null, null, null));
        assertNotEncodable(Student.create("SV00000000001", "A", null, null, null));
        assertNotEncodable(Student.create("SV0005", "A\0B", null, null, null));
        assertNotEncodable(Student.create("SV0006", "   ", null, null, null));
    }

    private static void assertNotEncodable(Student s) {
        assertThatThrownBy(() -> IssueProfiles.build(s, EXPIRY))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.CARD_PROFILE_NOT_ENCODABLE);
    }
}
