import java.util.zip.ZipInputStream
import org.objectweb.asm.AnnotationVisitor
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.FieldVisitor
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import org.objectweb.asm.TypePath
import wdl.buildlogic.LoaderEra
import wdl.buildlogic.registerCheckLoaderFloor
import wdl.buildlogic.registerDeriveLoaderFloor
import wdl.buildlogic.registerVerifyProductionJar
import xyz.wagyourtail.unimined.mapping.Namespace

plugins {
    alias(libs.plugins.unimined)
    alias(libs.plugins.mod.publish.plugin)
    id("com.diffplug.spotless")
    id("wdl.java-conventions")
    id("wdl.nullness-conventions")
}

base {
    archivesName.set("${property("mod_archives_base")}-forge")
}

spotless {
    java {
        target("src/**/*.java")
        eclipse("4.40").configFile(rootProject.file("config/spotless/eclipse-formatter.prefs"))
        trimTrailingWhitespace()
        endWithNewline()
    }
}

repositories {
    maven("https://maven.blamejared.com") { content { includeGroup("info.journeymap") } }
    maven("https://maven.minecraftforge.net/") { content { includeGroup("de.oceanlabs.mcp") } }
}

val minecraftVersion = providers.gradleProperty("minecraft_version").get()
val mcpMappingsChannel = providers.gradleProperty("mcp_mappings_channel").get()
val mcpMappingsVersion = providers.gradleProperty("mcp_mappings_version").get()
val forgeVersion = providers.gradleProperty("forge_version").get()

// ci.yml wipes .gradle/unimined before its retry; by default Unimined caches in the Gradle user home instead.
unimined.useGlobalCache = false
unimined.minecraft {
    version = minecraftVersion
    mappings {
        searge()
        mcp(mcpMappingsChannel, mcpMappingsVersion)
    }
    minecraftForge {
        loader(forgeVersion)
    }
}

// This configuration pins the same underlying artifact Unimined's searge() mapping itself resolves,
// de.oceanlabs.mcp:mcp_config for this band's exact Minecraft version.
val seargeOracle: Configuration = configurations.create("seargeOracle") { isTransitive = false }

// This band's joined.tsrg parses to exactly these counts under a correct TSRG reader: 3344 class lines, and 20379
// distinct searge member ids (10695 field_* and 9684 func_*).
val seargeOracleClasses = 3344
val seargeOracleMembers = 20379

dependencies {
    seargeOracle("de.oceanlabs.mcp:mcp_config:$minecraftVersion@zip")
}

// joined.tsrg maps obfuscated names to real names class-by-class: a class line ("<obf> <realClass>") introduces
// a block of tab-indented member lines below it, each "<obf> <srgField>" for a field or "<obf> <desc> <srgMethod>"
// for a method, so a member's searge id is always its line's last token. Below the Mojmap floor a class's dev
// (MCP) name already equals its real (searge) name (no separate class-renaming layer), so the class column
// itself is a valid, self-contained oracle of real net/minecraft class names too.
abstract class ExtractSeargeOracle : DefaultTask() {
    @get:InputFiles
    abstract val mcpConfigZip: ConfigurableFileCollection

    @get:OutputFile
    abstract val joinedTsrg: RegularFileProperty

    @TaskAction
    fun extract() {
        val zip = mcpConfigZip.singleFile
        val out = joinedTsrg.get().asFile
        out.parentFile.mkdirs()
        ZipInputStream(zip.inputStream().buffered()).use { zin ->
            var entry = zin.nextEntry
            while (entry != null) {
                if (entry.name == "config/joined.tsrg") {
                    out.outputStream().buffered().use { zin.copyTo(it) }
                    logger.lifecycle("searge oracle: extracted config/joined.tsrg from ${zip.name} -> ${out.path}")
                    return
                }
                entry = zin.nextEntry
            }
        }
        throw GradleException("config/joined.tsrg not found in ${zip.name}")
    }
}

val extractSeargeOracle = tasks.register<ExtractSeargeOracle>("extractSeargeOracle") {
    group = "verification"
    description = "Extracts config/joined.tsrg (the 1.12.2 searge oracle) from the pinned mcp_config zip to a stable build/ path."
    mcpConfigZip.from(seargeOracle)
    joinedTsrg.set(layout.buildDirectory.file("searge-oracle/joined.tsrg"))
}

sourceSets {
    create("reobftest")
}

dependencies {
    compileOnly("info.journeymap:journeymap-api-forge:${property("journeymap_api_v2_coordinate")}")
}

// Scoped to compileJava only (never configureEach), so the isolated reobftest compile never picks up common's source
// too.
tasks.named<JavaCompile>("compileJava") {
    source(rootDir.resolve("common/src/main/java"))
    // This compile source-merges the whole of common, and javac prints only the first hundred errors.
    options.compilerArgs.add("-Xmaxerrs")
    options.compilerArgs.add("100000")
}

tasks.named<ProcessResources>("processResources") {
    from(rootDir.resolve("common/src/main/resources"))
    val tokens = mapOf(
        "version" to version.toString(),
        "modrinth_id" to project.property("modrinth_id") as String,
    )
    // Gradle does not track the values expand() fills in, so without this line a changed token leaves stale resources.
    inputs.properties(tokens)
    filesMatching("mcmod.info") { expand(tokens) }
    filesMatching("wdl-publishing.properties") { expand(tokens) }
}

abstract class ConvertLangToProperties : DefaultTask() {
    @get:InputDirectory abstract val jsonDir: DirectoryProperty
    @get:OutputDirectory abstract val outDir: DirectoryProperty

    @TaskAction fun convert() {
        val out = outDir.get().asFile
        out.deleteRecursively(); out.mkdirs()
        jsonDir.get().asFile.listFiles { f -> f.extension == "json" }?.sortedBy { it.name }?.forEach { json ->
            @Suppress("UNCHECKED_CAST")
            val map = groovy.json.JsonSlurper().parse(json) as Map<String, Any?>
            val lang = out.resolve(json.nameWithoutExtension + ".lang")
            lang.bufferedWriter(Charsets.UTF_8).use { w ->
                map.toSortedMap().forEach { (k, v) ->
                    w.write("$k=${v.toString().replace("\n", " ")}"); w.write("\n")
                }
            }
        }
    }
}

val convertLang = tasks.register<ConvertLangToProperties>("convertLang") {
    group = "build"
    description = "Converts the JSON lang catalog to 1.12.2 .lang (key=value) for the ship jar."
    jsonDir.set(rootProject.layout.projectDirectory.dir("common/src/main/resources/assets/wdl/lang"))
    outDir.set(layout.buildDirectory.dir("generated-lang/assets/wdl/lang"))
}

val reobfFixtureJar = tasks.register<Jar>("reobfFixtureJar") {
    group = "build"
    description = "Packages the reobftest fixtures: offenders each arm of the searge scan must flag, and a real searge id it must leave unflagged."
    archiveBaseName.set("reobftest-fixture")
    destinationDirectory.set(layout.buildDirectory.dir("reobf"))
    from(sourceSets["reobftest"].output)
}

// Out of build/libs, where CI uploads every jar but the -dev and -sources ones: this intermediate would pass for the
// mod.
tasks.named<Jar>("remapJar") {
    archiveClassifier.set("searge")
    destinationDirectory.set(layout.buildDirectory.dir("intermediates"))
}

// The shipped Forge jar must be the reobf'd, searge-named artifact. The one resource it packages differently from
// processResources' own output is the lang directory: MC 1.12.2 loads .lang, so the source lang JSON is excluded
// here and convertLang's converted .lang output takes its place. Ship the license inside the jar: GPL-3.0 section 4,
// which LGPL-3.0 incorporates, asks that every recipient get a copy of the License with the Program, and a mod jar
// travels on its own far from any listing page (modpacks, mirrors, a copied mods/ folder).
val licenseTexts = listOf(rootDir.resolve("LICENSE"), rootDir.resolve("GPL-3.0.txt"))

val modJar = tasks.register<Jar>("modJar") {
    group = "build"
    description = "Assembles the shippable Forge mod jar: Unimined's native reobf'd (searge) classes + resources."
    dependsOn("remapJar")
    dependsOn(convertLang)
    archiveBaseName.set("${project.property("mod_archives_base")}-forge")
    from(zipTree(tasks.named<Jar>("remapJar").flatMap { it.archiveFile })) {
        exclude("META-INF/MANIFEST.MF")
        exclude("assets/wdl/lang/*.json")
    }
    from(convertLang.map { it.outputs.files.singleFile }) {
        into("assets/wdl/lang")
    }
    from(licenseTexts) { into("META-INF") }
}

tasks.named<Jar>("jar") {
    archiveClassifier.set("dev")
}

tasks.named("assemble") {
    dependsOn(modJar)
}

// The @Nullable's own descriptor is org.jspecify.*, never net/minecraft, so the load-bearing name is in the annotated
// member's descriptor or generic signature.
abstract class CheckSeargeSurface : DefaultTask() {
    @get:InputFile
    abstract val jarToScan: RegularFileProperty

    @get:InputFile
    abstract val seargeOracleFile: RegularFileProperty

    // The pinned counts tie the parse to this band's file and to a correct reader, which the scan's verdicts do not: a
    // reader that keeps too much flags nothing more, one that keeps too little shows only where it drops a name a
    // scanned jar carries, as offenders that blame the jar or the fixtures rather than the reader, and another
    // version's file gives the fixtures the same verdicts, since it lacks their bogus names too and holds their real
    // id. They are checked in the parse so that every consumer of the oracle validates it.
    @get:Input
    abstract val expectedOracleClasses: Property<Int>

    @get:Input
    abstract val expectedOracleMembers: Property<Int>

    @get:Input
    abstract val expectedOffenders: SetProperty<String>

    init {
        expectedOffenders.convention(emptySet())
    }

    // A member of this task class rather than a script-level function: a script-level helper closes over the implicit
    // script instance, which turns a class that calls it into a non-static inner class Gradle's task instantiator
    // refuses to construct.
    private class SeargeOracle(val classes: Set<String>, val members: Set<String>)

    private fun parseSeargeOracle(tsrg: File): SeargeOracle {
        val classes = HashSet<String>()
        val members = HashSet<String>()
        tsrg.forEachLine { line ->
            if (line.isEmpty()) {
                return@forEachLine
            }
            if (line[0] == '\t') {
                val srg = line.trim().substringAfterLast(' ')
                if (srg.startsWith("field_") || srg.startsWith("func_")) {
                    members.add(srg)
                }
            } else {
                val parts = line.split(' ')
                if (parts.size == 2) {
                    classes.add(parts[1])
                }
            }
        }
        val expectedClasses = expectedOracleClasses.get()
        val expectedMembers = expectedOracleMembers.get()
        if (classes.size != expectedClasses || members.size != expectedMembers) {
            throw GradleException(
                "$name: the searge oracle parsed to ${classes.size} class(es) and ${members.size} member id(s), "
                    + "but ${tsrg.name} for this band pins $expectedClasses and $expectedMembers. Another version's "
                    + "file misses them in either direction; with this band's file, too few means the reader is not "
                    + "reading this file's TSRG layout or columns (an SRG v1 reader, or a member line's obfuscated "
                    + "name read as its searge id); too many means it takes lines other than two-token class lines "
                    + "as classes or keeps names that are not searge ids."
            )
        }
        return SeargeOracle(classes, members)
    }

    @TaskAction
    fun check() {
        val oracle = parseSeargeOracle(seargeOracleFile.get().asFile)
        val mcName = Regex("net/minecraft/[A-Za-z0-9_/\$]+")
        val seargeLiteral = Regex("(?:field|func)_[0-9]+_[A-Za-z0-9_$]+")

        val parseFailures = LinkedHashMap<String, String>()
        val leaks = LinkedHashMap<String, String>()
        val badLiterals = LinkedHashMap<String, String>()
        var classes = 0
        var annotatedMembers = 0
        var literalsSeen = 0

        ZipInputStream(jarToScan.get().asFile.inputStream().buffered()).use { zin ->
            var entry = zin.nextEntry
            while (entry != null) {
                if (entry.name.endsWith(".class")) {
                    val bytes = zin.readBytes()
                    val annotated = ArrayList<Pair<String, String?>>()
                    val literals = ArrayList<String>()
                    var parsed = true
                    try {
                        ClassReader(bytes).accept(
                            object : ClassVisitor(Opcodes.ASM9) {
                                override fun visitField(
                                    access: Int,
                                    name: String,
                                    descriptor: String,
                                    signature: String?,
                                    value: Any?,
                                ): FieldVisitor {
                                    if (value is String && seargeLiteral.matches(value)) {
                                        literals.add(value)
                                    }
                                    return object : FieldVisitor(Opcodes.ASM9) {
                                        private var recorded = false

                                        override fun visitTypeAnnotation(
                                            typeRef: Int,
                                            typePath: TypePath?,
                                            annDesc: String,
                                            visible: Boolean,
                                        ): AnnotationVisitor? {
                                            if (!recorded) {
                                                annotated.add(descriptor to signature)
                                                recorded = true
                                            }
                                            return null
                                        }
                                    }
                                }

                                override fun visitMethod(
                                    access: Int,
                                    name: String,
                                    descriptor: String,
                                    signature: String?,
                                    exceptions: Array<String>?,
                                ): MethodVisitor = object : MethodVisitor(Opcodes.ASM9) {
                                    private var recorded = false

                                    override fun visitTypeAnnotation(
                                        typeRef: Int,
                                        typePath: TypePath?,
                                        annDesc: String,
                                        visible: Boolean,
                                    ): AnnotationVisitor? {
                                        if (!recorded) {
                                            annotated.add(descriptor to signature)
                                            recorded = true
                                        }
                                        return null
                                    }

                                    override fun visitLdcInsn(value: Any?) {
                                        if (value is String && seargeLiteral.matches(value)) {
                                            literals.add(value)
                                        }
                                    }
                                }
                            },
                            0,
                        )
                    } catch (t: Throwable) {
                        parseFailures["(a) ${entry.name}"] = "(a) ${entry.name} failed to parse: ${t.message}"
                        parsed = false
                    }
                    if (parsed) {
                        classes++
                        for ((descriptor, signature) in annotated) {
                            annotatedMembers++
                            for (text in listOfNotNull(descriptor, signature)) {
                                for (match in mcName.findAll(text)) {
                                    if (!oracle.classes.contains(match.value)) {
                                        leaks["(b) ${entry.name} ${match.value}"] =
                                            "(b) ${entry.name}: TYPE_USE-annotated member carries unknown " +
                                                "net/minecraft name ${match.value}"
                                    }
                                }
                            }
                        }
                        for (literal in literals) {
                            literalsSeen++
                            if (!oracle.members.contains(literal)) {
                                badLiterals["(c) ${entry.name} $literal"] =
                                    "(c) ${entry.name}: string literal \"$literal\" is not a valid searge member id"
                            }
                        }
                    }
                }
                entry = zin.nextEntry
            }
        }

        val found = parseFailures + leaks + badLiterals

        val scanned = jarToScan.get().asFile.name
        val expected = expectedOffenders.get()
        val differences = expected.filter { it !in found }.map { "expected but not found: $it" } +
            found.filterKeys { it !in expected }.values.map { "found but not expected: $it" }
        if (differences.isNotEmpty()) {
            throw GradleException(
                "$name: ${differences.size} difference(s) from the expected offenders in $scanned:\n"
                    + differences.joinToString("\n")
            )
        }
        if (expected.isEmpty()) {
            logger.lifecycle(
                "$name: $scanned healthy; $classes class(es) parsed (arm a); arm (b) scanned $annotatedMembers "
                    + "TYPE_USE-annotated member descriptor(s); arm (c) scanned $literalsSeen searge-shaped "
                    + "string constant(s), all resolved against the pinned oracle"
            )
        } else {
            logger.lifecycle(
                "$name: $scanned yields exactly the ${expected.size} expected offender(s):\n"
                    + found.values.joinToString("\n")
            )
        }
    }
}

val checkShipJar = tasks.register<CheckSeargeSurface>("checkShipJar") {
    group = "verification"
    description = "Fails if a shipped class fails to parse (arm a), a TYPE_USE-annotated member names an unknown net/minecraft class (arm b), or a searge-shaped string constant does not resolve in the pinned oracle (arm c)."
    dependsOn(modJar)
    jarToScan.set(modJar.flatMap { it.archiveFile })
    seargeOracleFile.set(extractSeargeOracle.flatMap { it.joinedTsrg })
    expectedOracleClasses.set(seargeOracleClasses)
    expectedOracleMembers.set(seargeOracleMembers)
}

// The scan of the fixtures must find exactly the expected offenders, at least one per arm, so an arm that goes silent,
// fires on other input or has its test inverted fails this task.
val checkReobfNegative = tasks.register<CheckSeargeSurface>("checkReobfNegative") {
    group = "verification"
    description = "Proves the three arms of the searge scan fire: fails unless the scan of the fixture jar finds exactly its expected arm (a), (b) and (c) offenders."
    dependsOn(reobfFixtureJar)
    jarToScan.set(reobfFixtureJar.flatMap { it.archiveFile })
    seargeOracleFile.set(extractSeargeOracle.flatMap { it.joinedTsrg })
    expectedOracleClasses.set(seargeOracleClasses)
    expectedOracleMembers.set(seargeOracleMembers)
    expectedOffenders.set(
        setOf(
            "(a) world/thearchive/wdl/reobftest/NotAClass.class",
            "(b) world/thearchive/wdl/reobftest/ReobfNegativeFixture.class net/minecraft/wdlfixture/AbsentFieldType",
            "(b) world/thearchive/wdl/reobftest/ReobfNegativeFixture.class net/minecraft/wdlfixture/AbsentReturnType",
            "(b) world/thearchive/wdl/reobftest/ReobfNegativeFixture.class "
                + "net/minecraft/wdlfixture/AbsentSignatureType",
            "(c) world/thearchive/wdl/reobftest/ReobfNegativeFixture.class field_00000000_zz",
            "(c) world/thearchive/wdl/reobftest/ReobfNegativeFixture.class func_00000000_zz",
        )
    )
}

// The Forge runtime floor is written twice and no compiler sees both: forge_version_min in gradle.properties is the
// band coordinate, and WdlForge's @Mod(dependencies = ...) is the string legacy FML actually enforces
// (FMLModContainer.bindMetadata takes dependencies off the annotation descriptor unless mcmod.info opts into
// useDependencyInformation, which this mod does not). An annotation value must be a compile-time constant, so the
// literal cannot read the property and the duplication is structural. Without this gate a bumped property changes
// nothing the loader sees, silently.
//
// A floor off an earlier band's Forge line agrees with forge_version_min yet enforces nothing, and one off a later line
// loads for nobody, so the floor is also ordered against forge_version, the build the jar compiles against, and pinned
// to its leading component. Forge's leading component tracks the Minecraft band, 14 here against 12 at 1.10.2 and 13 at
// 1.11.2, and nothing else in the build relates the two coordinates.
val checkForgeFloor = tasks.register("checkForgeFloor") {
    group = "verification"
    description = "Fails unless WdlForge's @Mod dependencies declares one Forge floor that equals forge_version_min, sits on forge_version's Forge line at or below it, and names the mod id Forge registers"
    val forgeVersionMin = providers.gradleProperty("forge_version_min").get()
    val forgeVersion = providers.gradleProperty("forge_version").get()
    val entrypointSource = layout.projectDirectory
        .file("src/main/java/world/thearchive/wdl/forge/WdlForge.java")
    inputs.property("forgeVersionMin", forgeVersionMin)
    inputs.property("forgeVersion", forgeVersion)
    inputs.file(entrypointSource)
    doLast {
        fun numericParts(key: String, value: String): List<Int> =
            value.split('.').map { part ->
                part.toIntOrNull()
                    ?: throw GradleException(
                        "$key is \"$value\", which is not a dotted numeric Forge version, so the declared floor "
                            + "cannot be ordered against the build the jar compiles against"
                    )
            }
        val minParts = numericParts("forge_version_min", forgeVersionMin)
        val provisionedParts = numericParts("forge_version", forgeVersion)
        if (minParts.first() > provisionedParts.first()) {
            throw GradleException(
                "Forge line mismatch: forge_version_min is $forgeVersionMin but the jar compiles against Forge "
                    + "$forgeVersion. Forge's leading component tracks the Minecraft band, so a jar that declares a "
                    + "floor on a later band's line loads on no build of this band's line, and a user on this band's "
                    + "Minecraft version gets MissingModsException."
            )
        }
        if (minParts.first() < provisionedParts.first()) {
            throw GradleException(
                "Forge line mismatch: forge_version_min is $forgeVersionMin but the jar compiles against Forge "
                    + "$forgeVersion. Forge's leading component tracks the Minecraft band, so a floor on an earlier "
                    + "band's line is met by every build of this band's line and enforces nothing."
            )
        }
        val floorOrdering = (0 until maxOf(minParts.size, provisionedParts.size))
            .map { i -> minParts.getOrElse(i) { 0 }.compareTo(provisionedParts.getOrElse(i) { 0 }) }
            .firstOrNull { it != 0 } ?: 0
        if (floorOrdering > 0) {
            throw GradleException(
                "Forge floor above the provisioned build: forge_version_min is $forgeVersionMin but the jar "
                    + "compiles against Forge $forgeVersion, so a jar that declares this floor demands a build newer "
                    + "than the one it was compiled against, and a user on that build, or on an older one for this "
                    + "Minecraft version, gets MissingModsException."
            )
        }
        // Raw file text, not the parsed annotation: a required-after entry inside a comment counts, and a second
        // Forge entry anywhere in this file reds the build rather than going unread.
        val forgeEntries = Regex("""required-after:([^@\s;]+)@\[([^,\]]+),""")
            .findAll(entrypointSource.asFile.readText())
            .filter { it.groupValues[1].equals("forge", ignoreCase = true) }
            .toList()
        if (forgeEntries.isEmpty()) {
            throw GradleException(
                "WdlForge declares no required-after Forge floor in its @Mod dependencies; legacy FML then "
                    + "enforces no Forge version at all"
            )
        }
        if (forgeEntries.size > 1) {
            throw GradleException(
                "WdlForge declares ${forgeEntries.size} required-after Forge floors in its @Mod dependencies "
                    + "(${forgeEntries.joinToString { it.value }}). Legacy FML enforces every entry it parses, so "
                    + "one this gate did not read can still stop the mod loading; declare exactly one."
            )
        }
        val entry = forgeEntries.single()
        val declaredId = entry.groupValues[1]
        val declared = entry.groupValues[2]
        if (declared != forgeVersionMin) {
            throw GradleException(
                "Forge floor mismatch: forge_version_min is $forgeVersionMin but WdlForge's @Mod dependencies "
                    + "declares $declared. The annotation is the one legacy FML enforces, so change both."
            )
        }
        // ForgeModContainer registers the literal "forge" at this band and the literal "Forge" at 1.10.2, so this
        // string is band-local, not a tidy.
        if (declaredId != "forge") {
            throw GradleException(
                "Forge mod id mismatch: WdlForge's @Mod dependencies names \"$declaredId\" but ForgeModContainer "
                    + "registers \"forge\" at this band. Loader.sortModList matches declared names against "
                    + "registered ids by String equality, so the mod does not load at all."
            )
        }
    }
}

// The band's Minecraft version is written twice and no compiler sees both: minecraft_version in gradle.properties is
// the coordinate the whole toolchain provisions against, and WdlForge's @Mod(acceptedMinecraftVersions = ...) is the
// range legacy FML enforces (mcmod.info has no field for it in this FML release). An annotation value must be a
// compile-time constant, so the literal cannot read the property. A mod re-pinned to a new band while this literal
// names the old one passes every other gate, then stops a real client from starting with it installed.
val checkAcceptedMinecraftVersions = tasks.register("checkAcceptedMinecraftVersions") {
    group = "verification"
    description = "Fails if WdlForge's @Mod acceptedMinecraftVersions does not name minecraft_version"
    val minecraftVersion = providers.gradleProperty("minecraft_version").get()
    val entrypointSource = layout.projectDirectory
        .file("src/main/java/world/thearchive/wdl/forge/WdlForge.java")
    inputs.property("minecraftVersion", minecraftVersion)
    inputs.file(entrypointSource)
    doLast {
        val declared = Regex("acceptedMinecraftVersions\\s*=\\s*\"([^\"]+)\"")
            .find(entrypointSource.asFile.readText())?.groupValues?.get(1)
            ?: throw GradleException(
                "WdlForge declares no acceptedMinecraftVersions in its @Mod annotation; legacy FML then accepts "
                    + "whichever Minecraft version is running, including ones whose save shape this plug cannot write"
            )
        val expected = "[$minecraftVersion]"
        if (declared != expected) {
            throw GradleException(
                "Accepted-version mismatch: minecraft_version is $minecraftVersion so the annotation must read "
                    + "$expected but WdlForge declares $declared; a range without the running version stops the game "
                    + "from starting with the mod installed"
            )
        }
    }
}

tasks.named("check") {
    dependsOn(checkShipJar, checkReobfNegative, checkForgeFloor, checkAcceptedMinecraftVersions)
}

registerVerifyProductionJar("modJar")
val loaderPackages = listOf("net/minecraftforge/")
val shippedJar = modJar.flatMap { it.archiveFile }
registerDeriveLoaderFloor(
    LoaderEra.LEGACY_FORGE,
    "forge_version_min",
    loaderPackages,
    shippedJar,
    layout.file(provider { unimined.minecrafts.getValue(sourceSets["main"]).getMinecraft(Namespace("searge")).toFile() }),
)
registerCheckLoaderFloor("forge_version_min", loaderPackages, shippedJar)

// There is no github block: the release workflow funnels every band's jars into one shared GitHub release with gh.
publishMods {
    file.set(modJar.flatMap { it.archiveFile })
    changelog.set(providers.environmentVariable("CHANGELOG").orElse(""))
    type.set(STABLE)
    version.set(project.version.toString())
    displayName.set("${project.version} (Forge)")
    modLoaders.add("forge")
    dryRun.set(
        providers.environmentVariable("PUBLISH_DRY_RUN").map { it.toBooleanStrict() }.orElse(false),
    )

    modrinth {
        projectId.set(providers.gradleProperty("modrinth_id"))
        accessToken.set(providers.environmentVariable("MODRINTH_TOKEN"))
        minecraftVersions.add(providers.gradleProperty("minecraft_version"))
    }

    curseforge {
        projectId.set(providers.gradleProperty("curseforge_id"))
        accessToken.set(providers.environmentVariable("CURSEFORGE_TOKEN"))
        minecraftVersions.add(providers.gradleProperty("minecraft_version"))
        // Client-only mod: CurseForge requires at least one declared environment.
        client.set(true)
        server.set(false)
    }
}
