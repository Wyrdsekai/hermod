// A compute-only mesh member: advertises, answers its door, and runs
// inference.chat against any OpenAI-compatible endpoint. An application, not a
// library -- nothing depends on it, so it is not published.
plugins { application }

dependencies {
    implementation(project(":hermod-core"))
    implementation(project(":hermod-nats"))
    implementation("com.fasterxml.jackson.core:jackson-databind:2.23.1")
    implementation("com.fasterxml.jackson.datatype:jackson-datatype-jsr310:2.23.1")
    implementation("org.slf4j:slf4j-api:2.0.20")
    runtimeOnly("org.slf4j:slf4j-simple:2.0.20")
    // The picture that a phone scans. One small file of code, MIT licensed.
    implementation("io.nayuki:qrcodegen:1.8.0")
    // The library for phones is tried against the real page here. The program itself does not use it.
    testImplementation(project(":hermod-phone"))
}

application {
    mainClass = "org.wyrdsekai.hermod.node.HermodNodeMain"
    applicationName = "hermod-node"
}

// Two commands in one directory: hermod-node for trying things, and hermod, the program for a real machine.
val hermodScript = tasks.register<CreateStartScripts>("hermodScript") {
    mainClass = "org.wyrdsekai.hermod.node.Hermod"
    applicationName = "hermod"
    outputDir = layout.buildDirectory.dir("hermodScript").get().asFile
    classpath = tasks.startScripts.get().classpath
    defaultJvmOpts = listOf("-Xmx192m", "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1")
}
distributions { main { contents { from(hermodScript) { into("bin") } } } }

// The scripts that are put on a machine are tried by the tests as they stand here, read from their folder: a change to
// one of them must run the tests again, which the build would not know otherwise.
tasks.test {
    inputs.dir("src/main/dist")
    // A test that needs a real tool is passed over while the tool is not named. When one is named, or another one,
    // the tests are run again: without this the build took them for done and showed the result of the time before.
    val switches = listOf("HERMOD_TEST_NATS", "HERMOD_TEST_NATS_SERVER", "HERMOD_TEST_RESTIC", "HERMOD_TEST_SYNCTHING", "HERMOD_TEST_SOCAT", "HERMOD_TEST_MPV", "HERMOD_STRESS")
    switches.forEach { inputs.property(it, System.getenv(it) ?: "") }

    // These tests are nearly all of the build's time: twenty minutes one after the other, and under one for all the
    // rest. They go one class at a time all the same, because many of them wait real seconds for something, and on a
    // machine that runs several at a time such a test is late. Measured on sixteen threads, ./gradlew build: one at
    // a time 23 minutes, and it passes; four at a time 9 minutes, and one run of two failed; eight at a time 7
    // minutes, and two runs of four failed, a different test each time. What makes a release quick is below: parts,
    // each on a machine of its own. -PtestForks=4 runs four classes at a time for whoever wants to try.
    maxParallelForks = ((findProperty("testForks") as String?) ?: "1").toInt()

    // And in parts, for a CI that gives each part a machine of its own: -Pshards=10 -Pshard=3 runs the third of ten.
    // Every class is in exactly one part, on every machine the same, and the parts take about equally long
    // (test-times.txt). ./gradlew :hermod-node:testParts shows them.
    val shards = ((findProperty("shards") as String?) ?: "1").toInt()
    val shard = ((findProperty("shard") as String?) ?: "1").toInt()
    inputs.property("shards", shards)
    inputs.property("shard", shard)
    if (shards > 1) {
        require(shard in 1..shards) { "-Pshard is a number from 1 to $shards" }
        inputs.file("test-times.txt")
        val mine: Set<String> by lazy { testParts(shards)[shard - 1].toSet() }
        // A class within a test class goes where its test class goes.
        exclude { e -> !e.isDirectory && e.name.endsWith(".class") && e.name.removeSuffix(".class").substringBefore('$').let { it.endsWith("Test") && it !in mine } }
    }
}

/** How long a test class takes, by test-times.txt; one that is not listed there gets a middling time. */
fun testTimes(): (String) -> Int {
    val times = file("test-times.txt").readLines().filter { it.isNotBlank() && !it.startsWith("#") }
        .associate { it.substringBefore(' ') to it.substringAfter(' ').trim().toInt() }
    val middling = times.values.sorted().let { if (it.isEmpty()) 10 else it[it.size / 2] }
    return { times[it] ?: middling }
}

/** The test classes dealt out into parts that take about equally long: the longest first, each to the lightest part. */
fun testParts(parts: Int): List<List<String>> {
    val time = testTimes()
    val classes = sourceSets["test"].output.classesDirs.asFileTree.files.map { it.name }
        .filter { it.endsWith("Test.class") && '$' !in it }.map { it.removeSuffix(".class") }.distinct()
    val dealt = List(parts) { mutableListOf<String>() }
    val weight = IntArray(parts)
    for (c in classes.sortedWith(compareByDescending<String> { time(it) }.thenBy { it })) {
        val to = weight.indices.minByOrNull { weight[it] }!!
        dealt[to] += c
        weight[to] += time(c)
    }
    return dealt
}

// Shows the parts: which classes each has, and about how long it takes. -Pshards=10 unless another number is given.
tasks.register("testParts") {
    dependsOn(tasks.testClasses)
    doLast {
        val time = testTimes()
        val parts = testParts(((findProperty("shards") as String?) ?: "10").toInt())
        parts.forEachIndexed { i, cs -> println("part ${i + 1}: ${cs.size} classes, about ${cs.sumOf { time(it) }} s") ; cs.forEach { println("  $it") } }
        println("${parts.sumOf { it.size }} classes in ${parts.size} parts")
    }
}
