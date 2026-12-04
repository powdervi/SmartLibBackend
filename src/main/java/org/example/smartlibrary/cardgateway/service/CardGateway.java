package org.example.smartlibrary.cardgateway.service;

import lombok.RequiredArgsConstructor;
import org.example.smartlibrary.cardgateway.apdu.CommandApdu;
import org.example.smartlibrary.cardgateway.apdu.StatusWordMapper;
import org.example.smartlibrary.cardgateway.codec.CardProfile;
import org.example.smartlibrary.cardgateway.codec.CardSecret;
import org.example.smartlibrary.cardgateway.codec.ChipStatus;
import org.example.smartlibrary.cardgateway.codec.IssuePolicy;
import org.example.smartlibrary.cardgateway.codec.LibraryApdus;
import org.example.smartlibrary.cardgateway.transport.ApduSession;
import org.springframework.stereotype.Component;

/**
 * Applet-level operations on an open {@link ApduSession}: encodes commands, enforces "only 9000 is
 * success" and decodes responses, so business services never see raw APDUs or status words.
 * Must never be called inside a database transaction: card I/O can take seconds and cannot be rolled
 * back by MySQL. None of these methods SELECTs the applet: SELECT happens once, when the card session is
 * opened, because a re-SELECT ends the applet's PIN session.
 */
@Component
@RequiredArgsConstructor
public class CardGateway {

    /** SELECT the library applet (AID F04C49420001). */
    public void selectApplet(ApduSession session) {
        StatusWordMapper.requireSuccess("SELECT", session.transmit(LibraryApdus.selectApplet()));
    }

    /** GET_STATUS (INS 04): allowed before PIN, does not end the PIN session; read-only, so safe to repeat. */
    public ChipStatus readStatus(ApduSession session) {
        return LibraryApdus.decodeStatus(
                StatusWordMapper.requireSuccess("GET_STATUS", session.transmit(LibraryApdus.getStatus())));
    }

    /**
     * VERIFY_PIN (INS 20). Throws {@link org.example.smartlibrary.cardgateway.apdu.CardCommandException} for
     * 63Cx (wrong PIN, x tries left), 6983 (blocked), 6700/6A80 (format). Never retried: each try counts.
     */
    public void verifyPin(ApduSession session, CardSecret pin) {
        CommandApdu command = LibraryApdus.verifyPin(pin);
        try {
            StatusWordMapper.requireSuccess("VERIFY_PIN", session.transmit(command));
        } finally {
            command.wipe();
        }
    }

    /**
     * CHANGE_PIN (INS 24). Returns the status word instead of throwing, so the caller can tell a refusal (PIN unchanged:
     * the applet changes it in one transaction) from a lost response. A
     * {@link org.example.smartlibrary.cardgateway.transport.CardTransportException} means no status word: with
     * {@code POSSIBLY_DELIVERED} the PIN may already be the new one. Never resent and never probed with VERIFY_PIN.
     */
    public int changePin(ApduSession session, CardSecret oldPin, CardSecret newPin) {
        CommandApdu command = LibraryApdus.changePin(oldPin, newPin);
        try {
            return session.transmit(command).sw();
        } finally {
            command.wipe();
        }
    }

    /**
     * UNBLOCK (INS 2C): PUK + new PIN. Returns the status word (63Cx wrong PUK, 6983 PUK exhausted / destroyed, 6A80/6700
     * format) so the caller can journal it. A transport exception means no status word. Never resent.
     */
    public int unblock(ApduSession session, CardSecret puk, CardSecret newPin) {
        CommandApdu command = LibraryApdus.unblock(puk, newPin);
        try {
            return session.transmit(command).sw();
        } finally {
            command.wipe();
        }
    }

    /** SET_INFO (INS 31), 84 bytes. Returns the status word; needs a verified PIN (else 6982). Never resent. */
    public int setInfo(ApduSession session, String fullName, java.time.LocalDate birthDate, String classDepartment) {
        CommandApdu command = LibraryApdus.setInfo(fullName, birthDate, classDepartment);
        try {
            return session.transmit(command).sw();
        } finally {
            command.wipe();
        }
    }

    /** SET_PHOTO (INS 33) for one block. Returns the status word. Blocks must be sent 0, 1, 2, ... in one upload. */
    public int setPhotoBlock(ApduSession session, int index, byte[] block) {
        CommandApdu command = LibraryApdus.setPhotoBlock(index, block);
        try {
            return session.transmit(command).sw();
        } finally {
            command.wipe();
        }
    }

    /**
     * GET_PHOTO (INS 32) for one block: up to 240 bytes of {@code [imageLength:2][jpeg]}. Throws
     * {@link org.example.smartlibrary.cardgateway.apdu.CardCommandException} on non-9000 (6A88 = no photo, 6982 = PIN).
     */
    public byte[] readPhotoBlock(ApduSession session, int index) {
        return StatusWordMapper.requireSuccess("GET_PHOTO", session.transmit(LibraryApdus.getPhotoBlock(index))).data();
    }

    /** GET_INFO (INS 30): the 100-byte profile; the card answers 6982 unless the PIN was verified on this session. */
    public CardProfile readProfile(ApduSession session) {
        return LibraryApdus.decodeProfile(
                StatusWordMapper.requireSuccess("GET_INFO", session.transmit(LibraryApdus.getInfo())));
    }

    /**
     * ISSUE_CARD (INS 01), 131 bytes. Returns the status word instead of throwing on non-9000, because the caller
     * must journal every outcome. A {@link org.example.smartlibrary.cardgateway.transport.CardTransportException}
     * means no status word: its {@code delivery} decides FAILED (NOT_SENT) versus UNKNOWN.
     * Never call this twice for the same operation.
     */
    public int issueCard(ApduSession session, String cardUidHex, CardSecret pin, CardSecret puk,
                         IssuePolicy policy, CardProfile profile) {
        CommandApdu command = LibraryApdus.issueCard(cardUidHex, pin, puk, policy, profile);
        try {
            return session.transmit(command).sw();
        } finally {
            command.wipe();
        }
    }
}
