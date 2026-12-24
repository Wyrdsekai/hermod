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
 * {@code hermod lend tank camera --as eye --whose Kim}, and the same for a microphone: it finds out whose and which one
 * is meant, says before it asks what it means that a camera is lent, and hands on nothing that was typed but what it has
 * looked at.
 */
class AMachineIsSetUpToLendSomebodysCameraOrMicrophoneTest {

    private static final String FIREWALL = "sudo -n sh /opt/hermod/firewall.sh devices 10.0.0.9 22900 22915";

    private final List<String> ran = new ArrayList<>();
    private final List<String> said = new ArrayList<>();
    private String answer = "yes", adds = "ok pci-1/046d:0825/ABC123/0\n", setsUp = "ok\n";
    private String there = "helper=yes\ncarry=yes\nsocat=yes\nopenssl=yes\nffmpeg=yes\narecord=yes\nnotify-send=yes\n";
    private String found = "camera=video0 HD Webcam, plugged in at pci-1-usb-3\nmicrophone=hw:Webcam,0 USB Audio\n";
    private IOException shareFails, wallFails;
    private String undoes = "ok\n";

    private Install at() {
        return new Install((command, in) -> {
            ran.add(command);
            if (command.equals("uname -s")) return "Linux\n";
            if (command.equals("sh -s")) {
                assertThat(new String(in, StandardCharsets.UTF_8)).contains("/sys/class/video4linux/").contains("/proc/asound/card").doesNotContain("sudo").doesNotContain("/dev/video").as("what root wrote down is not for this account to read").doesNotContain("/etc/hermod-devices/");
                return "system=Linux\napt=yes\nsystemd=yes\n" + there + found;
            }
            if (command.contains("devices.sh add")) return adds;
            if (command.contains("devices.sh setup")) return setsUp;
            if (command.contains("devices.sh undo")) return undoes;
            if (command.startsWith("sudo -n sh /opt/hermod/devices.sh ")) return "ok\n";
            if (command.equals(FIREWALL)) { if (wallFails != null) throw wallFails; return ""; }
            if (command.contains("share-device")) { if (shareFails != null) throw shareFails; return "eye is Kim's camera from now on"; }
            throw new IOException("nobody expected: " + command);
        }, (what, args) -> {
            var o = LocalSocket.JSON.createObjectNode();
            o.putArray("carriers").addObject().put("name", "tank").put("here", false).put("at", "10.0.0.9:4222").put("host", "tank");
            var people = o.putArray("people");
            people.addObject().put("name", "Kim").put("person", KIM).put("confirmed", true);
            people.addObject().put("name", "Lee").put("person", "1111aaaa" + "0".repeat(56)).put("confirmed", true);
            people.addObject().put("name", "Lee").put("person", "2222bbbb" + "0".repeat(56));
            people.addObject().put("name", "Ana").put("person", "3333cccc" + "0".repeat(56)).put("confirmed", false);
            people.addObject().put("name", KIM.substring(0, 8)).put("person", "4444dddd" + "0".repeat(56)); // called what Kim's id begins with
            return o;
        }, q -> { said.add(q); return answer; }, said::add, Map.of());
    }

    private static final String KIM = "0a1b2c3d" + "5".repeat(56);

    private static Map<String, String> as(String name, String whose, String... more) {
        var a = Trial.args(more);
        a.put("as", name);
        a.put("whose", whose);
        return a;
    }

    private static String helper(String words) { return "sudo -n sh /opt/hermod/devices.sh " + words + " 2>&1 || true"; }

    @Test
    void a_camera_is_lent_as_somebodys_own_after_it_was_said_what_that_means() throws Exception {
        at().lend("tank", "camera", "", as("eye", "Kim"));
        assertThat(ran).containsExactly("uname -s", "sh -s", helper("setup lend camera"), helper("add eye camera video0"), "uname -s", FIREWALL,
            "sudo -n /usr/local/bin/hermod share-device --name eye --sort camera --which pci-1/046d:0825/ABC123/0 --whose id:" + KIM + " --at 10.0.0.9");
        var before = String.join("\n", said.subList(0, said.indexOf("Go on? (yes) ")));
        assertThat(before).as("which one it is, as a person knows it").contains("It is this camera of tank: HD Webcam, plugged in at pci-1-usb-3 (video0 now).").contains("It is the camera in this port: plugged in elsewhere, it is not lent until it is set up again").contains("cannot be told from it").contains("locked screen the notice may be seen only once it is unlocked")
            .contains("the account of the hermod service there can open it at any time").contains("whoever runs the machine that carries the house's messages can read in them that it is asked").contains("it stays off until the same account releases it there, or root, or that time is over");
        assertThat(before).contains("eye will be Kim's own: Kim alone can give it, from any machine and from a phone").contains("The house does not announce it, and Kim is told who asks for it.")
            .contains("sees what that camera sees, for as long as each loan lasts, and can keep it").contains("nobody else at tank can use that camera").contains("Whoever is logged in at tank itself is told, by a notice on the screen or").contains("where they cannot be told, it is not lent")
            .contains("Anybody at tank can end it\n  with 'hermod mine'").contains("Then nothing on tank shows that it is on but the camera's own light");
        assertThat(said).contains("Kim gives it with: hermod allow <person> tank/eye --once, or --for 3d. Whoever has it uses it with: hermod see eye --on tank");
    }

    @Test
    void a_microphone_too_with_what_is_missing_there_and_that_it_has_no_light() throws Exception {
        there = there.replace("arecord=yes\n", "").replace("notify-send=yes\n", "");
        at().lend("tank", "microphone", "", as("ear", "kim", "no-asking", "yes"));
        assertThat(ran).contains(helper("setup lend microphone"), helper("add ear microphone hw:Webcam,0"), "sudo -n /usr/local/bin/hermod share-device --name ear --sort microphone --which pci-1/046d:0825/ABC123/0 --whose id:" + KIM + " --at 10.0.0.9 --no-asking");
        assertThat(said).contains("  alsa-utils and libnotify-bin from its own package archive.").anyMatch(l -> l.contains("a microphone has no light")).anyMatch(l -> l.contains("The house does not announce it.")).noneMatch(l -> l.contains("is told who asks"));
    }

    @Test
    void which_one_and_whose_is_not_guessed_and_nothing_that_was_typed_goes_further_unseen() {
        found = "camera=video0 HD Webcam\ncamera=video2 Other\nmicrophone=hw:We;b,0 x\n";
        assertThatThrownBy(() -> at().lend("tank", "camera", "", as("eye", "Kim"))).hasMessage("tank has more than one; say which with --device: video0 (HD Webcam), video2 (Other)");
        assertThatThrownBy(() -> at().lend("tank", "camera", "video0;reboot", as("eye", "Kim"))).hasMessageStartingWith("tank has no camera that the system calls 'video0;reboot'");
        assertThatThrownBy(() -> at().lend("tank", "microphone", "", as("ear", "Kim"))).hasMessageContaining("no name of a microphone that can be used here");
        found = "";
        assertThatThrownBy(() -> at().lend("tank", "camera", "", as("eye", "Kim"))).hasMessage("tank has no camera now that could be lent");
        assertThatThrownBy(() -> at().lend("tank", "camera", "", as("eye", "Kim;reboot"))).hasMessage("there is no person 'Kim;reboot' in the house");
        assertThatThrownBy(() -> at().lend("tank", "camera", "", as("eye", "Lee"))).hasMessage("there are 2 of the name 'Lee'; say which by the first digits: id:1111aaaa0000, id:2222bbbb0000");
        assertThatThrownBy(() -> at().lend("tank", "camera", "", as("eye", "Ana"))).hasMessage("a camera or a microphone is set up only for somebody whom the house itself has confirmed, and it has not confirmed Ana. Whoever has the passphrase of the house does it once: hermod confirm id:3333cccc0000");
        assertThatThrownBy(() -> at().lend("tank", "camera", "", as("eye", KIM.substring(0, 8)))).as("digits are digits only where they are written so").hasMessageContaining("it has not confirmed " + KIM.substring(0, 8));
        assertThatThrownBy(() -> at().lend("tank", "camera", "", new HashMap<>(Map.of("as", "eye")))).hasMessageContaining("there is no person");
        there = there.replace("carry=yes\n", "");
        assertThatThrownBy(() -> at().lend("tank", "camera", "", as("eye", "Kim"))).hasMessageContaining("is older than this one");
        assertThat(ran).noneMatch(c -> c.startsWith("sudo"));
    }

    @Test
    void left_as_it_was_without_a_yes_and_forgotten_by_root_when_the_service_does_not_lend_it() throws Exception {
        answer = "no";
        at().lend("tank", "camera", "", as("eye", "Kim"));
        assertThat(ran).noneMatch(c -> c.startsWith("sudo"));
        answer = "yes";
        adds = "hermod: video0 gives no picture; a camera has more than one video device, and it is another of them\n";
        assertThatThrownBy(() -> at().lend("tank", "camera", "", as("eye", "Kim"))).hasMessageStartingWith("video0 gives no picture");
        assertThat(ran).as("what was set up for that alone goes again").contains(helper("remove"));
        adds = "ok pci-1/046d:0825/ABC123/0\n";
        shareFails = new IOException("one camera for each person on a machine");
        assertThatThrownBy(() -> at().lend("tank", "camera", "", as("eye", "Kim"))).hasMessage(shareFails.getMessage());
        assertThat(ran).as("what was lent under that name before is lent still").contains(helper("undo eye")).doesNotContain(helper("drop eye"));
        shareFails = null;
        // The same where the firewall's step fails, or the way there breaks: root's list and the service's never differ for long.
        ran.clear();
        wallFails = new IOException("the connection is gone");
        assertThatThrownBy(() -> at().lend("tank", "camera", "", as("eye", "Kim"))).hasMessage(wallFails.getMessage());
        assertThat(ran).contains(helper("undo eye")).noneMatch(c -> c.contains("share-device"));
        undoes = "hermod: what is sent from it could not be ended\n";
        assertThatThrownBy(() -> at().lend("tank", "camera", "", as("eye", "Kim"))).hasMessage(wallFails.getMessage());
        assertThat(said).as("and where that cannot be undone, it is said").anyMatch(l -> l.startsWith("What was set up for eye on tank could not be undone: what is sent from it could not be ended"));
        wallFails = null;
        ran.clear();
        adds = "ok\n";
        assertThatThrownBy(() -> at().lend("tank", "camera", "", as("eye", "Kim"))).as("an older helper, or a strange one").hasMessage("the hermod on tank did not say what that camera is");
        assertThat(ran).noneMatch(c -> c.contains("share-device"));
        ran.clear();
        setsUp = "hermod: what sends from a camera or a microphone cannot be closed off on this machine, so none is lent. It could reach the network\n";
        assertThatThrownBy(() -> at().lend("tank", "camera", "", as("eye", "Kim"))).hasMessageStartingWith("what sends from a camera or a microphone cannot be closed off on this machine");
        assertThat(ran).contains(helper("remove")).noneMatch(c -> c.contains(" add "));
        // What the helper said before its refusal is passed on: something may be lent still.
        said.clear();
        setsUp = "hermod: a camera of this machine may still be lent, for a few minutes at most\n" + setsUp;
        assertThatThrownBy(() -> at().lend("tank", "camera", "", as("eye", "Kim"))).hasMessageStartingWith("what sends from a camera or a microphone cannot be closed off on this machine");
        assertThat(said).containsOnlyOnce("a camera of this machine may still be lent, for a few minutes at most");
    }
}
