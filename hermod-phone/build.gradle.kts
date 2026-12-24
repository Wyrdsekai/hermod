// What a phone needs to be a phone of a house: a key of its own, the pairing, and requests that it signs itself. It is
// Kotlin for more than one kind of machine. What is common holds everything that the protocol says and uses nothing of
// the JVM, so that a phone of another maker needs only the few things written for each kind: making a key, and
// reaching the machine with the page. Today it is built for the JVM, which is also what an Android app takes.
//
// It is written from PROTOCOL.md and not from the classes of the other modules, and depends on none of them: the tests
// of hermod-node let it speak with the real page.
plugins {
    kotlin("multiplatform") version "2.3.10"
}

kotlin {
    jvmToolchain(21)
    // Written for Java 17, which is what an Android app takes; a JVM of today runs it as well.
    jvm { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
    // For an iPhone, where one can be built for: on a Mac. Elsewhere this is as if it were not written, and nothing of
    // Apple's is fetched. An app links the framework: hermod-phone/ios.
    if (org.jetbrains.kotlin.konan.target.HostManager.hostIsMac) {
        listOf(iosArm64(), iosSimulatorArm64()).forEach { it.binaries.framework { baseName = "HermodPhone"; isStatic = true } }
    }
    sourceSets {
        commonMain.dependencies {
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.10.0")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    testLogging.quiet {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
