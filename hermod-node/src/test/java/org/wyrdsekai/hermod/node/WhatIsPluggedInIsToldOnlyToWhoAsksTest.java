package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/** Displays and USB devices, from a made-up /sys. */
class WhatIsPluggedInIsToldOnlyToWhoAsksTest {

    @TempDir Path sys;

    private void put(String dir, String... files) throws IOException {
        Files.createDirectories(sys.resolve(dir));
        for (int i = 0; i < files.length; i += 2) Files.writeString(sys.resolve(dir).resolve(files[i]), files[i + 1] + "\n");
    }

    /** Found on real machines: every one of them said "on 1 threads", which is this program's own share and not the machine. */
    @Test
    void the_load_is_read_against_the_threads_of_the_machine() throws Exception {
        var online = java.nio.file.Path.of("/sys/devices/system/cpu/online");
        org.junit.jupiter.api.Assumptions.assumeTrue(java.nio.file.Files.exists(online) && java.nio.file.Files.exists(java.nio.file.Path.of("/proc/cpuinfo")));
        int all = 0;
        for (var part : java.nio.file.Files.readString(online).strip().split(",")) {
            var ends = part.split("-");
            all += Integer.parseInt(ends[ends.length - 1]) - Integer.parseInt(ends[0]) + 1;
        }
        org.assertj.core.api.Assertions.assertThat(Hand.threads()).isEqualTo(all).isGreaterThanOrEqualTo(Runtime.getRuntime().availableProcessors());
    }

    @Test
    void displays_are_on_asleep_or_off_and_empty_sockets_are_none() throws Exception {
        put("class/drm/card1-HDMI-A-1", "status", "connected", "enabled", "enabled", "dpms", "Off", "modes", "3440x1440\n1920x1080");
        put("class/drm/card1-DP-1", "status", "connected", "enabled", "enabled", "dpms", "On", "modes", "3840x2160");
        put("class/drm/card1-DP-2", "status", "connected", "enabled", "disabled", "dpms", "Off", "modes", "");
        put("class/drm/card1-DP-3", "status", "disconnected", "enabled", "disabled", "dpms", "Off", "modes", "");
        put("class/drm/card1");
        assertThat(new Attached(sys).displays()).containsExactly(new Attached.Display("DP-1", "3840x2160", "on"), new Attached.Display("DP-2", "", "off"), new Attached.Display("HDMI-A-1", "3440x1440", "asleep"));
    }

    @Test
    void usb_devices_have_a_kind_a_driver_and_a_speed_and_no_serial_number() throws Exception {
        put("bus/usb/devices/usb3", "idVendor", "1d6b", "bDeviceClass", "09", "maxchild", "12", "speed", "480");
        put("bus/usb/devices/3-1", "idVendor", "1d5c", "bDeviceClass", "09", "product", "USB Hub", "speed", "480");
        put("bus/usb/devices/3-1.2", "idVendor", "046d", "bDeviceClass", "ef", "manufacturer", "Some  Maker", "product", "Webcam", "speed", "5000", "serial", "SECRET123");
        put("bus/usb/devices/3-1.2/3-1.2:1.0", "bInterfaceClass", "0e");
        put("bus/usb/devices/3-1.2/3-1.2:1.1", "bInterfaceClass", "01");
        Files.createSymbolicLink(sys.resolve("bus/usb/devices/3-1.2/3-1.2:1.0/driver"), Path.of("../../../drivers/uvcvideo"));
        put("bus/usb/devices/3-2", "idVendor", "27c6", "bDeviceClass", "00", "speed", "12");
        put("bus/usb/devices/3-2/3-2:1.0", "bInterfaceClass", "ff");
        var usb = new Attached(sys).usb();
        assertThat(usb.ports()).isEqualTo(12);
        assertThat(usb.devices()).containsExactly(new Attached.Device("Some Maker Webcam", java.util.List.of("sound", "video"), java.util.List.of("uvcvideo"), 5000),
            new Attached.Device("a device without a name", java.util.List.of(), java.util.List.of(), 12));
        assertThat(new Attached(sys).look()).contains("usb      Some Maker Webcam: sound; video, 5 Gbit/s, driver uvcvideo", "a device without a name, 12 Mbit/s, no driver").doesNotContain("SECRET", "Hub");
    }

    @Test
    void a_mac_tells_the_same_in_its_own_way() {
        var said = "{\"SPDisplaysDataType\":[{\"_name\":\"Apple M4\",\"spdisplays_ndrvs\":[{\"_name\":\"spdisplays_display\",\"_spdisplays_pixels\":\"1920 x 1080\",\"spdisplays_online\":\"spdisplays_yes\"}]}],"
            + "\"SPUSBHostDataType\":[{\"_name\":\"USB 3.1 Bus\",\"USBKeyHardwareType\":\"Built-in\",\"_items\":[{\"_name\":\"USB2 Hub\",\"USBKeyHardwareType\":\"Built-in\",\"_items\":[{\"_name\":\"My Disk\",\"USBDeviceKeyVendorName\":\"Some Maker\",\"USBDeviceKeyLinkSpeed\":\"5 Gb/s\",\"USBDeviceKeySerialNumber\":\"SECRET123\",\"USBKeyHardwareType\":\"Removable\"}]}]}]}";
        assertThat(Attached.lookOnMac(q -> said)).isEqualTo("display  a display, 1920x1080, on\nusb      Some Maker My Disk, 5 Gbit/s\n");
        assertThat(Attached.lookOnMac(q -> "")).isEmpty();
    }

    @Test
    void of_a_macs_cameras_and_microphones_only_the_kind_is_told_and_never_whose_phone_it_is() {
        var said = "{\"SPCameraDataType\":[{\"_name\":\"FaceTime HD Camera\",\"spcamera_model-id\":\"FaceTime HD Camera\"},{\"_name\":\"C270\",\"spcamera_model-id\":\"UVC Camera VendorID_1133 ProductID_2085\"},{\"_name\":\"Sam's iPhone Camera\",\"spcamera_model-id\":\"iPhone17,1\"}],"
            + "\"SPAudioDataType\":[{\"_items\":[{\"_name\":\"Speakers\",\"coreaudio_device_output\":2,\"coreaudio_device_transport\":\"coreaudio_device_type_builtin\"},{\"_name\":\"Microphone\",\"coreaudio_device_input\":1,\"coreaudio_device_transport\":\"coreaudio_device_type_builtin\"},{\"_name\":\"Sam's iPhone Microphone\",\"coreaudio_device_input\":1},{\"_name\":\"C270\",\"coreaudio_device_input\":1,\"coreaudio_device_transport\":\"coreaudio_device_type_usb\"}]}]}";
        assertThat(Attached.lookOnMac(q -> said)).isEqualTo("camera   built-in\ncamera   usb\ncamera   phone, near it\nmicrophone built-in\nmicrophone phone, near it\nmicrophone usb\n");
    }

    @Test
    void a_system_that_tells_nothing_has_nothing() {
        assertThat(new Attached(sys.resolve("nowhere")).look()).isEmpty();
    }

    /** A display that is on says that somebody is there, and hermod never says that of its own accord. */
    @Test
    void none_of_it_is_in_what_a_machine_announces(@TempDir Path dir) throws Exception {
        try (var desk = new Trial(dir, new Trial.Shifting())) {
            desk.makeHouse();
            var h = desk.program.house();
            assertThat(h.service().table().snapshot(desk.clock.instant())).isNotEmpty().allSatisfy(l -> {
                assertThat(l.offer().kind()).isEqualTo("service");
                assertThat(l.offer().what()).isIn("hand", "own");
            });
        }
    }
}
