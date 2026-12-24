package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * On Windows the copy of each day is a task of the person in the Task Scheduler: it runs as them while they are logged
 * on, with no more rights than they have unasked, and a day that was missed because the machine was off is made up
 * for. Nothing of systemd or of a Mac is asked for there.
 */
class OnWindowsTheDailyCopyIsATaskOfThePersonThatMakesUpForAMissedDayTest {

    @TempDir Path dir;
    private final List<String> asked = new ArrayList<>();
    private String task;
    private byte[] written;
    private boolean taken = true;

    private Keeping on(String os, String forUser) {
        return new Keeping(dir.resolve("home"), Path.of("no restic is asked for here"), (what, args) -> { throw new IllegalStateException("the house is not asked"); }, said -> { }, Clock.systemUTC(), command -> {
            asked.add(String.join(" ", command));
            int file = List.of(command).indexOf("/XML") + 1;
            if (file > 0) {
                try { written = Files.readAllBytes(Path.of(command[file])); } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
                task = new String(written, StandardCharsets.UTF_16LE);
            }
            return taken;
        }, forUser, dir.resolve("system"), os);
    }

    @Test
    void it_is_a_task_of_this_person_that_needs_them_logged_on_and_asks_for_no_more_rights() throws Exception {
        assertThat(on("Windows 11", "").everyDay()).isTrue();
        assertThat(asked).hasSize(1);
        assertThat(asked.get(0)).startsWith("schtasks /Create /TN " + Keeping.task(System.getProperty("user.name")) + " /XML ").endsWith(" /F");
        assertThat(written).as("in two bytes a letter, with the mark in front, as the Task Scheduler reads it").startsWith((byte) 0xFF, (byte) 0xFE);
        assertThat(task.substring(1)).startsWith("<?xml version=\"1.0\" encoding=\"UTF-16\"?>");
        var read = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new java.io.ByteArrayInputStream(written));
        assertThat(read.getDocumentElement().getTagName()).as("it reads as what it says it is").isEqualTo("Task");
        assertThat(task).contains("<LogonType>InteractiveToken</LogonType>", "<RunLevel>LeastPrivilege</RunLevel>", "<UserId>" + System.getProperty("user.name") + "</UserId>");
        assertThat(task).doesNotContain("HighestAvailable", "Password", "S4U");
        assertThat(task).as("what it runs, without a window of its own").contains("<Command>conhost.exe</Command>", "<Arguments>--headless &quot;", "\\hermod\\hermod.cmd&quot; keep --now</Arguments>");
        assertThat(asked.get(0)).as("the file it was read from is gone again").satisfies(a -> assertThat(Path.of(a.split(" /XML ")[1].replace(" /F", ""))).doesNotExist());
    }

    @Test
    void a_day_that_was_missed_is_made_up_for_and_a_laptop_on_its_battery_is_not_left_out() throws Exception {
        on("Windows 10", "").everyDay();
        assertThat(task).contains("<ScheduleByDay><DaysInterval>1</DaysInterval></ScheduleByDay>", "<StartWhenAvailable>true</StartWhenAvailable>",
            "<DisallowStartIfOnBatteries>false</DisallowStartIfOnBatteries>", "<StopIfGoingOnBatteries>false</StopIfGoingOnBatteries>", "<MultipleInstancesPolicy>IgnoreNew</MultipleInstancesPolicy>");
    }

    @Test
    void nothing_of_another_system_is_asked_for_or_written_there() throws Exception {
        var k = on("Windows 11", "");
        k.everyDay();
        k.notEveryDay();
        assertThat(asked).hasSize(2).noneMatch(c -> c.contains("systemctl") || c.contains("launchctl"));
        assertThat(asked.get(1)).isEqualTo("schtasks /Delete /TN " + Keeping.task(System.getProperty("user.name")) + " /F");
        assertThat(dir.resolve("home/.config/systemd")).doesNotExist();
        assertThat(dir.resolve("home/Library")).doesNotExist();
    }

    @Test
    void where_the_task_is_not_taken_it_says_so_and_the_copies_of_the_machine_itself_have_no_task() throws Exception {
        taken = false;
        assertThat(on("Windows 11", "").everyDay()).as("the person is then told to do it now and then").isFalse();
        asked.clear();
        taken = true;
        assertThat(on("Windows 11", "sam").everyDay()).as("an administrator is nobody of the house on Windows").isFalse();
        assertThat(asked).isEmpty();
    }

    @Test
    void each_person_of_a_machine_has_a_task_of_their_own_and_a_name_cannot_break_what_is_written() {
        assertThat(Keeping.task("DESK\\Kim")).isEqualTo("hermod-keep-Kim");
        assertThat(Keeping.task("Lee")).isEqualTo("hermod-keep-Lee");
        assertThat(Keeping.task("a b\\c&d<e")).isEqualTo("hermod-keep-c_d_e");
        assertThat(Keeping.task("DESK\\R&D <x>", "C:\\Program Files\\hermod\\hermod.cmd")).contains("<UserId>DESK\\R&amp;D &lt;x&gt;</UserId>").doesNotContain("R&D");
    }

    @Test
    void on_linux_it_is_still_a_timer_of_the_person() throws Exception {
        on("Linux", "").everyDay();
        assertThat(asked).containsExactly("systemctl --user daemon-reload", "systemctl --user enable --now hermod-keep.timer");
        assertThat(dir.resolve("home/.config/systemd/user/hermod-keep.timer")).content().contains("OnCalendar=daily", "Persistent=true");
    }

    /** Or nothing that is fetched back to be compared is found on the disk, and nothing that is asked for is found in the copy. */
    @Test
    void what_restic_calls_a_file_of_a_windows_machine_is_found_on_its_disk_and_the_other_way() {
        assertThat(Keeping.inCopy("C:\\Users\\Kim\\papers\\one.txt", true)).isEqualTo("/C/Users/Kim/papers/one.txt");
        assertThat(Keeping.inCopy("C:\\Users\\Kim\\papers\\", true)).isEqualTo("/C/Users/Kim/papers");
        assertThat(Keeping.inCopy("d:/work", true)).isEqualTo("/d/work");
        assertThat(Keeping.onDisk("/C/Users/Kim/papers/one.txt", true)).isEqualTo("C:\\Users\\Kim\\papers\\one.txt");
        assertThat(Keeping.onDisk("/C", true)).isEqualTo("C:\\");
        for (var p : List.of("C:\\Users\\Kim\\papers\\inner\\three.txt", "E:\\a b\\c")) assertThat(Keeping.onDisk(Keeping.inCopy(p, true), true)).isEqualTo(p);
        // Elsewhere a path is what it is, also one that looks like those.
        for (var p : List.of("/home/kim/papers/one.txt", "/C/odd", "/c")) {
            assertThat(Keeping.inCopy(p, false)).isEqualTo(p);
            assertThat(Keeping.onDisk(p, false)).isEqualTo(p);
        }
    }
}
