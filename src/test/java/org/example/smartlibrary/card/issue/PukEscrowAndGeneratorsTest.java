package org.example.smartlibrary.card.issue;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class PukEscrowAndGeneratorsTest {

    private Instant now = Instant.parse("2026-12-03T10:00:00Z");
    private final Clock clock = new Clock() {
        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    };

    @Test
    void puk_isRedeliveredOnlyToTheIssuingAdmin_insideTheWindow_andWipedAfter() {
        PukEscrow escrow = new PukEscrow(new CardIssueProperties(Duration.ofMinutes(10), 10), clock);
        char[] puk = "12345678".toCharArray();
        escrow.hold(7, 3, puk);
        puk[0] = 'X';   // the escrow keeps its own copy

        assertThat(escrow.peek(7, 3)).contains("12345678");
        assertThat(escrow.peek(7, 4)).isEmpty();
        now = now.plus(Duration.ofMinutes(10));
        assertThat(escrow.peek(7, 3)).isEmpty();
        assertThat(escrow.size()).isZero();
    }

    @Test
    void purgeAndDiscard_removeEntries_andZeroWindowMeansShowOnce() {
        PukEscrow escrow = new PukEscrow(new CardIssueProperties(Duration.ofMinutes(1), 10), clock);
        escrow.hold(1, 3, "11111111".toCharArray());
        escrow.hold(2, 3, "22222222".toCharArray());
        escrow.discard(1);
        now = now.plus(Duration.ofMinutes(2));
        escrow.purgeExpired();
        assertThat(escrow.size()).isZero();

        PukEscrow disabled = new PukEscrow(new CardIssueProperties(Duration.ZERO, 10), clock);
        disabled.hold(1, 3, "11111111".toCharArray());
        assertThat(disabled.peek(1, 3)).isEmpty();
    }

    @Test
    void cardId_is16UpperHex_andNeverTheBlankId() {
        // a Random whose first draw is all zeros
        Random zerosFirst = new Random(1) {
            private boolean first = true;

            @Override
            public void nextBytes(byte[] bytes) {
                if (first) {
                    first = false;
                    java.util.Arrays.fill(bytes, (byte) 0);
                } else {
                    super.nextBytes(bytes);
                }
            }
        };
        String id = new SecureRandomCardIdGenerator(zerosFirst).next();
        assertThat(id).matches("^[0-9A-F]{16}$").isNotEqualTo(SecureRandomCardIdGenerator.BLANK_UID);

        Set<String> ids = new HashSet<>();
        SecureRandomCardIdGenerator real = new SecureRandomCardIdGenerator();
        for (int i = 0; i < 1000; i++) {
            ids.add(real.next());
        }
        assertThat(ids).hasSize(1000).allMatch(s -> s.matches("^[0-9A-F]{16}$"));
    }

    @Test
    void puk_isEightAsciiDigits() {
        PukGenerator generator = new PukGenerator();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 200; i++) {
            String puk = new String(generator.next());
            assertThat(puk).matches("^[0-9]{8}$");
            seen.add(puk);
        }
        assertThat(seen.size()).isGreaterThan(190);
    }
}
