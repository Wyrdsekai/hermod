package org.wyrdsekai.hermod.node;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The library refuses a picture for an app that was typed or handed over, if it is asked. That both apps ask it is read in what
 * they are made from, since neither is built here: each way in which a text reaches them is named, and one more is noticed.
 */
class TheAppsTakeAPictureOnlyFromTheirOwnCameraTest {

    private static final Path PHONE = Files.exists(Path.of("hermod-phone")) ? Path.of("hermod-phone") : Path.of("../hermod-phone");

    private static List<String> lines(String file, String with) throws Exception { return Files.readAllLines(PHONE.resolve(file)).stream().map(String::strip).filter(l -> l.contains(with) && !l.startsWith("private fun ") && !l.startsWith("private func ")).toList(); }

    @Test
    void on_android_what_is_typed_or_handed_over_goes_through_the_library_first() throws Exception {
        var app = "android/app/src/main/kotlin/org/wyrdsekai/hermod/phone/app/MainActivity.kt";
        assertThat(lines(app, " found(")).as("what is taken for scanned: from the camera, twice").containsExactly("result.contents?.let { if (use != null) use(it) else found(it) }", "button(\"Scan the code\") { scans(\"The code of the house\") { found(it) } },");
        assertThat(lines(app, "handed(")).as("the link of another app, and the field").containsExactly("handed(link)", "link, button(\"Go on with the link\") { handed(link.text.toString()) },");
        assertThat(Files.readString(PHONE.resolve(app))).contains("private fun handed(link: String) { try { found(Pairing.typed(link)) }").contains("read(Pairing.toJoin(link))");
        assertThat(Files.readString(PHONE.resolve("android/app/src/release/kotlin/org/wyrdsekai/hermod/phone/app/Pretend.kt"))).as("a build for people keeps nothing of what a script hands over").contains("fun willScan(text: String) {}").contains("fun scanned(): String? = null");
        assertThat(Files.readString(PHONE.resolve("android/app/src/main/AndroidManifest.xml"))).doesNotContain("android:scheme");
    }

    /** Whoever was put out is let in again by scanning a picture with that very phone: so its key must not be forgotten first. */
    @Test
    void a_phone_that_the_house_does_not_know_any_more_can_scan_before_it_begins_again() throws Exception {
        for (var app : List.of("android/app/src/main/kotlin/org/wyrdsekai/hermod/phone/app/MainActivity.kt", "ios/Hermod/HermodApp.swift"))
            assertThat(lines(app, "\"The house does not know this phone any more\"")).as(app).singleElement().asString().containsSubsequence("scan it with this phone before you begin again", "\"Scan a picture of the house\"", "pictured(who, key)", "\"Begin again\"");
    }

    @Test
    void on_an_iphone_too() throws Exception {
        var app = "ios/Hermod/HermodApp.swift";
        assertThat(lines(app, "found(")).filteredOn(l -> l.matches(".*(?<![A-Za-z.])(self\\.)?found\\((?!try).*") && !l.startsWith("func ")).as("what is taken for scanned")
            .containsExactly("if let use { use(code) } else { found(code) }", "Button(\"The camera read this\") { found(text) }.buttonStyle(.bordered)", "found(code)");
        assertThat(lines(app, "handed(")).hasSize(2).anyMatch(l -> l.contains("kept.string(forKey: \"link\")")).anyMatch(l -> l.contains("self.typed[\"link\"]"));
        assertThat(Files.readString(PHONE.resolve(app))).contains("do { found(try Pairing.shared.typed(link: link)) }").contains("try self.read(try Pairing.shared.toJoin(text: link))").contains("#if DEBUG && targetEnvironment(simulator)\n            Typed {");
    }
}
