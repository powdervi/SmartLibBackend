package org.example.smartlibrary.card.entity;

/**
 * Backend view of the issuance workflow. Matches CHECK chk_cards_issuance.
 * ISSUED may only be set after the ISSUE_CARD APDU returned a valid response; UNKNOWN when the
 * outcome could not be determined (e.g. connection lost after sending).
 */
public enum CardIssuanceStatus {
    PENDING,
    ISSUED,
    FAILED,
    UNKNOWN
}
