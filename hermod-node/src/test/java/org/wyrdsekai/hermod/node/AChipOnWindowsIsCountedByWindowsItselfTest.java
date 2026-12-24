package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * AMD graphics on Windows, read from what Windows itself says. The two files beside this test are what a real machine
 * printed, with its name changed: a Radeon in a processor, 3 GB of memory set aside for it, and nobody at the screen.
 */
class AChipOnWindowsIsCountedByWindowsItselfTest {

    private static String printed(String name) throws IOException {
        try (var in = AChipOnWindowsIsCountedByWindowsItselfTest.class.getResourceAsStream(name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static AmdOnWindows with(String registry, String counters) {
        return new AmdOnWindows(command -> command.get(0).endsWith("reg.exe") ? registry : command.get(0).endsWith("typeperf.exe") ? counters : "", "C:\\Windows\\System32");
    }

    @Test
    void a_chip_in_the_processor_is_one_card_with_the_memory_that_windows_gives_it() throws Exception {
        var cards = with(printed("windows-directx.txt"), printed("windows-counters.txt")).look(1);
        assertThat(cards).as("the adapter that Windows makes up for itself is no card, and neither is one that is not counted now").hasSize(1);
        var chip = cards.get(0);
        assertThat(chip.id()).isEqualTo("AMD-1681-0");
        assertThat(chip.number()).as("after the cards of others").isEqualTo(1);
        assertThat(chip.name()).isEqualTo("Radeon Graphics");
        assertThat(chip.megabytes()).as("what is set aside for it and what it may take of the machine's memory").isEqualTo((0xbe5cf000L + 0x197da6000L) >> 20);
        assertThat(chip.usedMegabytes()).isEqualTo((7954432L + 5222400L) >> 20);
        assertThat(chip.use()).isZero();
        assertThat(chip.tellsWho()).as("which program uses it is not asked").isFalse();
        assertThat(chip.processes()).isEmpty();
    }

    @Test
    void how_hard_it_works_is_the_kind_of_work_that_keeps_it_busiest_as_the_task_manager_says_it() throws Exception {
        var names = "\"(PDH-CSV 4.0)\",\"\\\\DESK\\GPU Engine(pid_10_luid_0x00000000_0x0000E007_phys_0_eng_0_engtype_3D)\\Utilization Percentage\","
            + "\"\\\\DESK\\GPU Engine(pid_11_luid_0x00000000_0x0000E007_phys_0_eng_0_engtype_3D)\\Utilization Percentage\","
            + "\"\\\\DESK\\GPU Engine(pid_11_luid_0x00000000_0x0000E007_phys_0_eng_5_engtype_Compute 0)\\Utilization Percentage\","
            + "\"\\\\DESK\\GPU Engine(pid_12_luid_0x00000000_0x0000AAAA_phys_0_eng_0_engtype_3D)\\Utilization Percentage\","
            + "\"\\\\DESK\\GPU Adapter Memory(luid_0x00000000_0x0000E007_phys_0)\\Dedicated Usage\",\"\\\\DESK\\GPU Adapter Memory(luid_0x00000000_0x0000E007_phys_0)\\Shared Usage\"";
        var busy = names + "\n\"12/18/2026 14:49:48.689\",\"30.250000\",\"25.500000\",\"41.000000\",\"99.000000\",\"2147483648.000000\",\"1073741824.000000\"\n";
        var chip = with(printed("windows-directx.txt"), busy).look(0).get(0);
        assertThat(chip.use()).as("two programs draw, 30 and 25 of a hundred; another adapter's work is not this one's").isEqualTo(56);
        assertThat(chip.usedMegabytes()).isEqualTo(3072);

        var more = busy.replace("\"41.000000\"", "\"80.000000\"");
        assertThat(with(printed("windows-directx.txt"), more).look(0).get(0).use()).as("computing keeps it busier than drawing").isEqualTo(80);
        var gone = busy.replace("\"25.500000\"", "\" \"");
        assertThat(with(printed("windows-directx.txt"), gone).look(0).get(0).use()).as("a program that ended while it was counted says nothing").isEqualTo(41);
    }

    @Test
    void a_card_of_its_own_has_its_own_memory_and_the_machines_is_not_counted_to_it() throws Exception {
        var registry = """
            HKEY_LOCAL_MACHINE\\SOFTWARE\\Microsoft\\DirectX\\{11111111-0000-0000-0000-000000000000}
                Description    REG_SZ    AMD Radeon RX 7900 XT
                AdapterLuid    REG_QWORD    0x1c0de
                VendorId    REG_DWORD    0x1002
                DeviceId    REG_DWORD    0x744C
                DedicatedVideoMemory    REG_QWORD    0x4f9c00000
                SharedSystemMemory    REG_QWORD    0x3fa000000

            HKEY_LOCAL_MACHINE\\SOFTWARE\\Microsoft\\DirectX\\{22222222-0000-0000-0000-000000000000}
                Description    REG_SZ    AMD Radeon RX 7900 XT
                AdapterLuid    REG_QWORD    0x0bad
                VendorId    REG_DWORD    0x1002
                DeviceId    REG_DWORD    0x744C
                DedicatedVideoMemory    REG_QWORD    0x4f9c00000
                SharedSystemMemory    REG_QWORD    0x3fa000000
            """;
        var counters = "\"(PDH-CSV 4.0)\",\"\\\\DESK\\GPU Adapter Memory(luid_0x00000000_0x0001C0DE_phys_0)\\Dedicated Usage\",\"\\\\DESK\\GPU Adapter Memory(luid_0x00000000_0x0001C0DE_phys_0)\\Shared Usage\"\n"
            + "\"12/18/2026 14:49:48.689\",\"1073741824.000000\",\"536870912.000000\"\n";
        var cards = with(registry, counters).look(0);
        assertThat(cards).as("the registry remembers the same card from before the machine was last started; only what is counted now is there").hasSize(1);
        assertThat(cards.get(0).id()).isEqualTo("AMD-744c-0");
        assertThat(cards.get(0).name()).isEqualTo("Radeon RX 7900 XT");
        assertThat(cards.get(0).megabytes()).isEqualTo(0x4f9c00000L >> 20);
        assertThat(cards.get(0).usedMegabytes()).isEqualTo(1024);
    }

    @Test
    void where_windows_does_not_count_them_or_calls_the_counters_otherwise_there_is_no_card_and_no_failure() throws Exception {
        assertThat(with(printed("windows-directx.txt"), "").look(0)).isEmpty();
        assertThat(with(printed("windows-directx.txt"), "Error: No valid counters.\n").look(0)).isEmpty();
        assertThat(with("", printed("windows-counters.txt")).look(0)).as("no registry to ask, as on a machine that is no Windows").isEmpty();
        assertThat(with("ERROR: The system was unable to find the specified registry key or value.\n", printed("windows-counters.txt")).look(0)).isEmpty();
    }
}
