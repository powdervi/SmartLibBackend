package org.example.smartlibrary.card.entity;

/**
 * Administrative status decided by the library (not read from the chip). Matches CHECK chk_cards_management.
 */
public enum CardManagementStatus {
    ACTIVE,
    REVOKED,
    REPLACED
}
