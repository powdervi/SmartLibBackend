package org.example.smartlibrary.card.issue;

import org.springframework.stereotype.Component;

import java.security.SecureRandom;

/** 8 ASCII digits, each uniform from {@link SecureRandom} (D-2: the backend generates the PUK). Caller wipes it. */
@Component
public class PukGenerator {

    private final SecureRandom random = new SecureRandom();

    public char[] next() {
        char[] puk = new char[8];
        for (int i = 0; i < puk.length; i++) {
            puk[i] = (char) ('0' + random.nextInt(10));
        }
        return puk;
    }
}
