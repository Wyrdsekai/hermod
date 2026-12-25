package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Hermod's helper for a Mac is what a person allows the camera, the microphone and the screen. So what it can do is held to little: it
 * has no way to a network, starts no program, reads nothing of whoever comes and opens nothing but its own files. Nothing is on the
 * screen and no device is at work before macOS allowed it, and nobody can come before the notice was seen to be there. It can be built
 * only on a Mac; what it says of itself is read here from its source, and scripts/build-mac-helper.sh builds that source and no other.
 */
class TheHelperOfAMacDoesOneThingAndStartsNothingBeforeItWasAllowedTest {

    private static final Path MAC = Path.of("src/main/mac");

    private static String code(String file) throws Exception { return Files.readString(MAC.resolve(file)).replaceAll("(?m)//.*$", ""); }

    /** From where it begins to the brace in the first column that ends it. */
    private static String part(String code, String begins) {
        int at = code.indexOf(begins);
        assertThat(at).as(begins).isNotNegative();
        return code.substring(at, code.indexOf("\n}", at));
    }

    private static void inThisOrder(String part, String... all) {
        int last = -1;
        for (var one : all) {
            int at = part.indexOf(one, last + 1);
            assertThat(at).as(one + " comes after what is before it").isGreaterThan(last);
            last = at;
        }
    }

    @Test
    void it_has_no_way_to_a_network_starts_nothing_and_reads_nothing_of_whoever_comes() throws Exception {
        var code = code("Hermod.m");
        for (var no : List.of("AF_INET", "PF_INET", "connect(", "getaddrinfo", "NSURL", "CFStream", "NSStream", "nw_", "NSTask", "posix_spawn", "exec", "fork(", "system(", "popen", "dlopen", "NSBundle", "NSAppleScript", "NSUserDefaults", "NSPasteboard", "recv", "dataWithContents", "NSFileHandle", "NSFileManager", "writeToFile", "TCC", "tccutil")) {
            assertThat(code).as(no).doesNotContain(no);
        }
        assertThat(Pattern.compile("(?<![A-Za-z:])socket\\(([^,]*),").matcher(code).results().map(r -> r.group(1)).toList()).containsExactly("AF_UNIX");
        assertThat(Pattern.compile("(?<![A-Za-z])open\\((\\w+|[^,]+),").matcher(code).results().count()).as("what is meant, what it says, and that it is there").isEqualTo(3);
        assertThat(Pattern.compile("(?<![A-Za-z])read\\((\\w+),").matcher(code).results().map(r -> r.group(1)).toList()).as("what is meant, and never whoever comes").containsExactly("i");
        assertThat(code("Hermod.entitlements")).contains("device.camera", "device.audio-input").doesNotContain("disable-library-validation").doesNotContain("allow-dyld").doesNotContain("get-task-allow").doesNotContain("network");
    }

    @Test
    void a_loan_is_refused_before_anything_is_shown_and_nobody_comes_before_the_notice_is_seen_to_be_there() throws Exception {
        var lend = part(code("Hermod.m"), "static void lend(");
        inThisOrder(lend, "if (!atTheScreen()) end(", "if (![status(sort) isEqualToString:@\"yes\"]) end(@\"not-allowed\")", "if (!it) end(why)", "if (by) end(byWhom(by))", "ends = steady() + left;", "alarm(", "guarded = true;", "notice(sort, once);", "NSWorkspaceSessionDidResignActiveNotification", "endsWhereNobodyLooks();", "if (!atTheScreen()) over(", "if (isOver()) end(nil);", "over(byWhom(u))", "if (!shown(&covered))", "good = 0;", "over(@\"no-notice\")", "good = now();", "int s = waits();", "int c = comes(s);", "[status(sort) isEqualToString:@\"yes\"]", "if (u) over(byWhom(u));", "from:d sort:sort to:c");
        assertThat(lend).as("a loan asks for nothing").doesNotContain("requestAccess").doesNotContain("ask(");
        inThisOrder(part(code("Hermod.m"), "static void sendOwn("), "if (!atTheScreen()) end(", "if (!mayRecord()) end(@\"not-allowed\")", "getShareableContent");
        assertThat(Pattern.compile("requestAccess|CGRequestScreenCaptureAccess").matcher(part(code("Hermod.m"), "static void ask(NSString *sort) {")).results().count()).as("only there is a person asked").isEqualTo(2).isEqualTo(Pattern.compile("requestAccess|CGRequestScreenCaptureAccess").matcher(code("Hermod.m")).results().count());
    }

    @Test
    void the_device_is_at_work_only_from_when_somebody_comes_until_they_go() throws Exception {
        var code = code("Hermod.m");
        inThisOrder(part(code, "- (BOOL)from:"), "[s startRunning]", "[out begins]", "[out untilOver]", "[s stopRunning]");
        assertThat(Pattern.compile("startRunning").matcher(code).results().count()).isEqualTo(1);
        assertThat(code).as("told to end, it ends at once: it handles no signal").contains("signal(SIGPIPE, SIG_IGN)").contains("signal(SIGTERM, SIG_DFL)").doesNotContain("SIG_IGN); signal(SIGTERM").doesNotContain("sigaction").contains("signal(SIGALRM, SIG_DFL)").contains("sigprocmask(SIG_SETMASK, &none, NULL)");
    }

    @Test
    void its_notice_says_what_linux_says() throws Exception {
        var said = "of this machine is being used through Hermod. To end it: ";
        assertThat(code("Hermod.m")).contains("A %@ " + said + "click here. To keep it off: hermod mine").contains("A %@ of this Mac is being tried by hand, and that ends by itself in a moment. To end it now: click here");
        assertThat(Files.readString(Path.of("src/main/dist/carry.sh"))).contains("A $2 " + said + "hermod mine");
    }

    @Test
    void it_is_built_from_what_lies_there_signed_for_no_account_and_held_to_what_it_says() throws Exception {
        var build = Files.readString(MAC.resolve("build.sh"));
        assertThat(build).contains("--sign -").contains("--options runtime").contains("codesign --verify --strict").contains("-arch arm64 -arch x86_64");
        assertThat(build.indexOf("xcode-select -p")).as("a Mac without the tools shows a window when one of them is called").isLessThan(build.indexOf("xcrun --find"));
        var info = Files.readString(MAC.resolve("Info.plist"));
        assertThat(info).contains("NSCameraUsageDescription", "NSMicrophoneUsageDescription", "<key>LSUIElement</key><true/>", "<key>CFBundleIdentifier</key><string>org.wyrdsekai.hermod.helper</string>");
        assertThat(build).contains("id=org.wyrdsekai.hermod.helper", "--identifier \"$id\"");
    }

    @Test
    void an_install_takes_it_along_and_keeps_the_one_that_is_there() throws Exception {
        assertThat(Install.PARTS).contains("from-mac.sh");
        assertThat(NativeProgram.PARTS).as("a native program goes to Linux alone").noneMatch(p -> p.contains("-mac"));
        var install = Files.readString(Path.of("src/main/dist/install-mac.sh")); // what it does is tried in ANewerHermodThatDoesNotWorkLeavesTheOlderOneRunningTest
        assertThat(install.indexOf("cp -R \"$from/Hermod.app\" \"$new/\"")).as("and it is root's").isPositive().isLessThan(install.indexOf("chown -R root:wheel \"$new\""));
        assertThat(Files.readString(Path.of("build.gradle.kts"))).as("the made-up source is in no hermod, and says nothing of which one it is").contains("exclude(\"mac/Trial.m\", \"mac/trial.pl\")");
        assertThat(Files.readString(Path.of("../scripts/build-mac-helper.sh"))).contains("$cache/" + Install.MAC_HELPER);
    }

    @Test
    void nothing_made_up_is_in_what_an_install_carries() throws Exception {
        var code = Files.readString(MAC.resolve("Hermod.m"));
        assertThat(Pattern.compile("#ifndef HERMOD_TRIAL|#else|#endif|#include \"Trial.m\"").matcher(code.substring(code.indexOf("@interface Senses : NSObject <") - 25)).results().map(java.util.regex.MatchResult::group).limit(4).toList()).containsExactly("#ifndef HERMOD_TRIAL", "#else", "#include \"Trial.m\"", "#endif");
        var build = Files.readString(MAC.resolve("build.sh"));
        assertThat(build).as("and what was built is looked at").contains("if grep -q HERMOD-MADE-UP-SOURCE \"$app/Contents/MacOS/$name\"; then [ \"$name\" = Trial ] || no ");
        assertThat(Files.readString(MAC.resolve("Trial.m"))).contains("\"HERMOD-MADE-UP-SOURCE\"");
        assertThat(build).contains("\"\") name=Hermod; id=org.wyrdsekai.hermod.helper; more=-DHERMOD ;;").contains("trial) name=Trial; id=org.wyrdsekai.hermod.trial;");
        var script = Files.readString(Path.of("../scripts/build-mac-helper.sh"));
        assertThat(script.lines().filter(l -> l.contains("from-mac.sh; }")).toList()).singleElement().asString().doesNotContain("Trial").doesNotContain("trial");
        assertThat(script).doesNotContain("Trial.app");
    }

    @Test
    void root_does_not_run_it_and_a_loan_is_only_where_root_makes_the_places() throws Exception {
        var main = part(code("Hermod.m"), "int main(");
        inThisOrder(main, "if (!geteuid())", "devices();", "isALoans()) lend(");
        assertThat(code("Hermod.m")).contains("#define HERMOD_SEATS \"/var/lib/hermod-seats\"").contains("static const uid_t ROOT = 0;");
        assertThat(MacDevices.LOOK_AT_SENSES).contains("/usr/bin/sudo -n -u \"$as\" \"$h\" devices").contains("[ \"$as\" != root ] || as=nobody");
    }

    @Test
    void only_named_programs_may_lie_over_the_notice_and_no_window_is_too_faint_to_count() throws Exception {
        var code = code("Hermod.m");
        var may = part(code, "static BOOL mayLieOver(");
        assertThat(Pattern.compile("@\"(/[^\"]*)\"").matcher(may.substring(0, may.indexOf("return locked"))).results().map(r -> r.group(1)).toList()).as("always").hasSize(2).allMatch(p -> p.endsWith("/WindowServer"));
        assertThat(Pattern.compile("@\"(/[^\"]*)\"").matcher(may.substring(may.indexOf("return locked && "))).results().map(r -> r.group(1).replaceFirst(".*/", "")).toList()).as("behind a lock").containsExactly("loginwindow", "ScreenSaverEngine", "legacyScreenSaver", "legacyScreenSaver-x86_64");
        assertThat(may).doesNotContain("hasPrefix").doesNotContain("hasSuffix");
        assertThat(code).doesNotContain("kCGWindowAlpha");
    }

    @Test
    void an_answer_that_macos_does_not_give_is_not_that_nobody_uses_it() throws Exception {
        var code = code("Hermod.m");
        for (var one : List.of("static __attribute__((unused)) Used microphoneUsed(", "static __attribute__((unused)) Used cameraUsed(")) assertThat(part(code, one)).as(one).contains("return NOT_KNOWN");
        assertThat(part(code, "static __attribute__((unused)) Used cameraUsed(").stripTrailing()).endsWith("return NOT_KNOWN;");
        assertThat(code).contains("return u == SOMEBODY ? @\"in-use\" : @\"not-known\";");
    }

    @Test
    void what_is_meant_is_read_only_from_a_file_of_whoever_may_say_it() throws Exception {
        inThisOrder(part(code("Hermod.m"), "static NSArray<NSString *> *what("), "O_NOFOLLOW | O_NONBLOCK", "fstat(i, &st)", "!S_ISREG(st.st_mode)", "st.st_nlink != 1", "st.st_uid != whose", "read(i");
        assertThat(code("Hermod.m")).contains("what([does isEqualToString:@\"lend\"] || isALoans() ? ROOT : getuid())");
    }
}
