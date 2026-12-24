package org.wyrdsekai.hermod.node;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Which updates wait for a machine, as {@code apt-get} says when it only pretends. The rest is made by the system in
 * time; the kernel, drivers and what everything stands on are a person's to choose the moment for, because a machine
 * may not come back as it was.
 *
 * @param usual   packages that can be brought up to date at any time
 * @param serious those for which somebody should be there
 * @param fresh   those of both that are not on the machine yet, and would come with the others
 * @param goes    packages that would be taken away
 */
record Updates(List<String> usual, List<String> serious, List<String> fresh, List<String> goes) {

    // The kernel and what a machine starts from; the drivers of its cards and what computes on them; what its services and rooms run in;
    // and what it is reached by, where nobody may be near it.
    private static final Pattern SERIOUS = Pattern.compile("(lib)?(nvidia|cuda|cudnn|nccl|amdgpu|rocm)[-a-z0-9.+]*|xserver-xorg-video-.*"
        + "|linux-(image|headers|modules|generic|firmware|oem|lowlatency).*|firmware-.*|.*-microcode|initramfs-tools.*|dracut.*|cryptsetup.*|zfs.*|grub.*|shim.*"
        + "|systemd.*|libsystemd.*|udev|dkms|.*-dkms"
        + "|docker.*|containerd.*|runc|podman.*|incus.*|lxd.*|lxc.*"
        + "|openssh-server|tailscale.*|network-manager.*|netplan\\.io|wpasupplicant");
    private static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9.+-]{1,119}");
    static final List<String> LOOK = List.of("apt-get", "-s", "-y", "-o", "Debug::NoLocking=true", "upgrade", "--with-new-pkgs");

    /**
     * From the lines that begin with Inst, and with Remv. {@code Inst curl [8.5] (8.6 ...)} is a package that is there
     * and would be newer; {@code Inst libnew1 (1.0 ...)}, without what stands there now, is one that would be new.
     */
    static Updates read(String pretended) {
        var usual = new ArrayList<String>();
        var serious = new ArrayList<String>();
        var fresh = new ArrayList<String>();
        var goes = new ArrayList<String>();
        for (var l : pretended.lines().toList()) {
            boolean away = l.startsWith("Remv ");
            if (!away && !l.startsWith("Inst ")) continue;
            var words = l.substring(5).split(" ", 2);
            var name = words[0].split(":", 2)[0];
            if (!NAME.matcher(name).matches()) continue;
            if (away) { goes.add(name); continue; }
            (SERIOUS.matcher(name).matches() ? serious : usual).add(name);
            if (words.length < 2 || !words[1].startsWith("[")) fresh.add(name);
        }
        return new Updates(List.copyOf(usual), List.copyOf(serious), List.copyOf(fresh), List.copyOf(goes));
    }

    /** Those that are on the machine and would be newer: the usual ones, and with {@code all} the serious ones too. Never one that is not there yet. */
    List<String> there(boolean all) {
        var names = new ArrayList<>(usual);
        if (all) names.addAll(serious);
        names.removeAll(fresh);
        return names;
    }

    boolean none() { return usual.isEmpty() && serious.isEmpty(); }

    /** What this machine says of itself, in a line. Looking needs no rights, and nothing is fetched for it. */
    static String here(Nvidia.Run run, Path root, Instant now) {
        String said;
        try { said = run.run(LOOK); } catch (IOException e) { return "its updates cannot be looked at"; }
        if (said.isBlank()) return "its updates are not known to hermod"; // another system, without apt
        var u = read(said);
        var out = new StringBuilder(u.none() ? "up to date" : u.usual().size() + (u.usual().size() == 1 ? " update" : " updates"));
        if (!u.serious().isEmpty()) out.append(", and ").append(u.serious().size()).append(" for which you should be there: ").append(String.join(", ", u.serious().subList(0, Math.min(6, u.serious().size())))).append(u.serious().size() > 6 ? " ..." : "");
        if (Files.exists(root.resolve("run/reboot-required"))) out.append("; a restart is due");
        try {
            var age = Duration.between(Files.getLastModifiedTime(root.resolve("var/lib/apt/lists")).toInstant(), now);
            if (age.toDays() > 7) out.append("; it last asked for news ").append(Hand.span(age)).append(" ago");
        } catch (IOException e) { /* then that is not said */ }
        return out.toString();
    }
}
