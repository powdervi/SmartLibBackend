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
