plugins {
    id("fabric-loom")
    id("com.diffplug.spotless")
    id("wdl.java-conventions")
    id("wdl.nullness-conventions")
    id("info.solidsoft.pitest") version "1.19.0"
}

// Spotless is applied here per-subproject rather than via the build-logic convention plugin: loaded from the included
// build, its Eclipse JDT formatter fails intermittently (InvocationTargetException) under the configuration cache +
// build cache + parallel execution.
spotless {
    java {
        target("src/**/*.java")
        eclipse("4.40").configFile(rootProject.file("config/spotless/eclipse-formatter.prefs"))
        trimTrailingWhitespace()
        endWithNewline()
    }
}

// Scope is a fail-closed ALLOWLIST, never a package glob. A glob would auto-enroll every future IO/session class the
// moment it lands.
pitest {
    pitestVersion = "1.30.2"
    junit5PluginVersion = "1.2.3" // required: the tests run on the JUnit Platform

    // PIT matches Outer$Inner through the glob Outer$*, never through Outer.
    targetClasses.set(listOf(
        "world.thearchive.wdl.core.CaptureController",
        "world.thearchive.wdl.core.CaptureOrder",
        "world.thearchive.wdl.core.CaptureToggles",
        "world.thearchive.wdl.core.ContainerAssociation",
        "world.thearchive.wdl.core.CrafterSlots",
        "world.thearchive.wdl.core.EntityMenuCapability",
        "world.thearchive.wdl.core.MapManifest",
        "world.thearchive.wdl.core.MapHash",
        "world.thearchive.wdl.core.RecapturePolicy",
        "world.thearchive.wdl.core.RegionMath",
        "world.thearchive.wdl.core.WdlConfig",
        "world.thearchive.wdl.core.FlushPolicy",
        "world.thearchive.wdl.core.CaptureStatus",
        "world.thearchive.wdl.core.SendRangeEstimator",
        "world.thearchive.wdl.core.CoveredChunkIndex",
        "world.thearchive.wdl.core.SendRangeSampler",
        "world.thearchive.wdl.core.ChunkRectangleReducer",
        "world.thearchive.wdl.core.ReadyLatch",
        "world.thearchive.wdl.core.RegionChunkScan",
        "world.thearchive.wdl.core.OpenClickIntent",
        "world.thearchive.wdl.core.SkippedContainers",
        "world.thearchive.wdl.core.OutlineClassifier",
        "world.thearchive.wdl.core.SavedChunkIndex",
        "world.thearchive.wdl.core.SpectatorCrosshairFallback",
        "world.thearchive.wdl.core.VoidChunkPolicy",
        "world.thearchive.wdl.core.WorldOutputConfig",
        "world.thearchive.wdl.core.EntityStreamEvent",
        "world.thearchive.wdl.core.EntityStreamQueue",
        "world.thearchive.wdl.core.RemovalRules",
        "world.thearchive.wdl.core.DroppedEntities",
        "world.thearchive.wdl.core.RemovalPoll",
        "world.thearchive.wdl.core.EntityBudget",
        "world.thearchive.wdl.core.PlayerEntityIds",
        "world.thearchive.wdl.core.PickupAdjacency",
        "world.thearchive.wdl.core.CountedGameTime",
        "world.thearchive.wdl.core.ItemCounts",
        "world.thearchive.wdl.core.ItemFacts",
        "world.thearchive.wdl.core.ItemMarks",
        "world.thearchive.wdl.core.MergeMatch",
        "world.thearchive.wdl.core.HopperArea",
        "world.thearchive.wdl.core.HopperRule",
        "world.thearchive.wdl.core.HopperCarts",
        "world.thearchive.wdl.core.StayPut",
        "world.thearchive.wdl.core.RidingGraph",
        "world.thearchive.wdl.core.browse.DatedSuffix",
        "world.thearchive.wdl.core.browse.DownloadCatalog",
        "world.thearchive.wdl.core.browse.DownloadFolders",
        "world.thearchive.wdl.core.browse.ResumeVersion",
        "world.thearchive.wdl.core.browse.SinglePlayerTaint",
        "world.thearchive.wdl.core.browse.TargetResolver",
        "world.thearchive.wdl.core.export.FinalizeOutputs",
        "world.thearchive.wdl.core.export.FolderUnzipper",
        "world.thearchive.wdl.core.export.FolderZipper",
        "world.thearchive.wdl.core.export.RestoreOperation",
        "world.thearchive.wdl.core.export.RestoreSource",
        "world.thearchive.wdl.core.export.SaveWalk",
        "world.thearchive.wdl.core.export.SessionLock",
        "world.thearchive.wdl.core.export.ZipName",
        "world.thearchive.wdl.core.report.DownloadReportFormatter",
        "world.thearchive.wdl.core.report.SaveChunks",
        "world.thearchive.wdl.core.report.Json",
        "world.thearchive.wdl.core.report.DownloadCountsBuilder",
        "world.thearchive.wdl.core.report.DownloadReportLog",
        "world.thearchive.wdl.core.report.DownloadReportStore",
        "world.thearchive.wdl.core.report.ReportText",
        "world.thearchive.wdl.core.report.StrictReportReader",
        "world.thearchive.wdl.core.report.WorldIconWriter",
        "world.thearchive.wdl.adapter.CapturedBlockField",
        "world.thearchive.wdl.adapter.ChunkFlushPlan",
        "world.thearchive.wdl.adapter.ChunkMerge",
        "world.thearchive.wdl.adapter.ContainerMerge",
        "world.thearchive.wdl.adapter.ContentsSignal",
        "world.thearchive.wdl.adapter.EntityMerge",
        "world.thearchive.wdl.adapter.EntityContainerMerge",
        "world.thearchive.wdl.adapter.EntityTreeWalk",
        "world.thearchive.wdl.adapter.MapIdRemap",
        "world.thearchive.wdl.adapter.MapIdCollector",
        "world.thearchive.wdl.adapter.ItemLocationScrub",
        "world.thearchive.wdl.adapter.MerchantOfferCapture",
        "world.thearchive.wdl.adapter.BookshelfSlots",
        "world.thearchive.wdl.adapter.ItemTreeWalk",
        "world.thearchive.wdl.adapter.MerchantOfferScrub",
        "world.thearchive.wdl.adapter.NbtMerge",
        "world.thearchive.wdl.adapter.PlayerProgressSerializer",
        "world.thearchive.wdl.adapter.PlayerTag",
        "world.thearchive.wdl.adapter.RecoveredEntityContent",
        "world.thearchive.wdl.adapter.RecoveredScan",
        "world.thearchive.wdl.adapter.VanillaDimensions",
        "world.thearchive.wdl.adapter.SingleplayerId",
        "world.thearchive.wdl.adapter.impl.NaturalEquipment",
        "world.thearchive.wdl.adapter.impl.PlayerIdRewrite",
        "world.thearchive.wdl.adapter.impl.ItemKeys",
        "world.thearchive.wdl.adapter.impl.DespawningMobs",
    ).flatMap { listOf(it, "$it\$*") })

    // This is NOT the plugin default, which mirrors targetClasses. The *Test suffix is load-bearing, not decoration:
    // PIT loads every non-abstract class this glob matches to discover its test units, and a bare
    // world.thearchive.wdl.* also matches production classes. A production class that names a compile-only type (the
    // compat/ bindings name JourneyMap API types absent at test runtime) then throws NoClassDefFoundError during
    // discovery, which PIT counts as a non-green baseline and aborts the whole run. Anchoring on *Test keeps the
    // discovery set to actual test classes (all of ours end in Test; no production class does).
    targetTests.set(listOf("world.thearchive.wdl.*Test"))

    // A name glob hits that name in every enrolled class, so each name's reason must hold for every enrolled class
    // that declares it, and PitestAllowlistEnrollmentTest fails when any other enrolled class declares one. Never
    // widen this to swallow a real survivor; strengthen the covering test instead. floorSliceSize, declared only by
    // RecapturePolicy: the empty-hot-set guard (hotCount <= 0) is equivalent under ConditionalsBoundary because the
    // ceil-division fall-through already yields 0 at hotCount == 0. addDiscInto, declared only by CoveredChunkIndex:
    // flipping either centerX + dx or centerZ + dz to a subtraction under MathMutator is equivalent, because dx and dz
    // each range over the symmetric interval from negative radius to radius and the inclusion test
    // dx * dx + dz * dz <= radiusSquared is unchanged by negating either offset, so the double loop assembles the
    // identical final chunk set either way. hashCode, declared by ItemKeys.Key and by RestoreOperation's private
    // Signature: nothing hashes either (a Signature is only compared with equals), so a changed hash changes no
    // result.
    excludedMethods.set(listOf("floorSliceSize", "addDiscInto", "hashCode"))

    outputFormats.set(listOf("HTML", "XML"))
    timestampedReports = false

    // Ratchet gate: fail the build on any survivor. A new survivor is triaged (killed, suppressed with a reason, or
    // rewritten away) rather than absorbed by lowering this; never lower it to swallow one, and never widen it past the
    // run-to-run variance the gated runs show.
    mutationThreshold = 100

    threads.set(providers.gradleProperty("pitestThreads").map { it.toInt() }.orElse(4))
}

// Nothing reads common's jar: the loaders compile its sources into their own jars.
tasks.remapJar { enabled = false }

val commonJava = configurations.create("commonJava") {
    isCanBeConsumed = true
    isCanBeResolved = false
}
val commonResources = configurations.create("commonResources") {
    isCanBeConsumed = true
    isCanBeResolved = false
}
artifacts {
    add("commonJava", file("src/main/java"))
    add("commonResources", file("src/main/resources"))
}

// checkCoreImports is a fail-closed ALLOWLIST, not a net.minecraft denylist: an MC-bundled library (com.mojang, gson,
// netty, joml, slf4j) compiles clean under both compileJava and the checkCoreJava8 floor compile (--release 8 accepts
// newer classfiles on the classpath), yet its presence and version vary per band, so it must not creep into core. The
// lang fidelity check holds the translation issue form to the enrolled locale set, and that form sits above this module
// where no task consumes it. Without it declared here the test task is UP-TO-DATE on a form-only edit, so the drift the
// check exists to catch passes locally without the check ever running.
tasks.test {
    inputs.file(rootProject.layout.projectDirectory.file(".github/ISSUE_TEMPLATE/5-translation.yml"))
        .withPropertyName("translationForm")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}

val checkCoreImports = tasks.register("checkCoreImports") {
    group = "verification"
    description = "Fails if core/ imports anything outside the allowlisted prefixes"
    val allowedPrefixes = listOf("java.", "it.unimi.dsi.fastutil.", "org.jspecify.", "world.thearchive.wdl.core.")
    val coreFiles = layout.projectDirectory.dir("src/main/java/world/thearchive/wdl/core")
        .asFileTree.matching { include("**/*.java") }
    // Capture a plain File as a local here, not projectDir inside doLast: a Project accessor read
    // at execution time is a script-object reference the configuration cache cannot serialize.
    val baseDir = layout.projectDirectory.asFile
    inputs.property("allowedPrefixes", allowedPrefixes)
    inputs.files(coreFiles)
    doLast {
        val offenders = coreFiles.files.flatMap { file ->
            file.readLines().mapNotNull { line ->
                val trimmed = line.trim()
                if (!trimmed.startsWith("import ")) {
                    return@mapNotNull null
                }
                val imported = trimmed.removePrefix("import ").removePrefix("static ").trimStart().removeSuffix(";")
                if (allowedPrefixes.none { imported.startsWith(it) }) {
                    "  - ${file.relativeTo(baseDir)}: import $imported"
                } else {
                    null
                }
            }
        }
        if (offenders.isNotEmpty()) {
            throw GradleException(
                "core invariant violated. core/ may import only ${allowedPrefixes.joinToString()} but found:\n" +
                    offenders.joinToString("\n")
            )
        }
    }
}
// core/ is cherry-picked byte-identical to the deep (<=1.16) bands, which run on Java 8, so it must use no Java 9+
// language feature (record, var, pattern instanceof, switch expression) or JDK API (List.of, Optional.isEmpty,
// Stream.toList). A band above Java 8 would accept those silently at its own --release, so there this recompiles core
// under --release 8, which (unlike source/target compatibility) restricts the visible JDK API as well as the bytecode
// version. A Java 8 band's main compile is already at release 8.
val checkCoreJava8 = tasks.register<JavaCompile>("checkCoreJava8") {
    group = "verification"
    description = "Fails if core/ uses any construct unavailable on the Java 8 floor"
    source = fileTree("src/main/java/world/thearchive/wdl/core") { include("**/*.java") }
    classpath = sourceSets["main"].compileClasspath
    destinationDirectory = layout.buildDirectory.dir("core-java8-check")
    options.release = 8
    options.compilerArgs.add("-Xlint:-options")
}
val checkPlugBand = tasks.register("checkPlugBand") {
    group = "verification"
    description = "Fails if the plug's BAND_FLOOR is above the targeted minecraft_version"
    // Two traps here: a top-level val is a script-object field the configuration cache cannot serialize (so keep this
    // local, captured by value in doLast), and bare property() would bind to the task receiver (Task.property cannot
    // see project properties), so go through providers.gradleProperty.
    val minecraftVersion = providers.gradleProperty("minecraft_version").get()
    val adapterSource = layout.projectDirectory
        .file("src/main/java/world/thearchive/wdl/adapter/impl/VersionAdapterImpl.java")
    inputs.property("minecraftVersion", minecraftVersion)
    inputs.file(adapterSource)
    doLast {
        val floor = Regex("BAND_FLOOR\\s*=\\s*\"([^\"]+)\"")
            .find(adapterSource.asFile.readText())?.groupValues?.get(1)
            ?: throw GradleException("VersionAdapterImpl.BAND_FLOOR not found; the plug declares no band")
        // Numeric per-component compare; lexical is wrong ("1.21.4" sorts above "1.21.10" as strings).
        val target = minecraftVersion.split(".").map(String::toInt)
        val base = floor.split(".").map(String::toInt)
        for (i in 0 until maxOf(target.size, base.size)) {
            val targetPart = target.getOrElse(i) { 0 }
            val floorPart = base.getOrElse(i) { 0 }
            if (targetPart != floorPart) {
                if (targetPart < floorPart) {
                    throw GradleException(
                        "plug band mismatch: minecraft_version=$minecraftVersion predates the plug's " +
                            "BAND_FLOOR=$floor (a plug must not land on a branch whose version predates its band)"
                    )
                }
                break
            }
        }
    }
}
// CI installs java_test_version while Gradle resolves the toolchain that runs the tests, and nothing else makes the two
// agree.
val checkJavaVersion = tasks.register("checkJavaVersion") {
    group = "verification"
    description = "Fails if java_test_version's major disagrees with the toolchain that runs the tests"
    val toolchainVersion = providers.gradleProperty("java_toolchain_version").orNull
        ?: providers.gradleProperty("java_version").get()
    val testVersion = providers.gradleProperty("java_test_version").get()
    inputs.property("toolchainVersion", toolchainVersion)
    inputs.property("testVersion", testVersion)
    doLast {
        // takeWhile, not substringBefore('.'), because setup-java accepts an early-access value like 25-ea that has no
        // dot to split on.
        val testMajor = testVersion.takeWhile { it.isDigit() }
        if (testMajor != toolchainVersion) {
            throw GradleException(
                "test JDK mismatch: java_test_version=$testVersion (major $testMajor) but the toolchain that runs " +
                    "the tests is Java $toolchainVersion; CI and Gradle would test on different JDKs"
            )
        }
    }
}

// A path equal to the parent's is inherited and a path equal to dev's is not this band's divergence, so neither is
// drift; only a path differing from both must be registered.
val checkBandDivergence = tasks.register("checkBandDivergence") {
    group = "verification"
    description = "Fails if config/band-divergence.txt disagrees with the tree: a pattern without a reason, " +
        "an unregistered divergence from the mint parent, a stale pattern, or a core/ divergence"
    // Resolved at configuration time to plain Files, so doLast reads no project accessor the configuration cache would
    // reject.
    val registryFile = rootProject.file("config/band-divergence.txt")
    val repoDir = rootProject.layout.projectDirectory.asFile
    val mintParent = providers.gradleProperty("mint_parent").orNull?.trim().orEmpty()
    inputs.file(registryFile)
    inputs.property("mintParent", mintParent)
    // Makes this task wait for a clean earlier in the command. Not an output, because Gradle could then skip the check
    // as up to date after a change in git, which no input covers.
    localState.register(temporaryDir)
    doLast {
        val lines = registryFile.readLines()
        val unreasoned = lines.mapIndexedNotNull { index, raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) {
                return@mapIndexedNotNull null
            }
            val above = if (index > 0) lines[index - 1].trim() else ""
            // The reason must carry text, not a bare # that names nothing.
            if (above.startsWith("#") && above.drop(1).isNotBlank()) null else "  - line ${index + 1}: $line"
        }
        if (unreasoned.isNotEmpty()) {
            throw GradleException(
                "config/band-divergence.txt requires a # reason directly above every path pattern; missing for:\n" +
                    unreasoned.joinToString("\n")
            )
        }
        if (mintParent.isEmpty()) {
            logger.lifecycle(
                "checkBandDivergence: no mint_parent declared, so only the reason rule ran (a band names " +
                    "its parent in the mint chain in gradle.properties; dev names none)"
            )
            return@doLast
        }

        // stdin comes from a file rather than a pipe so a long path list cannot deadlock against git's output.
        fun git(stdin: File?, vararg args: String): Pair<Int, String> {
            val builder = ProcessBuilder(listOf("git") + args).directory(repoDir)
                .redirectError(ProcessBuilder.Redirect.INHERIT)
            if (stdin != null) builder.redirectInput(stdin) else builder.redirectInput(ProcessBuilder.Redirect.PIPE)
            val process = builder.start()
            if (stdin == null) process.outputStream.close()
            val out = process.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            return process.waitFor() to out
        }
        fun resolve(name: String): Pair<String, String> {
            for (ref in listOf("refs/heads/$name", "refs/remotes/origin/$name")) {
                val (code, out) = git(null, "rev-parse", "--verify", "-q", "$ref^{commit}")
                if (code == 0) return ref to out.trim()
            }
            throw GradleException(
                "checkBandDivergence: no ref named $name (neither refs/heads/$name nor refs/remotes/origin/$name); " +
                    "fetch it with: git fetch --no-tags --depth=1 origin +refs/heads/$name:refs/remotes/origin/$name"
            )
        }
        val excludedPaths = setOf("gradle.properties", "config/band-divergence.txt")
        val plugPrefix = "common/src/main/java/world/thearchive/wdl/adapter/impl/"
        val corePrefix = "common/src/main/java/world/thearchive/wdl/core/"
        fun isShared(path: String) = path !in excludedPaths && !path.startsWith(plugPrefix)
        // Renames are split (--no-renames) so each side registers on its own and the two-field parse holds.
        fun diffAgainst(sha: String): Map<String, String> {
            val (code, out) = git(null, "diff", "--no-renames", "--name-status", "-z", sha)
            if (code != 0) throw GradleException("checkBandDivergence: git diff against $sha exited $code")
            val fields = out.split('\u0000').filter { it.isNotEmpty() }
            return fields.chunked(2).filter { it.size == 2 && isShared(it[1]) }.associate { it[1] to it[0] }
        }

        val (parentRef, parentSha) = resolve(mintParent)
        val (devRef, devSha) = resolve("dev")
        val parentDiff = diffAgainst(parentSha)
        val devDiff = diffAgainst(devSha)
        val allPaths = (parentDiff.keys + devDiff.keys).sorted()

        // check-ignore -v -z prints source, line, pattern and path per input path, the first three empty for a
        // path nothing matches. Only a non-negated match sourced from the register counts; a .gitignore or
        // info/exclude match on the same path outranks the register and hides it, so such a path reads as drift
        // and its pattern as stale.
        val credit = mutableMapOf<String, Int>()
        if (allPaths.isNotEmpty()) {
            val pathList = File(temporaryDir, "paths").apply { writeText(allPaths.joinToString("\u0000")) }
            val (code, out) = git(
                pathList, "-c", "core.excludesFile=${registryFile.absolutePath}",
                "check-ignore", "--no-index", "-v", "-z", "--non-matching", "--stdin"
            )
            if (code != 0 && code != 1) throw GradleException("checkBandDivergence: git check-ignore exited $code")
            out.split('\u0000').chunked(4).filter { it.size == 4 }.forEach { (source, line, pattern, path) ->
                if (source == registryFile.absolutePath && !pattern.startsWith("!")) credit[path] = line.toInt()
            }
        }

        val drift = parentDiff.keys.filter { it in devDiff && it !in credit && !it.startsWith(corePrefix) }.sorted()
        val coreDrift = parentDiff.keys.filter { it.startsWith(corePrefix) }.sorted()
        val coreRegistered = credit.keys.filter { it.startsWith(corePrefix) }.sorted()
        val patternLines = lines.indices.filter { lines[it].trim().let { l -> l.isNotEmpty() && !l.startsWith("#") } }
            .map { it + 1 }
        val liveLines = credit.filterKeys { it in devDiff }.values.toSet()
        val stale = patternLines.filter { it !in liveLines }

        val report = StringBuilder()
        if (drift.isNotEmpty()) {
            report.append("  shared paths differing from both, with no pattern (register with a reason, or propagate the fix):\n")
            drift.forEach { report.append("    ${parentDiff[it]} $it\n") }
        }
        if (stale.isNotEmpty()) {
            report.append("  patterns no path differing from dev credits (drop the stale entry):\n")
            stale.forEach { report.append("    line $it: ${lines[it - 1].trim()}\n") }
        }
        if (coreDrift.isNotEmpty()) {
            report.append("  core/ main sources differing from the mint parent (a defect to fix, never to register):\n")
            coreDrift.forEach { report.append("    ${parentDiff[it]} $it\n") }
        }
        if (coreRegistered.isNotEmpty()) {
            report.append("  patterns credited by a core/ main source (core/ is never registered):\n")
            coreRegistered.forEach { report.append("    line ${credit[it]}: $it\n") }
        }
        val baselines = "mint parent $mintParent = $parentRef at ${parentSha.take(9)}, dev = $devRef at ${devSha.take(9)}"
        if (report.isNotEmpty()) {
            throw GradleException("config/band-divergence.txt disagrees with the tree ($baselines):\n$report")
        }
        logger.lifecycle(
            "checkBandDivergence: ${parentDiff.size} shared paths differ from $mintParent and ${devDiff.size} from dev, " +
                "every divergence registered and every pattern live ($baselines)"
        )
    }
}

tasks.named("check") {
    dependsOn(checkCoreImports, checkPlugBand, checkJavaVersion, checkBandDivergence)
    if (providers.gradleProperty("java_version").get().toInt() > 8) {
        dependsOn(checkCoreJava8)
    }
}

repositories {
    maven("https://maven.parchmentmc.org") { content { includeGroup("org.parchmentmc.data") } }
    maven("https://api.modrinth.com/maven") { content { includeGroup("maven.modrinth") } }
    maven("https://jm.gserv.me/repository/maven-snapshots/") { content { includeGroup("info.journeymap") } }
    maven("https://maven.blamejared.com") { content { includeGroup("info.journeymap") } }
}

val parchmentMinecraft = providers.gradleProperty("parchment_minecraft_version")
val parchmentMappings = providers.gradleProperty("parchment_mappings_version")

dependencies {
    minecraft("com.mojang:minecraft:${property("minecraft_version")}")
    mappings(loom.layered {
        officialMojangMappings()
        if (parchmentMinecraft.isPresent && parchmentMappings.isPresent) {
            parchment("org.parchmentmc.data:parchment-${parchmentMinecraft.get()}:${parchmentMappings.get()}@zip")
        }
    })
    compileOnly("net.fabricmc:fabric-loader:${property("fabric_loader_version")}")
    testCompileOnly("net.fabricmc:fabric-loader:${property("fabric_loader_version")}")

    // common is Mojmap here, so it needs a flavor that names Minecraft's classes in Mojmap.
    // XaeroPlus publishes no separate +neoforge-1.20.1 file.
    compileOnly("maven.modrinth:xaeroplus:${property("xaeroplus_version")}+forge-${property("minecraft_version")}")

    // The 1.20-1.9 stem (see gradle.properties) publishes no -neoforge-SNAPSHOT flavor, so common pulls the
    // loader-suffixless -SNAPSHOT flavor.
    compileOnly("info.journeymap:journeymap-api:${property("journeymap_api_coordinate")}-SNAPSHOT")
    compileOnly("info.journeymap:journeymap-api-common:${property("journeymap_api_v2_coordinate")}")
}
