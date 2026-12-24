package org.wyrdsekai.hermod.node;

import io.nayuki.qrcodegen.QrCode;

/** A QR code for a terminal and for the page. */
final class Qr {

    private Qr() {}

    /** In half blocks, dark on light, whatever the terminal's colours are. */
    static String text(String s) {
        var q = QrCode.encodeText(s, QrCode.Ecc.LOW);
        var out = new StringBuilder();
        for (int y = -2; y < q.size + 2; y += 2) {
            out.append("\u001b[30;107m");
            for (int x = -2; x < q.size + 2; x++) {
                boolean up = q.getModule(x, y);
                boolean down = q.getModule(x, y + 1);
                out.append(up && down ? '█' : up ? '▀' : down ? '▄' : ' ');
            }
            out.append("\u001b[0m\n");
        }
        return out.toString();
    }

    /** As the path of a drawing that is so many units wide: {@code "29 M4,4h1v1h-1z..."}. */
    static String svg(String s) {
        var q = QrCode.encodeText(s, QrCode.Ecc.MEDIUM);
        var out = new StringBuilder().append(q.size + 4).append(' ');
        for (int y = 0; y < q.size; y++) for (int x = 0; x < q.size; x++) if (q.getModule(x, y)) out.append('M').append(x + 2).append(',').append(y + 2).append("h1v1h-1z");
        return out.toString();
    }
}
