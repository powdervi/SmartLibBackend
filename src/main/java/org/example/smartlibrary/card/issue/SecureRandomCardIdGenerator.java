package org.example.smartlibrary.card.issue;

import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Random;

/**
 * 8 random bytes from {@link SecureRandom} (D-1, pending Project Lead approval). All-zero is never returned: it is
 * the CardID GET_STATUS reports for a BLANK card. 64 random bits make a collision negligible; the caller still
 * checks {@code uq_cards_card_uid}.
 */
@Component
public class SecureRandomCardIdGenerator implements CardIdGenerator {

    static final String BLANK_UID = "0000000000000000";
    private static final HexFormat HEX = HexFormat.of().withUpperCase();
    private final Random random;

    public SecureRandomCardIdGenerator() {
        this(new SecureRandom());
    }

    SecureRandomCardIdGenerator(Random random) {
        this.random = random;
    }

    @Override
    public String next() {
        byte[] id = new byte[8];
        String hex;
        do {
            random.nextBytes(id);
            hex = HEX.formatHex(id);
        } while (BLANK_UID.equals(hex));
        return hex;
    }
}
