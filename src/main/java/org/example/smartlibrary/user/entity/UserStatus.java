package org.example.smartlibrary.user.entity;

/**
 * Status of the Android login account (not of the Java Card). Matches CHECK chk_users_status.
 * LOCKED: temporarily blocked by an administrator. DISABLED: account deactivated.
 * Only ACTIVE accounts can authenticate.
 */
public enum UserStatus {
    ACTIVE,
    LOCKED,
    DISABLED
}
