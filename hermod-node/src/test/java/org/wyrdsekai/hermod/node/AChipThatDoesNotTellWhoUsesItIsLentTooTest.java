package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** AMD and Apple: how hard the chip works and how much memory is in use, and nobody says for whom. */
class AChipThatDoesNotTellWhoUsesItIsLentTooTest {

    @TempDir Path dir;
    private final Trial.Shifting clock = new Trial.Shifting();
    private Trial desk;
    private volatile long used = 300;
    private volatile int use;

    @BeforeEach
    void start() throws Exception {
        desk = new Trial(dir.resolve("desk"), clock);
        desk.swap = new PretendSwap();
        desk.instead = () -> List.of(new Cards.Card("AMD-1586-0", 0, "Radeon 8060S", 113_152, used + (desk.swap.loaded.isEmpty() ? 0 : 20_000), use, "amdgpu", false, List.of()));
        desk.makeHouse();
    }

    @AfterEach
    void stop() {
        desk.close();
        desk.swap.close();
    }

    private void put(String name, String text) throws IOException {
        var f = dir.resolve("sys/class/drm").resolve(name);
        Files.createDirectories(f.getParent());
        Files.writeString(f, text + "\n");
    }

    /** As a laptop with such a processor said it on 2026-12-17. */
    private Amd laptop(String processor) throws IOException {
        for (var e : Map.of("vendor", "0x1002", "device", "0x1586", "gpu_busy_percent", "7", "mem_info_vram_total", "536870912", "mem_info_vram_used", "257064960", "mem_info_gtt_total", "118111600640", "mem_info_gtt_used", "99315712",
            "uevent", "DRIVER=amdgpu\nPCI_CLASS=38000\nPCI_ID=1002:1586\nPCI_SLOT_NAME=0000:c4:00.0").entrySet()) put("card1/device/" + e.getKey(), e.getValue());
        put("card1-DP-1/status", "disconnected");
        Files.writeString(dir.resolve("cpuinfo"), "processor\t: 0\nmodel name\t: " + processor + "\n");
        Files.writeString(dir.resolve("pci.ids"), "1001  Another\n\t1586  Not this\n1002  Advanced Micro Devices, Inc. [AMD/ATI]\n\t1586  Strix Halo [Radeon Graphics / Radeon 8050S]\n\t\t1043 1fb3  A board\n\t744c  Navi 31 [Radeon RX 7900 XT]\n1003  A third\n\t9999  Nor this\n");
        return new Amd(dir.resolve("sys"), dir.resolve("cpuinfo"), List.of(dir.resolve("none"), dir.resolve("pci.ids")));
    }

    @Test
    void a_chip_in_the_processor_has_the_memory_of_the_machine() throws Exception {
        var c = laptop("AMD RYZEN AI MAX+ 395 w/ Radeon 8060S").look(2);
        assertThat(c).containsExactly(new Cards.Card("AMD-1586-0000:c4:00.0", 2, "Radeon 8060S", 113_152, 339, 7, "amdgpu", false, List.of()));
        assertThat(c.get(0).drawing()).isEqualTo(339);
        assertThat(laptop("AMD Ryzen 9").look(0).get(0)).satisfies(x -> {
            assertThat(x.name()).isEqualTo("Radeon Graphics / Radeon 8050S");
            assertThat(x.megabytes()).as("a card of its own has what is on it").isEqualTo(512);
        });
        put("card2/device/vendor", "0x10de");
        assertThat(laptop("AMD Ryzen 9").look(0)).as("one of another maker").hasSize(1);
        assertThat(new Amd(dir.resolve("nothing"), dir.resolve("nothing"), List.of()).look(0)).isEmpty();
        Files.delete(dir.resolve("sys/class/drm/card1/device/mem_info_vram_used"));
        var broken = new Amd(dir.resolve("sys"), dir.resolve("cpuinfo"), List.of());
        assertThatThrownBy(() -> broken.look(0)).as("not free because it cannot be read").isInstanceOf(IOException.class);
    }

    @Test
    void an_apple_chip_is_read_from_ioreg() throws Exception {
        var said = "+-o AGXAcceleratorG16G  <class AGXAcceleratorG16G>\n      \"PerformanceStatistics\" = {\"In use system memory (driver)\"=0,\"Alloc system memory\"=409681920,\"Device Utilization %\"=3,\"In use system memory\"=74858496}\n      \"model\" = \"Apple M4\"\n";
        var c = new Apple(q -> q.get(0).equals("ioreg") ? said : "17179869184\n").look(0);
        assertThat(c).containsExactly(new Cards.Card("APPLE-Apple-M4", 0, "Apple M4", 16_384, 71, 3, "Metal", false, List.of()));
        assertThat(new Apple(q -> "").look(0)).isEmpty();
        assertThatThrownBy(() -> new Apple(q -> q.get(0).equals("ioreg") ? "\"model\" = \"Apple M9\"" : "1").look(0)).isInstanceOf(IOException.class);
    }

    private String state() throws Exception { return desk.cardOf("sam", "desk"); }

    private void becomes(String word) throws Exception {
        for (int i = 0; i < 40 && !state().equals(word); i++) {
            clock.pass(Duration.ofSeconds(5));
            desk.program.house().cards().look();
            Thread.sleep(50);
        }
        assertThat(state()).isEqualTo(word);
    }

    @Test
    void it_is_lent_and_taken_for_the_house_by_its_memory_and_its_work() throws Exception {
        desk.says("root", "share-models", "url", desk.swap.url(), "card", "0");
        becomes("free");
        assertThat(desk.says("sam", "ask", "prompt", "hello").path("text").asText()).isEqualTo("you said: hello");
        assertThat(desk.swap.loaded).isNotEmpty();
        for (int i = 0; i < 14; i++) {
            clock.pass(Duration.ofSeconds(5));
            desk.program.house().cards().look();
        }
        assertThat(desk.swap.loaded).isNotEmpty();
        assertThat(state()).as("the model that it lent is no sign of the house").isEqualTo("free");
        desk.says("sam", "mine", "minutes", "60");
        for (int i = 0; i < 40 && !desk.swap.loaded.isEmpty(); i++) Thread.sleep(250);
        assertThat(desk.swap.loaded).as("and is unloaded").isEmpty();
        desk.says("sam", "mine", "release", "yes");
        becomes("free");
        used = 9_000; // a game
        becomes("busy");
        used = 300;
        becomes("free");
        use = 60; // something that works in little memory
        becomes("busy");
    }

    @Test
    void what_it_holds_when_nobody_uses_it_is_not_taken_from_a_moment_when_somebody_does() throws Exception {
        desk.swap.loaded = "small";
        assertThatThrownBy(() -> desk.says("root", "share-models", "url", desk.swap.url(), "card", "0")).hasMessageContaining("a model is loaded now").hasMessageContaining("--idle");
        desk.says("root", "share-models", "url", desk.swap.url(), "card", "0", "idle", "400");
        assertThat(desk.program.home.settings().cards().get(0).idleMegabytes()).isEqualTo(400);
    }
}
