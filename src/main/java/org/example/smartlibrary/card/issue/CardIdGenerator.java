package org.example.smartlibrary.card.issue;

/** Source of new 8-byte CardIDs (16 upper-case hex chars). Uniqueness against MySQL is checked by the caller. */
public interface CardIdGenerator {

    String next();
}
