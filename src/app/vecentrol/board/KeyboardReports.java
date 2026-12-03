package app.vecentrol.board;

import java.util.ArrayList;
import java.util.List;

final class KeyboardReports {
    static final int ENTER = 0x28;
    static final int BACKSPACE = 0x2A;
    static final int TAB = 0x2B;
    static final byte[] RELEASED = new byte[8];

    // Standard 8-byte boot keyboard report, with an LED output report and no report ID.
    static final byte[] DESCRIPTOR = {
        0x05, 0x01, 0x09, 0x06, (byte) 0xA1, 0x01,
        0x05, 0x07, 0x19, (byte) 0xE0, 0x29, (byte) 0xE7,
        0x15, 0x00, 0x25, 0x01, 0x75, 0x01, (byte) 0x95, 0x08, (byte) 0x81, 0x02,
        (byte) 0x95, 0x01, 0x75, 0x08, (byte) 0x81, 0x01,
        (byte) 0x95, 0x05, 0x75, 0x01, 0x05, 0x08, 0x19, 0x01, 0x29, 0x05, (byte) 0x91, 0x02,
        (byte) 0x95, 0x01, 0x75, 0x03, (byte) 0x91, 0x01,
        (byte) 0x95, 0x06, 0x75, 0x08, 0x15, 0x00, 0x25, 0x65, 0x05, 0x07,
        0x19, 0x00, 0x29, 0x65, (byte) 0x81, 0x00, (byte) 0xC0
    };

    private static final String UNSHIFTED = "-=[]\\;'`,./";
    private static final String SHIFTED = "_+{}|:\"~<>?";
    private static final int[] PUNCTUATION = {45, 46, 47, 48, 49, 51, 52, 53, 54, 55, 56};

    private KeyboardReports() {}

    static byte[] press(int usage, boolean shift) {
        return new byte[] {(byte) (shift ? 2 : 0), 0, (byte) usage, 0, 0, 0, 0, 0};
    }

    static List<byte[]> encode(String text) {
        List<byte[]> reports = new ArrayList<>();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            byte[] report = character(c);
            if (report == null) return null;
            reports.add(report);
        }
        return reports;
    }

    private static byte[] character(char c) {
        if (c >= 'a' && c <= 'z') return press(4 + c - 'a', false);
        if (c >= 'A' && c <= 'Z') return press(4 + c - 'A', true);
        if (c >= '1' && c <= '9') return press(30 + c - '1', false);
        if (c == '0') return press(39, false);
        if (c == ' ') return press(44, false);
        if (c == '\n') return press(ENTER, false);
        if (c == '\t') return press(TAB, false);
        int digit = "!@#$%^&*()".indexOf(c);
        if (digit >= 0) return press(30 + digit, true);
        int punctuation = UNSHIFTED.indexOf(c);
        if (punctuation >= 0) return press(PUNCTUATION[punctuation], false);
        punctuation = SHIFTED.indexOf(c);
        return punctuation >= 0 ? press(PUNCTUATION[punctuation], true) : null;
    }
}
