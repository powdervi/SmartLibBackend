package org.example.smartlibrary.card.entity;

/**
 * Lifecycle of one APDU-backed operation. Matches CHECK chk_operations_status.
 * UNKNOWN = the command may or may not have been applied on the card; it must be reconciled, never blindly retried.
 */
public enum CardOperationStatus {
    PREPARED,
    IN_FLIGHT,
    SUCCEEDED,
    FAILED,
    UNKNOWN,
    RECONCILED
}
