import java.io.DataInputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.lang.module.ModuleDescriptor
import java.lang.module.ModuleFinder
import java.lang.reflect.Modifier
import java.net.URLClassLoader
import java.security.MessageDigest
import java.util.HexFormat
import java.util.jar.JarFile
import java.util.spi.ToolProvider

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

// Every command prefers the Java that lies beside it, in runtime/, whatever JAVA_HOME says and whether the machine has
// one: so a folder with a runtime/ in it runs where it lies, and an installed hermod uses the one it brought along. The
// scripts that Gradle writes are given that one step more, before they look for another; and if Gradle comes to write
// them otherwise, the build says so here. JAVA_HOME itself is left as it is, for what is started from them.
tasks.withType<CreateStartScripts>().configureEach {
    doLast {
        fun put(script: File, before: String, after: String) {
            val text = script.readText()
            check(text.split(before).size == 2) { "${script.name} does not have the line that the Java beside it goes in front of: $before" }
            script.writeText(text.replace(before, after))
        }
        val look = "if [ -n \"\$JAVA_HOME\" ] ; then\n"
        // sudo on a Mac keeps the PATH of whoever typed it, and on it can be folders that are not root's, such as Homebrew's.
        val first = "app_path=\$0\n"
        put(unixScript, first, "[ \"\$( /usr/bin/uname -s 2>/dev/null )\$( /usr/bin/id -u 2>/dev/null )\" != Darwin0 ] || { PATH=/usr/bin:/bin:/usr/sbin:/sbin; export PATH; }\n" + first)
        put(unixScript, look, "if [ -x \"\$APP_HOME/runtime/bin/java\" ] ; then\n    JAVACMD=\$APP_HOME/runtime/bin/java\nelif [ \"\$( /usr/bin/uname -s 2>/dev/null )\$( /usr/bin/id -u 2>/dev/null )\" = Darwin0 ] ; then\n    JAVACMD=\$( /bin/sh \"\$APP_HOME/java-mac.sh\" )/bin/java || exit 1\nel" + look)
        val lookThere = "if defined JAVA_HOME goto findJavaFromJavaHome\r\n"
        put(windowsScript, lookThere, "set JAVA_EXE=%APP_HOME%\\runtime\\bin\\java.exe\r\nif exist \"%JAVA_EXE%\" goto execute\r\n" + lookThere)
    }
}

/**
 * Which modules of Java the jars of the distribution use: worked out from their classes by jdeps, less what a jar says
 * of itself that it does without ("requires static", as jackson says it of java.desktop and java.sql).
 */
fun javaModulesUsed(jars: Set<File>): Map<String, Set<String>> {
    val jdeps = ToolProvider.findFirst("jdeps").orElseThrow { GradleException("the Java that builds this has no jdeps: a JDK is needed") }
    val used = sortedMapOf<String, MutableSet<String>>()
    for (jar in jars) {
        val said = StringWriter()
        val out = PrintWriter(said)
        val code = jdeps.run(out, out, "--multi-release", "21", "--ignore-missing-deps", "--module-path", jars.joinToString(File.pathSeparator), "-summary", jar.path)
        out.flush()
        val found = Regex("-> ((?:java|jdk)\\.[a-z.]+)").findAll(said.toString()).map { it.groupValues[1] }.toSet()
        if (code != 0 || "java.base" !in found) throw GradleException("jdeps could not say what ${jar.name} uses: $said")
        val doesWithout = ModuleFinder.of(jar.toPath()).findAll().flatMap { it.descriptor().requires() }
            .filter { ModuleDescriptor.Requires.Modifier.STATIC in it.modifiers() }.map { it.name() }.toSet()
        (found - doesWithout).forEach { used.getOrPut(it) { sortedSetOf() } += jar.name }
    }
    return used
}

// The Java that Hermod brings along has the modules of java-modules.txt and no others. One that is missing there would
// be found out by whoever installed it, in the middle of something; so the build finds it.
val checkJavaModules = tasks.register("checkJavaModules") {
    description = "Fails if java-modules.txt is not exactly what the jars of the distribution use of Java."
    group = "verification"
    val list = file("src/main/dist/java-modules.txt")
    val jars = files(tasks.jar, configurations.runtimeClasspath)
    inputs.file(list)
    inputs.files(jars)
    doLast {
        val used = javaModulesUsed(jars.files)
        val listed = list.readLines().map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }.toSet()
        val missing = (used.keys - listed).map { "$it is used by ${used[it]!!.joinToString()} and is not in it" }
        val idle = (listed - used.keys).map { "$it is in it and nothing uses it" }
        if (missing.isNotEmpty() || idle.isNotEmpty()) throw GradleException("${list.name} is not what the program uses of Java: ${(missing + idle).joinToString("; ")}")
    }
}
tasks.check { dependsOn(checkJavaModules) }

/**
 * What a native program has to be told of, because it is found only while the program runs: read out of the jars of
 * Hermod itself. scripts/build-native.sh makes that program, and hermod-node/src/main/native/ has the lists.
 *
 * @param list  what Jackson can write or read, and the files that come with the program, as GraalVM reads such a list
 * @param reach every place where a class of Hermod's calls something of Java that finds what it is asked for by its name
 */
class ForTheNative(val list: String, val reach: Set<String>)

fun forTheNative(jars: Set<File>): ForTheNative {
    val ours = jars.filter { it.name.startsWith("hermod-") }
    val classes = sortedSetOf<String>()
    val files = sortedSetOf<String>()
    val reach = sortedSetOf<String>()
    for (jar in ours) JarFile(jar).use { j ->
        for (e in j.entries()) {
            if (e.isDirectory || e.name.startsWith("META-INF/")) continue
            if (!e.name.endsWith(".class")) { files += e.name; continue }
            val name = e.name.removeSuffix(".class").replace('/', '.')
            classes += name
            j.getInputStream(e).use { calls(it.readBytes()) }.filter(::findsByName).forEach { reach += "$name $it" }
        }
    }
    val told = sortedSetOf<String>()
    URLClassLoader(jars.map { it.toURI().toURL() }.toTypedArray(), ClassLoader.getPlatformClassLoader()).use { from ->
        for (name in classes) {
            val c = Class.forName(name, false, from)
            if (!c.isSynthetic && !c.isAnonymousClass && jacksonCan(c)) told += name
        }
    }
    val lines = told.flatMap { listOf("""  {"type": "$it", "allDeclaredConstructors": true, "allDeclaredFields": true, "allDeclaredMethods": true}""", """  {"type": "$it[]"}""") }
    return ForTheNative("{\n \"reflection\": [\n" + lines.joinToString(",\n") + "\n ],\n \"resources\": [\n" + files.joinToString(",\n") { """  {"glob": "$it"}""" } + "\n ]\n}\n", reach)
}

/** Whether Jackson could write or read one, by what it looks for: a record, an enum, a note of its own, or what reads as a property or as a way to make one. */
fun jacksonCan(c: Class<*>): Boolean {
    if (c.isRecord || c.isEnum) return true
    fun noted(all: Array<Annotation>) = all.any { it.annotationClass.java.name.startsWith("com.fasterxml.jackson.") }
    val simple = setOf("java.lang.String", "int", "long", "double", "boolean")
    return noted(c.annotations) || c.declaredFields.any { noted(it.annotations) || !it.isSynthetic && Modifier.isPublic(it.modifiers) && !Modifier.isStatic(it.modifiers) }
        || c.declaredConstructors.any { noted(it.annotations) || it.parameterAnnotations.any(::noted) || Modifier.isPublic(it.modifiers) && it.parameterCount == 1 && it.parameterTypes[0].name in simple }
        || c.declaredMethods.any { m ->
            noted(m.annotations) || !m.isSynthetic && !Modifier.isStatic(m.modifiers)
                && (Modifier.isPublic(m.modifiers) && m.parameterCount == 0 && m.returnType != Void.TYPE && Regex("(get|is)[A-Z].*").matches(m.name) || m.parameterCount == 1 && Regex("set[A-Z].*").matches(m.name))
        }
}

/** What finds something by its name while the program runs. A new mapper of Jackson is one too: it can be told to look for more than the others do. */
fun findsByName(call: String): Boolean {
    val of = call.substringBeforeLast('.')
    val name = call.substringAfterLast('.')
    return of == "java.lang.Class" && Regex("forName|newInstance|getResource.*|getDeclared.*|getMethods?|getFields?|getConstructors?|getRecordComponents").matches(name)
        || of == "java.lang.ClassLoader" && Regex("loadClass|getResource.*|getSystemResource.*|resources").matches(name)
        || of == "java.lang.System" && name.startsWith("load") || of == "java.lang.Runtime" && name.startsWith("load")
        || of == "java.lang.invoke.MethodHandles\$Lookup" && Regex("find.*|unreflect.*|define.*").matches(name)
        || of.startsWith("java.lang.reflect.") || of.startsWith("java.lang.foreign.") || of == "java.util.ServiceLoader" && name.startsWith("load") || of == "java.util.ResourceBundle" && name == "getBundle"
        || (of == "java.io.ObjectInputStream" || of == "java.io.ObjectOutputStream" || of.startsWith("com.fasterxml.jackson.") && of.endsWith("Mapper")) && Regex("<init>|builder|copy|copyWith|rebuild").matches(name)
        || of.startsWith("javax.xml.") && of.endsWith("Factory") && Regex("new(Default)?(NS)?Instance").matches(name)
        || of == "java.nio.charset.Charset" && Regex("forName|isSupported|availableCharsets").matches(name)
}

/** Every method that a class calls or refers to, as class.method, out of the table of constants at the front of its file (JVMS 4.4). */
fun calls(file: ByteArray): Set<String> {
    val d = DataInputStream(file.inputStream())
    d.skipBytes(8)
    val n = d.readUnsignedShort()
    val text = arrayOfNulls<String>(n)
    val one = IntArray(n)
    val two = IntArray(n)
    val methods = mutableListOf<Int>()
    var i = 1
    while (i < n) {
        when (val tag = d.readUnsignedByte()) {
            1 -> text[i] = d.readUTF()
            3, 4 -> d.skipBytes(4)
            5, 6 -> { d.skipBytes(8); i++ }
            7, 8, 16, 19, 20 -> one[i] = d.readUnsignedShort()
            9, 10, 11, 12, 17, 18 -> { one[i] = d.readUnsignedShort(); two[i] = d.readUnsignedShort(); if (tag == 10 || tag == 11) methods += i }
            15 -> d.skipBytes(3)
            else -> throw GradleException("a class file with a constant of the kind $tag, which this does not know")
        }
        i++
    }
    return methods.map { text[one[one[it]]]!!.replace('/', '.') + "." + text[one[two[it]]] }.toSet()
}

val nativeLists = file("src/main/native")
val nativeJars = files(tasks.jar, configurations.runtimeClasspath)

// Writes the list of what Hermod itself has for the native program. In a second, and without GraalVM.
tasks.register("writeNativeList") {
    description = "Writes src/main/native/ours.json anew: which records, enums and files the native program is told of."
    inputs.files(nativeJars)
    doLast { nativeLists.resolve("ours.json").writeText(forTheNative(nativeJars.files).list) }
}

/** The lists as they are written down. */
class NativeListed(val ours: String, val byName: Set<String>, val madeWith: Set<String>)

fun nativeListed(): NativeListed {
    fun lines(name: String) = nativeLists.resolve(name).readLines().map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }.toSet()
    return NativeListed(nativeLists.resolve("ours.json").readText(), lines("by-name.txt"), lines("made-with.txt"))
}

fun librariesOfOthers(): Set<String> = configurations.runtimeClasspath.get().files.map { it.name }.filter { !it.startsWith("hermod-") }.toSet()

/** What the lists do not have of what the program has, and the other way round; each with what to do about it. */
fun nativeFaults(has: ForTheNative, listed: NativeListed, libraries: Set<String>): List<String> {
    val wrong = mutableListOf<String>()
    if (listed.ours != has.list) {
        fun named(all: String) = Regex("\"(?:type|glob)\": \"([^\"]+[^\\]])\"").findAll(all).map { it.groupValues[1] }.toSet()
        val missing = named(has.list) - named(listed.ours)
        val idle = named(listed.ours) - named(has.list)
        wrong += "ours.json is not what the program has" + (if (missing.isEmpty()) "" else "; missing: ${missing.joinToString()}") + (if (idle.isEmpty()) "" else "; there no more: ${idle.joinToString()}") +
            ". Without it the native program fails where it is needed. Make it anew: ./gradlew :hermod-node:writeNativeList"
    }
    (has.reach - listed.byName).forEach { wrong += "${it.replace(" ", " calls ")}, which finds something by its name. See that a list in src/main/native has what it finds, then write this line into by-name.txt there: $it" }
    (listed.byName - has.reach).forEach { wrong += "by-name.txt has a line that is so no more: $it" }
    if (libraries != listed.madeWith) wrong += "theirs.json, what the libraries find by its name, was made with ${(listed.madeWith - libraries).joinToString().ifEmpty { "others" }} and not with ${(libraries - listed.madeWith).joinToString().ifEmpty { "as many" }}. Make it anew: ./scripts/native-list.sh"
    return wrong
}

// The unit tests run on Java, where everything is found, so none of them would notice what the native program lacks. So
// the build notices: a record, a file or a call that finds things by their name, and that the lists do not have.
val checkNativeList = tasks.register("checkNativeList") {
    description = "Fails if the lists for the native program are not what the program has."
    group = "verification"
    val kind = file("src/main/java/org/wyrdsekai/hermod/node/Kind.java")
    val version = project.version.toString()
    inputs.files(nativeJars, kind)
    inputs.dir(nativeLists)
    inputs.property("version", version)
    doLast {
        val wrong = nativeFaults(forTheNative(nativeJars.files), nativeListed(), librariesOfOthers()).toMutableList()
        if ("String VERSION = \"$version\"" !in kind.readText()) wrong += "${kind.name} does not have the version that this is, $version"
        librariesOfOthers().map { it.replace(Regex("-[0-9][^-]*\\.jar$"), "") }.filter { !nativeLists.resolve("licenses/$it.txt").isFile }.forEach { wrong += "licenses/ has no text for $it, whose code is in the native program: put its license there, as $it.txt" }
        if (wrong.isNotEmpty()) throw GradleException(wrong.joinToString("\n"))
    }
}
// And that check is itself held to: with any one entry left out of a list, with one too many, or with another library,
// it has to say so, and by its name. It is tried on the lists as they are, and nothing is written.
val nativeListGapsAreFound = tasks.register("nativeListGapsAreFound") {
    description = "Fails if checkNativeList would let a gap in the lists pass."
    group = "verification"
    inputs.files(nativeJars)
    inputs.dir(nativeLists)
    doLast {
        val has = forTheNative(nativeJars.files)
        val good = nativeListed()
        val libraries = librariesOfOthers()
        fun has(what: String, listed: NativeListed, says: String, with: Set<String> = libraries) {
            val found = nativeFaults(has, listed, with)
            if (found.none { says in it }) throw GradleException("checkNativeList does not notice $what; it says: $found")
        }
        fun without(line: Regex) = NativeListed(good.ours.replace(line, ""), good.byName, good.madeWith)
        val some = Regex("\"type\": \"([^\"\\[]+)\"").findAll(good.ours).map { it.groupValues[1] }.toList()
        if (some.size < 100) throw GradleException("ours.json has hardly anything in it")
        for (type in some) has("that $type is missing", without(Regex(".*\"type\": \"${Regex.escape(type)}\".*\n")), type)
        has("that a file is missing", without(Regex(".*words\\.txt.*\n")), "node/words.txt")
        for (line in good.byName) has("a call that nobody looked at", NativeListed(good.ours, good.byName - line, good.madeWith), line)
        has("a line that is so no more", NativeListed(good.ours, good.byName + "a.Class java.lang.Class.forName", good.madeWith), "a.Class")
        has("a library in another version", good, "jnats-9.jar", libraries + "jnats-9.jar")
        // What counts as finding by name.
        val finds = listOf("java.lang.Class.forName", "java.lang.Class.getDeclaredField", "com.fasterxml.jackson.databind.json.JsonMapper.builder", "com.fasterxml.jackson.databind.ObjectMapper.<init>", "java.nio.charset.Charset.forName",
            "javax.xml.parsers.DocumentBuilderFactory.newNSInstance", "javax.xml.transform.TransformerFactory.newDefaultInstance", "javax.xml.parsers.DocumentBuilderFactory.newDefaultNSInstance", "java.util.ServiceLoader.load", "java.lang.reflect.Proxy.newProxyInstance")
        finds.filter { !findsByName(it) }.let { if (it.isNotEmpty()) throw GradleException("not taken for something that finds by name: $it") }
        listOf("java.lang.Class.getName", "java.lang.String.valueOf", "com.fasterxml.jackson.databind.ObjectMapper.readTree").filter(::findsByName).let { if (it.isNotEmpty()) throw GradleException("taken for something that finds by name: $it") }
    }
}
tasks.check { dependsOn(checkNativeList, nativeListGapsAreFound) }

// Of which source a hermod was made: one sum over everything that ends up in it, over what says how it is built, and over
// the libraries themselves, not only their names. It lies beside the program, in the
// folder that is built here and in the native program's, which scripts/build-native.sh takes from this build. So an
// install can tell a native program that goes with its jars from one that was made before the last change. Not over the made-up
// source by which the helper for a Mac is tried: that is in no hermod.
val madeFrom = tasks.register("madeFrom") {
    val source = rootProject.files("hermod-core/src/main", "hermod-nats/src/main", "hermod-node/src/main").asFileTree.matching { exclude("mac/Trial.m", "mac/trial.pl") } + rootProject.files("scripts/build-native.sh", "build.gradle.kts", "settings.gradle.kts",
        "gradle/wrapper/gradle-wrapper.properties", "hermod-core/build.gradle.kts", "hermod-nats/build.gradle.kts", "hermod-node/build.gradle.kts")
    val top = rootProject.projectDir
    val libraries = configurations.runtimeClasspath.map { c -> c.files.filter { !it.name.startsWith("hermod-") }.sortedBy { it.name } }
    val to = layout.buildDirectory.file("madeFrom/made-from")
    inputs.files(source).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(libraries).withPathSensitivity(PathSensitivity.NAME_ONLY)
    outputs.file(to)
    doLast {
        val sum = MessageDigest.getInstance("SHA-256")
        fun take(b: ByteArray) { sum.update("${b.size}:".toByteArray()); sum.update(b) } // each with its length, so that nothing can pass from one to the next
        libraries.get().forEach { take(it.name.toByteArray()); take(it.readBytes()) }
        source.files.map { it.relativeTo(top).invariantSeparatorsPath to it }.sortedBy { it.first }.forEach { (name, file) -> take(name.toByteArray()); take(file.readBytes()) }
        to.get().asFile.writeText(HexFormat.of().formatHex(sum.digest()) + "\n")
    }
}

distributions { main { contents { from(hermodScript) { into("bin") }; from(madeFrom) } } }

// The scripts that are put on a machine are tried by the tests as they stand here, read from their folder: a change to
// one of them must run the tests again, which the build would not know otherwise.
tasks.test {
    // Keep unit tests offline even after a real release public key is embedded; dedicated tests inject their own env.
    environment("HERMOD_OFFLINE", "1")
    inputs.dir("src/main/dist")
    // The program is tried too as it is built, with its start scripts.
    dependsOn(tasks.installDist)
    systemProperty("hermod.dist", layout.buildDirectory.dir("install/hermod-node").get().asFile.path)
    inputs.dir(hermodScript.map { it.outputDir!! })
    // A test that needs a real tool is passed over while the tool is not named. When one is named, or another one,
    // the tests are run again: without this the build took them for done and showed the result of the time before.
    val switches = listOf("HERMOD_TEST_NATS", "HERMOD_TEST_NATS_SERVER", "HERMOD_TEST_RESTIC", "HERMOD_TEST_SYNCTHING", "HERMOD_TEST_SOCAT", "HERMOD_TEST_MPV", "HERMOD_TEST_JAVA", "HERMOD_STRESS")
    switches.forEach { inputs.property(it, System.getenv(it) ?: "") }

    // These tests are nearly all of the build's time: twenty minutes one after the other, and under one for all the
    // rest. They go one class at a time all the same, because many of them wait real seconds for something, and on a
    // machine that runs several at a time such a test is late. Measured on sixteen threads, ./gradlew build: one at
    // a time 23 minutes, and it passes; four at a time 9 minutes, and one run of two failed; eight at a time 7
    // minutes, and two runs of four failed, a different test each time. What makes a release quick is below: parts,
    // each on a machine of its own. -PtestForks=4 runs four classes at a time for whoever wants to try.
    maxParallelForks = ((findProperty("testForks") as String?) ?: "1").toInt()

    // And in parts, for a CI that gives each part a machine of its own: -Pshards=14 -Pshard=3 runs the third of fourteen.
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

// Shows the parts: which classes each has, and about how long it takes. -Pshards=14 unless another number is given.
tasks.register("testParts") {
    dependsOn(tasks.testClasses)
    doLast {
        val time = testTimes()
        val parts = testParts(((findProperty("shards") as String?) ?: "14").toInt())
        parts.forEachIndexed { i, cs -> println("part ${i + 1}: ${cs.size} classes, about ${cs.sumOf { time(it) }} s") ; cs.forEach { println("  $it") } }
        println("${parts.sumOf { it.size }} classes in ${parts.size} parts")
    }
}
