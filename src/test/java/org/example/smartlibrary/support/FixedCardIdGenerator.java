package org.example.smartlibrary.support;

import org.example.smartlibrary.card.issue.CardIdGenerator;

import java.util.ArrayDeque;
import java.util.Deque;

/** TEST DOUBLE: returns queued CardIDs so a fake card can answer GET_STATUS with the id the backend generated. */
public class FixedCardIdGenerator implements CardIdGenerator {

    private final Deque<String> next = new ArrayDeque<>();

    public FixedCardIdGenerator willReturn(String... uids) {
        next.addAll(java.util.List.of(uids));
        return this;
    }

    public void reset() {
        next.clear();
    }

    @Override
    public String next() {
        if (next.isEmpty()) {
            throw new AssertionError("No CardID queued for this test");
        }
        return next.poll();
    }
}
