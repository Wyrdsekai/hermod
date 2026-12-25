package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;

/**
 * What is plugged into this machine: displays, and devices on USB, with their kind, speed and driver, as Linux tells it to
 * everybody; a Mac tells no kinds and no drivers. No serial numbers. It is told to whoever may ask this machine and does, and never announced: a display that
 * is on says that somebody is there.
 */
final class Attached {

    /** @param state on, asleep, or off */
    record Display(String port, String size, String state) {}

    record Device(String name, List<String> kinds, List<String> drivers, int megabits) {}

    record Usb(List<Device> devices, int ports) {}

    private static final Map<String, String> KINDS = Map.ofEntries(Map.entry("01", "sound"), Map.entry("02", "modem or serial"), Map.entry("03", "keyboard, mouse or the like"), Map.entry("05", "force feedback"),
        Map.entry("06", "camera or phone"), Map.entry("07", "printer"), Map.entry("08", "storage"), Map.entry("0a", "modem or serial"), Map.entry("0b", "card reader"), Map.entry("0d", "security"),
        Map.entry("0e", "video"), Map.entry("10", "sound and video"), Map.entry("e0", "wireless"));

    private final Path sys;

    /** @param sys where the system tells of itself, {@code /sys} */
    Attached(Path sys) { this.sys = sys; }

    List<Display> displays() {
        var all = new ArrayList<Display>();
        for (var d : in(sys.resolve("class/drm"))) {
            if (!read(d, "status").equals("connected")) continue;
            var port = d.getFileName().toString().replaceFirst("^card[0-9]+-", "");
            var power = read(d, "dpms");
            all.add(new Display(port, read(d, "modes").lines().findFirst().orElse(""), power.equals("On") ? "on" : power.isEmpty() || power.equals("Off") && read(d, "enabled").equals("disabled") ? "off" : "asleep"));
        }
        return all;
    }

    /** What is plugged in, hubs aside, and how many sockets there are on the machine itself. */
    Usb usb() {
        var devices = new ArrayList<Device>();
        int ports = 0;
        for (var d : in(sys.resolve("bus/usb/devices"))) {
            var id = d.getFileName().toString();
            if (id.startsWith("usb")) { ports += number(read(d, "maxchild")); continue; }
            if (id.contains(":") || read(d, "idVendor").isEmpty() || read(d, "bDeviceClass").equals("09")) continue;
            var kinds = new TreeSet<String>();
            var drivers = new TreeSet<String>();
            for (var part : in(d)) {
                if (!part.getFileName().toString().startsWith(id + ":")) continue;
                Optional.ofNullable(KINDS.get(read(part, "bInterfaceClass"))).ifPresent(kinds::add);
                try { drivers.add(Files.readSymbolicLink(part.resolve("driver")).getFileName().toString()); } catch (IOException | UnsupportedOperationException none) { /* nothing here knows how to use it */ }
            }
            var name = (read(d, "manufacturer") + " " + read(d, "product")).strip().replaceAll("\\s+", " ");
            devices.add(new Device(name.isEmpty() ? "a device without a name" : name, List.copyOf(kinds), List.copyOf(drivers), number(read(d, "speed"))));
        }
        return new Usb(devices, ports);
    }

    /** In lines, for {@code hermod look}. */
    String look() {
        var out = new StringBuilder();
        for (var d : displays()) out.append("display  ").append(d.port()).append(d.size().isEmpty() ? "" : ", " + d.size()).append(", ").append(d.state()).append('\n');
        for (var d : usb().devices()) {
            out.append("usb      ").append(d.name()).append(d.kinds().isEmpty() ? "" : ": " + String.join("; ", d.kinds()))
                .append(", ").append(d.megabits() >= 1000 ? d.megabits() / 1000 + " Gbit/s" : d.megabits() + " Mbit/s")
                .append(d.drivers().isEmpty() ? ", no driver" : ", driver " + String.join(", ", d.drivers())).append('\n');
        }
        return out.toString();
    }

    /** What a Mac says of the same, in the JSON of its {@code system_profiler}. */
    static String lookOnMac(Nvidia.Run run) {
        var out = new StringBuilder();
        try {
            var all = LocalSocket.JSON.readTree(run.run(List.of("system_profiler", "-json", "SPDisplaysDataType", "SPUSBHostDataType", "SPCameraDataType", "SPAudioDataType")));
            for (var chip : all.path("SPDisplaysDataType")) for (var d : chip.path("spdisplays_ndrvs")) {
                var name = d.path("_name").asText().replaceFirst("^spdisplays_display$", "a display");
                out.append("display  ").append(name).append(", ").append(d.path("_spdisplays_pixels").asText().replace(" ", "")).append(", ").append(d.path("spdisplays_online").asText().equals("spdisplays_yes") ? "on" : "off").append('\n');
            }
            for (var bus : all.path("SPUSBHostDataType")) devices(bus, out);
            // Only of which kind they are, which is what 'hermod lend --device' takes: a phone's is called after a person.
            for (var c : all.path("SPCameraDataType")) {
                var is = c.path("_name").asText() + " " + c.path("spcamera_model-id").asText();
                out.append("camera   ").append(is.contains("VendorID_") ? "usb" : is.matches(".*(iPhone|iPad).*") ? "phone, near it" : is.matches(".*(FaceTime|MacBook|iMac|Studio Display).*") ? "built-in" : "other").append('\n');
            }
            for (var group : all.path("SPAudioDataType")) for (var a : group.path("_items")) {
                if (!a.has("coreaudio_device_input")) continue;
                var by = a.path("coreaudio_device_transport").asText();
                out.append("microphone ").append(a.path("_name").asText().matches(".*(iPhone|iPad).*") ? "phone, near it" : by.endsWith("_builtin") ? "built-in" : by.endsWith("_usb") ? "usb" : by.contains("bluetooth") ? "bluetooth" : "other").append('\n');
            }
        } catch (IOException e) { /* then it says nothing of them */ }
        return out.toString();
    }

    private static void devices(com.fasterxml.jackson.databind.JsonNode at, StringBuilder out) {
        for (var d : at.path("_items")) {
            if (!d.path("USBKeyHardwareType").asText().equals("Built-in")) {
                out.append("usb      ").append((d.path("USBDeviceKeyVendorName").asText() + " " + d.path("_name").asText()).strip()).append(", ").append(d.path("USBDeviceKeyLinkSpeed").asText().replace("Gb/s", "Gbit/s").replace("Mb/s", "Mbit/s")).append('\n');
            }
            devices(d, out);
        }
    }

    private static List<Path> in(Path dir) {
        try (var s = Files.list(dir)) { return s.sorted().toList(); } catch (IOException e) { return List.of(); } // another system, or no USB
    }

    private static String read(Path dir, String name) {
        try { return Files.readString(dir.resolve(name)).strip(); } catch (IOException e) { return ""; }
    }

    private static int number(String s) {
        try { return (int) Double.parseDouble(s); } catch (NumberFormatException e) { return 0; }
    }
}
