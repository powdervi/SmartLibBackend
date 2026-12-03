package org.example.smartlibrary.cardgateway.service;

import lombok.RequiredArgsConstructor;
import org.example.smartlibrary.cardgateway.apdu.StatusWordMapper;
import org.example.smartlibrary.cardgateway.codec.ChipStatus;
import org.example.smartlibrary.cardgateway.codec.LibraryApdus;
import org.example.smartlibrary.cardgateway.transport.ApduSession;
import org.springframework.stereotype.Component;

/**
 * Applet-level operations on an open {@link ApduSession}: encodes commands, enforces "only 9000 is
 * success" and decodes responses, so business services never see raw APDUs or status words.
 * Must never be called inside a database transaction: card I/O can take seconds and cannot be rolled
 * back by MySQL.
 *
 * <p>Only read-only commands are exposed so far. Write commands (ISSUE_CARD, ...) will be added
 * together with the operation journal (see CARD_GATEWAY_INTEGRATION_PLAN.md).
 */
@Component
@RequiredArgsConstructor
public class CardGateway {

    /** SELECT the library applet (AID F04C49420001). */
    public void selectApplet(ApduSession session) {
        StatusWordMapper.requireSuccess("SELECT", session.transmit(LibraryApdus.selectApplet()));
    }

    /** GET_STATUS (INS 04): allowed before PIN; read-only, so safe to repeat. */
    public ChipStatus readStatus(ApduSession session) {
        return LibraryApdus.decodeStatus(
                StatusWordMapper.requireSuccess("GET_STATUS", session.transmit(LibraryApdus.getStatus())));
    }
}
