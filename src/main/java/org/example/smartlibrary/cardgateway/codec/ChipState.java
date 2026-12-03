package org.example.smartlibrary.cardgateway.codec;

/** Applet life-cycle state byte of GET_STATUS (Contract 3.6); same values as cards.applet_state. */
public enum ChipState {
    BLANK(0x00),
    ACTIVE(0x01),
    PIN_BLOCKED(0x02),
    DESTROYED(0x03);

    private final int code;

    ChipState(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }

    public static ChipState fromCode(int code) {
        for (ChipState state : values()) {
            if (state.code == code) {
                return state;
            }
        }
        throw new IllegalArgumentException("Unknown chip state " + code);
    }
}
