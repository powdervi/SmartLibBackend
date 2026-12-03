package org.example.smartlibrary.cardgateway;

import org.example.smartlibrary.cardgateway.apdu.CardCommandException;
import org.example.smartlibrary.cardgateway.apdu.CardRejection;
import org.example.smartlibrary.cardgateway.apdu.ResponseApdu;
import org.example.smartlibrary.cardgateway.apdu.StatusWordMapper;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StatusWordMapperTest {

    @ParameterizedTest
    @CsvSource({
            "63C2, WRONG_SECRET", "63C0, WRONG_SECRET", "6983, AUTH_BLOCKED", "6982, PIN_REQUIRED",
            "6985, CONDITIONS_NOT_SATISFIED", "6901, CARD_EXPIRED", "6902, BORROW_LIMIT_REACHED",
            "6903, DEBT_OVER_THRESHOLD", "6904, OVERDUE_BOOK", "6905, COPY_ALREADY_BORROWED",
            "6906, BALANCE_LIMIT_EXCEEDED", "6A80, INVALID_DATA", "6A84, NOT_ENOUGH_MEMORY",
            "6A86, INVALID_P1P2", "6A88, DATA_NOT_FOUND", "6A82, APPLET_NOT_FOUND", "6700, WRONG_LENGTH",
            "6D00, INS_NOT_SUPPORTED", "6E00, CLA_NOT_SUPPORTED", "6F00, CARD_INTERNAL_ERROR", "6B00, UNRECOGNIZED"})
    void classifiesEveryContractStatusWord(String sw, CardRejection expected) {
        assertThat(StatusWordMapper.classify(Integer.parseInt(sw, 16))).isEqualTo(expected);
    }

    @Test
    void onlyExactly9000IsSuccess() {
        ResponseApdu ok = new ResponseApdu(new byte[]{1}, 0x9000);
        assertThat(StatusWordMapper.requireSuccess("X", ok)).isSameAs(ok);

        assertThatThrownBy(() -> StatusWordMapper.requireSuccess("VERIFY_PIN", new ResponseApdu(new byte[0], 0x63C1)))
                .isInstanceOf(CardCommandException.class)
                .satisfies(ex -> {
                    CardCommandException cce = (CardCommandException) ex;
                    assertThat(cce.getRejection()).isEqualTo(CardRejection.WRONG_SECRET);
                    assertThat(cce.remainingTries()).isEqualTo(1);
                });
        assertThatThrownBy(() -> StatusWordMapper.requireSuccess("X", new ResponseApdu(new byte[0], 0x9001)))
                .isInstanceOf(CardCommandException.class);
    }
}
