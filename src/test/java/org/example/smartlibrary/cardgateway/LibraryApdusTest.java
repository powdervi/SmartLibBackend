package org.example.smartlibrary.cardgateway;

import org.example.smartlibrary.cardgateway.apdu.CommandApdu;
import org.example.smartlibrary.cardgateway.apdu.ResponseApdu;
import org.example.smartlibrary.cardgateway.codec.CardProfile;
import org.example.smartlibrary.cardgateway.codec.CardSecret;
import org.example.smartlibrary.cardgateway.codec.ChipState;
import org.example.smartlibrary.cardgateway.codec.ChipStatus;
import org.example.smartlibrary.cardgateway.codec.IssuePolicy;
import org.example.smartlibrary.cardgateway.codec.LibraryApdus;
import org.example.smartlibrary.cardgateway.codec.MalformedCardResponseException;
import org.example.smartlibrary.cardgateway.codec.ProfileCodec;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Golden vectors from APDU Contract v1.0 §6 and layouts from §3. */
class LibraryApdusTest {

    private static final HexFormat HEX = HexFormat.of().withUpperCase();

    @Test
    void select_matchesContractVector() {
        assertThat(hex(LibraryApdus.selectApplet())).isEqualTo("00A4040006F04C49420001");
    }

    @Test
    void getStatus_matchesContractVector() {
        assertThat(hex(LibraryApdus.getStatus())).isEqualTo("800400000B");
    }

    @Test
    void verifyPin_matchesContractVector_andIsSensitive() {
        CommandApdu apdu = LibraryApdus.verifyPin(CardSecret.pin("1234".toCharArray()));
        assertThat(hex(apdu)).isEqualTo("802000000431323334");
        assertThat(apdu.sensitive()).isTrue();
        assertThat(apdu.toString()).doesNotContain("31323334").doesNotContain("1234");
    }

    @Test
    void changePin_matchesContractVector_andIsSensitive() {
        CommandApdu apdu = LibraryApdus.changePin(CardSecret.pin("1234".toCharArray()), CardSecret.pin("5678".toCharArray()));
        assertThat(hex(apdu)).isEqualTo("802400000A04313233340435363738");   // APDU Contract v1.0 vector
        assertThat(apdu.sensitive()).isTrue();
        assertThat(apdu.toString()).doesNotContain("31323334").doesNotContain("35363738");
        apdu.wipe();
        assertThat(hex(apdu)).isEqualTo("802400000A" + "00".repeat(10));
    }

    @Test
    void changePin_sixDigitPins_lcIs14() {
        CommandApdu apdu = LibraryApdus.changePin(CardSecret.pin("123456".toCharArray()), CardSecret.pin("654321".toCharArray()));
        assertThat(hex(apdu)).isEqualTo("802400000E" + "06313233343536" + "06363534333231");
    }

    @Test
    void unblock_matchesContractVector_andIsSensitive() {
        CommandApdu apdu = LibraryApdus.unblock(CardSecret.puk("87654321".toCharArray()), CardSecret.pin("5678".toCharArray()));
        assertThat(hex(apdu)).isEqualTo("802C00000D38373635343332310435363738");   // APDU Contract v1.0 vector
        assertThat(apdu.sensitive()).isTrue();
        assertThat(apdu.toString()).doesNotContain("3837363534333231");
    }

    @Test
    void setInfo_is84Bytes_andPhotoBlocksUseP1P2Index() {
        CommandApdu info = LibraryApdus.setInfo("A", java.time.LocalDate.of(2004, 5, 25), null);
        assertThat(hex(info)).startsWith("8031000054").hasSize(10 + 2 * 84);
        assertThat(hex(info).substring(10)).isEqualTo("41" + "00".repeat(47) + "20040525" + "00".repeat(32));
        assertThat(info.sensitive()).isTrue();
        assertThat(hex(LibraryApdus.getPhotoBlock(0))).isEqualTo("80320000F0");   // APDU Contract v1.0 vector
        assertThat(hex(LibraryApdus.getPhotoBlock(12))).isEqualTo("8032000CF0");
        assertThat(hex(LibraryApdus.setPhotoBlock(12, new byte[]{1, 2}))).isEqualTo("8033000C020102");
        assertThat(LibraryApdus.setPhotoBlock(0, new byte[]{1}).sensitive()).isTrue();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> LibraryApdus.getPhotoBlock(13))
                .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> LibraryApdus.setPhotoBlock(0, new byte[241]))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void getInfo_matchesContractVector() {
        assertThat(hex(LibraryApdus.getInfo())).isEqualTo("8030000064");
    }

    @Test
    void defaultPolicy_matchesSpecification() {
        assertThat(HEX.formatHex(IssuePolicy.DEFAULT.encode())).isEqualTo("050E07D00000C350");
    }

    @Test
    void issueCard_layoutFollowsContract31() {
        CardProfile profile = new CardProfile("B21DCCN001", "Nguyen Van An",
                LocalDate.of(2003, 4, 5), "D21CQAT01", LocalDate.of(2027, 12, 31));
        byte[] apdu = LibraryApdus.issueCard("0A1B2C3D4E5F6071", CardSecret.pin("1234".toCharArray()),
                CardSecret.puk("87654321".toCharArray()), IssuePolicy.DEFAULT, profile).toBytes();

        assertThat(HEX.formatHex(apdu, 0, 5)).isEqualTo("8001000083");
        byte[] data = Arrays.copyOfRange(apdu, 5, apdu.length);
        assertThat(data).hasSize(131);
        assertThat(HEX.formatHex(data, 0, 8)).isEqualTo("0A1B2C3D4E5F6071");
        assertThat(data[8]).isEqualTo((byte) 4);
        assertThat(HEX.formatHex(data, 9, 15)).isEqualTo("313233340000");     // PIN slot 00-padded
        assertThat(new String(data, 15, 8, StandardCharsets.US_ASCII)).isEqualTo("87654321");
        assertThat(HEX.formatHex(data, 23, 31)).isEqualTo("050E07D00000C350");
        assertThat(ProfileCodec.decode(Arrays.copyOfRange(data, 31, 131))).isEqualTo(profile);
    }

    @Test
    void profile_bcdDatesAndPadding() {
        byte[] encoded = ProfileCodec.encode(new CardProfile("AB12", "X", LocalDate.of(2003, 4, 5), null, LocalDate.of(2027, 12, 31)));

        assertThat(HEX.formatHex(encoded, 60, 64)).isEqualTo("20030405");
        assertThat(HEX.formatHex(encoded, 96, 100)).isEqualTo("20271231");
        assertThat(HEX.formatHex(encoded, 4, 12)).isEqualTo("0000000000000000");
        assertThat(ProfileCodec.decode(encoded).classDepartment()).isEmpty();
    }

    @Test
    void profile_truncatesUtf8ByBytesWithoutSplittingCharacters() {
        // "Ệ" is 3 bytes in UTF-8: 17 of them = 51 bytes > 48. Only 16 whole characters (48 bytes) fit.
        String name = "Ệ".repeat(17);
        byte[] encoded = ProfileCodec.encode(new CardProfile("AB12", name, null, null, null));

        assertThat(ProfileCodec.decode(encoded).fullName()).isEqualTo("Ệ".repeat(16));
    }

    @Test
    void profile_rejectsStudentCodeThatDoesNotFit() {
        assertThatThrownBy(() -> ProfileCodec.encode(new CardProfile("1234567890123", "X", null, null, null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void decodeStatus_parsesBlankCardVector() {
        ChipStatus status = LibraryApdus.decodeStatus(response("0003050000000000000000" + "9000"));

        assertThat(status).isEqualTo(new ChipStatus(ChipState.BLANK, 3, 5, "0000000000000000"));
    }

    @Test
    void decodeStatus_wrongLength_isMalformed() {
        assertThatThrownBy(() -> LibraryApdus.decodeStatus(response("000305" + "9000")))
                .isInstanceOf(MalformedCardResponseException.class);
    }

    @Test
    void secrets_validateFormatAndNeverPrint() {
        assertThatThrownBy(() -> CardSecret.pin("12a4".toCharArray())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CardSecret.pin("123".toCharArray())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CardSecret.pin("1234567".toCharArray())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CardSecret.puk("1234567".toCharArray())).isInstanceOf(IllegalArgumentException.class);
        assertThat(CardSecret.pin("1234".toCharArray()).toString()).doesNotContain("1234");
    }

    @Test
    void commandApdu_wipeClearsData() {
        CommandApdu apdu = LibraryApdus.verifyPin(CardSecret.pin("9876".toCharArray()));
        apdu.wipe();
        assertThat(hex(apdu)).isEqualTo("802000000400000000");
    }

    private static String hex(CommandApdu apdu) {
        return HEX.formatHex(apdu.toBytes());
    }

    private static ResponseApdu response(String hex) {
        return ResponseApdu.fromBytes(HEX.parseHex(hex));
    }
}
