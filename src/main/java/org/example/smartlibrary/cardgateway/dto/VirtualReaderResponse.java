package org.example.smartlibrary.cardgateway.dto;

/** A PC/SC reader as reported by the OS right now; {@code configured} = the one sessions are opened on. */
public record VirtualReaderResponse(String name, boolean cardPresent, boolean configured) {
}
