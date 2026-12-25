package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * From a push to the last thing that GitHub does for a release it is ten minutes at most. So the native program is
 * built once, beside the tests, and a release takes that one: of its own commit, from a check that passed. GitHub's
 * command is a script here that answers as GitHub would.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD) // whatever hangs, no test waits longer
class AReleaseTakesTheNativeProgramFromItsOwnCheckTest {

    @TempDir Path dir;

    private static final Path TOP = Path.of("..").toAbsolutePath().normalize();
    private static final String NAME = "hermod-1.2.3-linux-amd64.tar.gz";

    /** What lies beside the release already, by its name. */
    private Path beside() throws Exception { return Files.createDirectories(dir.resolve("beside")); }

    /** @param after how often the check is asked about before it has begun, and again before it is over */
    private String attach(String run, int after, String conclusion, String kept) throws Exception {
        Assumptions.assumeTrue(Files.exists(TOP.resolve("scripts/attach-native.sh")) && Files.isExecutable(Path.of("/bin/bash")));
        var bin = Files.createDirectories(dir.resolve("bin"));
        beside();
        for (var f : new String[]{"asked", "listed", "viewed"}) Files.writeString(dir.resolve(f), "");
        Files.writeString(bin.resolve("gh"), """
            #!/bin/bash
            echo "$*" >> DIR/asked
            case "$1 $2" in
              "api repos/{owner}/{repo}/commits/v1.2.3") echo abc123 ;;
              "run list") echo >> DIR/listed; [ $(wc -l < DIR/listed) -le AFTER ] || echo "RUN" ;;
              "run view") case "$*" in *conclusion*) echo CONCLUSION ;; *) echo >> DIR/viewed; [ $(wc -l < DIR/viewed) -le AFTER ] && echo in_progress || echo completed ;; esac ;;
              "run download") mkdir -p "${@: -1}" && cd "${@: -1}" && KEPT ;;
              "release view") ls DIR/beside ;;
              "release download") mkdir -p "$7" && cp "DIR/beside/$5" "$7/" ;;
              "release upload") [ ! -e "DIR/beside/$(basename "$4")" ] && [ $# = 4 ] && cp "$4" DIR/beside/ ;;
              *) exit 1 ;;
            esac
            """.replace("DIR", dir.toString()).replace("RUN", run).replace("CONCLUSION", conclusion).replace("AFTER", "" + after).replace("KEPT", kept));
        Files.setPosixFilePermissions(bin.resolve("gh"), PosixFilePermissions.fromString("rwxr-xr-x"));
        var b = new ProcessBuilder("/bin/bash", TOP.resolve("scripts/attach-native.sh").toString(), "v1.2.3").redirectErrorStream(true);
        b.environment().put("PATH", bin + ":/usr/bin:/bin");
        b.environment().put("HERMOD_WAITS", "0.1");
        b.environment().put("HERMOD_PATIENCE", "2");
        var p = b.start();
        p.getOutputStream().close();
        var said = Ends.said(p, 30);
        return p.waitFor() + " " + said.strip();
    }

    private static final String GOOD = "echo it > " + NAME + " && sha256sum " + NAME + " > " + NAME + ".sha256";
    private static final String AGAIN = "gh workflow run release.yml -f tag=v1.2.3";

    private java.util.List<String> there() throws Exception { try (var all = Files.list(beside())) { return all.map(p -> p.getFileName().toString()).sorted().toList(); } }

    @Test
    void it_waits_a_little_for_the_check_of_that_commit_and_attaches_the_file_and_its_sum() throws Exception {
        assertThat(attach("77", 2, "success", GOOD)).startsWith("0 waiting: the check of its commit has not begun").contains("waiting: the check is still going").endsWith(NAME + " is beside the release v1.2.3");
        assertThat(there()).containsExactly(NAME, NAME + ".sha256");
        assertThat(Files.readString(dir.resolve("asked"))).contains("run list --workflow ci.yml --commit abc123 --branch main --event push").contains("run download 77 --name native-program");
    }

    @Test
    void after_a_while_it_gives_up_and_says_what_to_type() throws Exception {
        assertThat(attach("", 0, "success", GOOD)).startsWith("1 ").contains("there is no check of its commit, abc123").endsWith(AGAIN);
        assertThat(attach("77", 0, "success", GOOD).charAt(0)).isEqualTo('0');
        Files.delete(beside().resolve(NAME));
        Files.delete(beside().resolve(NAME + ".sha256"));
        assertThat(attach("77", 9999, "success", GOOD)).startsWith("1 ").endsWith(AGAIN);
        assertThat(there()).isEmpty();
    }

    @Test
    void nothing_is_attached_that_a_whole_check_of_that_commit_did_not_make() throws Exception {
        assertThat(attach("77", 0, "failure", GOOD)).startsWith("1 ").contains("the check of its commit did not pass. gh run rerun 77 --failed").endsWith(AGAIN);
        assertThat(attach("77", 0, "success", GOOD.replace("1.2.3", "1.2.2"))).startsWith("1 ").contains("is of another version");
        assertThat(attach("77", 0, "success", GOOD + " && echo more >> " + NAME)).startsWith("1 ").contains("the sum does not fit");
        assertThat(attach("77", 0, "success", "exit 1")).startsWith("1 ").contains("gh run rerun 77, and when it is green");
        assertThat(there()).isEmpty();
    }

    @Test
    void what_was_published_is_not_replaced_by_something_else() throws Exception {
        assertThat(attach("77", 0, "success", GOOD)).startsWith("0 ");
        assertThat(attach("77", 0, "success", GOOD)).as("the same once more is no matter").startsWith("0 ");
        Files.delete(beside().resolve(NAME + ".sha256"));
        assertThat(attach("77", 0, "success", GOOD)).as("and what is missing is added").startsWith("0 ");
        assertThat(there()).containsExactly(NAME, NAME + ".sha256");
        assertThat(attach("77", 0, "success", GOOD.replace("echo it", "echo other"))).startsWith("1 ").contains("there is another " + NAME + " beside it already, and this does not replace what was published");
        assertThat(beside().resolve(NAME)).hasContent("it");
    }

    /** The longest part of a flow, in minutes: they all begin at once. */
    private static int longest(String flow) {
        var each = Pattern.compile("(?m)^  [a-z-]+:\\n").split(flow.split("(?m)^jobs:\\n", 2)[1]);
        int most = 0;
        for (int i = 1; i < each.length; i++) {
            assertThat(each[i]).as("no part waits for another").doesNotContainPattern("(?m)^    needs:");
            var m = Pattern.compile("(?m)^    timeout-minutes: ([0-9]+)$").matcher(each[i]);
            assertThat(m.find()).as("part " + i + " says when it is stopped").isTrue();
            most = Math.max(most, Integer.parseInt(m.group(1)));
        }
        assertThat(most).isPositive();
        return most;
    }

    @Test
    void from_the_push_to_the_file_beside_the_release_github_has_ten_minutes_and_no_more() throws Exception {
        var flows = TOP.resolve(".github/workflows");
        Assumptions.assumeTrue(Files.isDirectory(flows));
        var check = Files.readString(flows.resolve("ci.yml"));
        var release = Files.readString(flows.resolve("release.yml"));
        assertThat(longest(check) + longest(release)).as("the check, and then the attaching").isLessThanOrEqualTo(10);
        var waits = Pattern.compile("HERMOD_PATIENCE:-([0-9]+)").matcher(Files.readString(TOP.resolve("scripts/attach-native.sh")));
        assertThat(waits.find()).isTrue();
        assertThat(Integer.parseInt(waits.group(1))).as("the attaching says what to do before it is stopped, with half a minute for its work").isLessThanOrEqualTo(longest(release) * 60 - 30);
        assertThat(check).contains("./scripts/build-native.sh", "./scripts/try-native.sh", "name: native-program");
        assertThat(release).as("a release builds nothing").contains("./scripts/attach-native.sh").doesNotContain("build-native", "gradlew");
        assertThat(check).as("a later push to main ends no other: a release needs its own").contains("group: ci-${{ github.event_name == 'pull_request' && github.ref || github.run_id }}");
    }

    @Test
    void what_others_wrote_is_named_by_its_commit() throws Exception {
        var flows = TOP.resolve(".github/workflows");
        Assumptions.assumeTrue(Files.isDirectory(flows));
        try (var all = Files.list(flows)) {
            for (var f : all.toList()) assertThat(Files.readAllLines(f).stream().filter(l -> l.contains("uses:"))).as(f.getFileName().toString()).isNotEmpty().allMatch(l -> l.matches(".*uses: actions/[a-z-]+@[0-9a-f]{40} # v[0-9.]+"));
        }
    }
}
