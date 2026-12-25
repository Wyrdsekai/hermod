package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code hermod lend tv camera --as eye --whose Kim}, where tv is a Mac: it says which camera is meant, which account of that Mac is
 * taken for Kim's, when it is lent and what macOS will ask, before it asks; it never guesses a phone that is near; and it says at the
 * end whether macOS allows it, or how that is done later.
 */
class AMacIsSetUpToLendSomebodysCameraOnlyAfterItWasAskedTest {

    private static final String KIM = "0a1b2c3d" + "5".repeat(56), SHARE = "sudo -n /opt/hermod/bin/hermod share-device";
    private static final String BUILT_IN = "camera=built-in-012345 " + MacRig.EYE + " FaceTime HD Camera\n", USB = "camera=usb-fedcba " + MacRig.WEBCAM + " C270\n",
        PHONE = "camera=phone-abcdef phone/-/abcdef0123456789abcdef0123456789/0 of a phone near this Mac\n", MIC = "microphone=built-in-543210 built-in/-/543210abcdef0123543210abcdef0123/0 MacBook Microphone\n";

    private final List<String> ran = new ArrayList<>(), said = new ArrayList<>();
    private String answer = "yes", allowed = "ok yes\n", adds, built = "built=yes\n", found = BUILT_IN + PHONE + MIC, front = "kim";
    private IOException shareFails;

    private Install at() {
        return new Install((command, in) -> {
            ran.add(command);
            if (command.equals("uname -s")) return "Darwin\n";
            if (command.equals("sh -s")) return new String(in, StandardCharsets.UTF_8).equals(MacDevices.LOOK) ? "helper=yes\nhomebrew=lee\nhas=socat\nfirewall=0\n" : built + found + "screen=" + front + "\n";
            if (command.startsWith(helper("add"))) return adds != null ? adds : "ok " + command.split(" ")[7] + "\n";
            if (command.startsWith(helper("allow"))) return allowed;
            if (command.startsWith(helper(""))) return "ok\n";
            if (command.startsWith(SHARE)) { if (shareFails != null) throw shareFails; return "eye is Kim's camera from now on"; }
            throw new IOException("nobody expected: " + command);
        }, (what, args) -> {
            var o = LocalSocket.JSON.createObjectNode();
            o.putArray("carriers");
            o.putArray("people").addObject().put("name", "Kim").put("person", KIM).put("confirmed", true);
            return o;
        }, q -> { said.add(q); return answer; }, said::add, Map.of());
    }

    private static String helper(String words) { return "sudo -n /usr/bin/perl /opt/hermod/devices-mac.pl " + words; }

    private void lend(String sort, String device, String... more) throws IOException {
        var a = Trial.args(more);
        a.putAll(Map.of("as", "eye", "whose", "Kim", "at", "10.0.0.7"));
        at().lend("tv", sort, device, a);
    }

    private String before() { return String.join("\n", said.subList(0, said.indexOf("Go on? (yes) "))); }

    @Test
    void it_says_which_one_whose_account_and_when_before_a_yes_and_has_macos_ask_last() throws Exception {
        lend("camera", "");
        assertThat(ran).containsExactly("uname -s", "sh -s", "sh -s", helper("setup lend camera 2>&1 || true"), helper("add eye camera " + MacRig.EYE + " kim 2>&1 || true"),
            SHARE + " --name eye --sort camera --which " + MacRig.EYE + " --whose id:" + KIM + " --at 10.0.0.7", helper("allow eye 2>&1 || true"));
        assertThat(before()).contains("It is this camera of tv: built-in-012345 (FaceTime HD Camera).").contains("eye will be Kim's own: Kim alone can give it").contains("It is lent only while kim is logged in at the screen of tv: that account is taken for Kim's, because it is at that screen now.")
            .contains("While nobody is logged in there, or somebody else is, it is not lent").contains("a notice is on that screen; where it cannot be shown, it is not lent").contains("On a locked screen it is seen only once that is").contains("A click on the notice ends it, and for a minute nothing of it is lent. Anybody at tv can end it with 'hermod mine' too")
            .contains("macOS asks once, on the screen of tv, whether \"Hermod\" may use the camera. Only kim can answer");
        assertThat(said).anyMatch(l -> l.contains("Click Allow there")).contains("macOS allows Hermod the camera of tv.");
    }

    @Test
    void how_it_is_allowed_later_is_said_where_it_was_not_allowed_now() throws Exception {
        allowed = "ok no\n";
        lend("microphone", "", "account", "sam");
        assertThat(ran).contains(helper("add eye microphone built-in/-/543210abcdef0123543210abcdef0123/0 sam 2>&1 || true"));
        assertThat(said).contains("macOS does not allow Hermod the microphone of tv, so it is not lent yet. sam allows it there, in System Settings, Privacy & Security, Microphone: switch Hermod on.");
        for (var later : List.of("ok later\n", "hermod: it is busy with what it was asked before\n")) {
            allowed = later;
            lend("camera", "");
            assertThat(said).contains("Nobody has answered yet, so it is not lent yet. When kim is at tv, they type there: sh /opt/hermod/from-mac.sh allow camera");
            said.clear();
        }
    }

    @Test
    void a_phone_that_is_near_is_lent_only_when_it_was_named() throws Exception {
        found = PHONE;
        assertThatThrownBy(() -> lend("camera", "")).hasMessageStartingWith("tv has no camera of its own now").hasMessageContaining("phone-abcdef (of a phone near this Mac)");
        lend("camera", "phone");
        assertThat(ran).contains(helper("add eye camera phone/-/abcdef0123456789abcdef0123456789/0 kim 2>&1 || true"));
        found = BUILT_IN + USB + PHONE;
        assertThatThrownBy(() -> lend("camera", "")).hasMessageStartingWith("tv has more than one; say which with --device: built-in-012345 (FaceTime HD Camera), usb-fedcba (C270)");
        lend("camera", "usb");
        lend("camera", "built-in-012345");
        assertThat(ran).contains(helper("add eye camera " + MacRig.WEBCAM + " kim 2>&1 || true"), helper("add eye camera " + MacRig.EYE + " kim 2>&1 || true"));
        assertThatThrownBy(() -> lend("camera", "video0")).hasMessageStartingWith("tv has no camera called 'video0'");
    }

    @Test
    void nothing_is_done_as_root_without_a_yes_or_where_something_is_not_known() {
        answer = "no";
        try { lend("camera", ""); } catch (IOException e) { throw new AssertionError(e); }
        answer = "yes";
        assertThatThrownBy(() -> lend("camera", "", "account", "kim; reboot")).hasMessageContaining("is not the name of an account");
        front = "root";
        assertThatThrownBy(() -> lend("camera", "")).hasMessageContaining("Say it with --account <name>");
        front = "kim";
        found = "camera=usb-fedcba usb/x;reboot/0 C270\n";
        assertThatThrownBy(() -> lend("camera", "")).hasMessage("tv has no camera now that could be lent");
        built = "";
        assertThatThrownBy(() -> lend("camera", "")).hasMessage(OnAMac.NO_HELPER);
        assertThat(ran).noneMatch(c -> c.startsWith("sudo"));
    }

    @Test
    void refused_in_the_middle_it_is_as_it_was_before() {
        shareFails = new IOException("one camera for each person on a machine");
        assertThatThrownBy(() -> lend("camera", "")).hasMessage(shareFails.getMessage());
        assertThat(ran).contains(helper("undo eye 2>&1 || true")).noneMatch(c -> c.startsWith(helper("allow")));
        ran.clear();
        adds = "hermod: this machine lends that camera already, under the name lens; stop that first\n";
        assertThatThrownBy(() -> lend("camera", "")).hasMessageContaining("under the name lens");
        assertThat(ran).contains(helper("remove 2>&1 || true")).noneMatch(c -> c.startsWith(SHARE));
    }
}
