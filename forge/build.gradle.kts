import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import org.objectweb.asm.AnnotationVisitor
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.FieldVisitor
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import org.objectweb.asm.TypePath
import org.objectweb.asm.commons.ClassRemapper
import org.objectweb.asm.commons.Remapper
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
    // Forge's Maven serves the MCP names as a bare zip with no POM.
    maven("https://maven.minecraftforge.net/") {
        metadataSources {
            mavenPom()
            artifact()
        }
    }
}

val minecraftVersion = providers.gradleProperty("minecraft_version").get()
val mcpMappingsChannel = providers.gradleProperty("mcp_mappings_channel").get()
val mcpMappingsVersion = providers.gradleProperty("mcp_mappings_version").get()
val forgeVersion = providers.gradleProperty("forge_version").get()

val mcpNames: Configuration = configurations.create("mcpNames") { isTransitive = false }
val seargeOracle: Configuration = configurations.create("seargeOracle") { isTransitive = false }

dependencies {
    mcpNames("de.oceanlabs.mcp:mcp_$mcpMappingsChannel:$mcpMappingsVersion@zip")
    seargeOracle("de.oceanlabs.mcp:mcp_config:$minecraftVersion@zip")
}

// Unimined widens the MCP-named jar, so it needs the access transformer in MCP names, while the shipped one names its
// fields by searge id, as Forge reads it at runtime. It reads the file while this project is configured, so the copy is
// written here: a task would run too late.
val mcpAccessTransformer: File = layout.buildDirectory.file("mcp-access-transformer/accesstransformer.cfg").get().asFile
mcpAccessTransformer.parentFile.mkdirs()
mcpAccessTransformer.writeText(
    ZipFile(mcpNames.singleFile).use { zip ->
        val fieldNames = zip.getInputStream(zip.getEntry("fields.csv")).bufferedReader().readLines()
            .associate { line -> line.split(",").let { (searge, name) -> searge to name } }
        Regex("field_[0-9]+_[A-Za-z0-9_]+")
            .replace(file("src/main/resources/META-INF/accesstransformer.cfg").readText()) { id ->
                fieldNames.getValue(id.value)
            }
    }
)

val reobftest: SourceSet = sourceSets.create("reobftest")

// ci.yml wipes .gradle/unimined before its retry; by default Unimined caches in the Gradle user home instead.
unimined.useGlobalCache = false
unimined.minecraft {
    version = minecraftVersion
    mappings {
        searge()
        mcp(mcpMappingsChannel, mcpMappingsVersion)
    }
    minecraftForge {
        loader(forgeVersion.removePrefix("$minecraftVersion-"))
        accessTransformer = mcpAccessTransformer
    }
}
unimined.minecraft(reobftest) {
    version = minecraftVersion
    mappings {
        searge()
        mcp(mcpMappingsChannel, mcpMappingsVersion)
    }
    defaultRemapJar = false
}
// The one jar Unimined provisions for reobftest: vanilla Minecraft in MCP names.
val vanillaMinecraft = configurations.named("reobftestMinecraft")

// joined.tsrg maps obfuscated names to real names class-by-class: a class line ("<obf> <realClass>") introduces
// a block of tab-indented member lines below it, each "<obf> <srgField>" for a field or "<obf> <desc> <srgMethod>"
// for a method, so a member's searge id is always its line's last token. MCP renames members only, so a class's dev
// name already equals its real (searge) name and the class column is an oracle of real net/minecraft class names too.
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
    description = "Extracts config/joined.tsrg (the 1.13.2 searge oracle) from the pinned mcp_config zip to a stable build/ path."
    mcpConfigZip.from(seargeOracle)
    joinedTsrg.set(layout.buildDirectory.file("searge-oracle/joined.tsrg"))
}

dependencies {
    compileOnly("net.minecraftforge:eventbus:0.9.3")
    compileOnly("net.minecraftforge:forgespi:0.13.0")
    compileOnly("org.apache.maven:maven-artifact:3.6.0")
}

tasks.named<JavaCompile>("compileJava") {
    source(rootDir.resolve("common/src/main/java"))
}

tasks.named<ProcessResources>("processResources") {
    from(rootDir.resolve("common/src/main/resources"))
    val tokens = mapOf(
        "version" to version.toString(),
        "minecraft_version" to project.property("minecraft_version") as String,
        "forge_version_min" to project.property("forge_version_min") as String,
        "modrinth_id" to project.property("modrinth_id") as String,
    )
    // Gradle does not track the values expand() fills in, so without this line a changed token leaves stale resources.
    inputs.properties(tokens)
    filesMatching("META-INF/mods.toml") { expand(tokens) }
    filesMatching("wdl-publishing.properties") { expand(tokens) }
}

// Out of build/libs, where CI uploads every jar but the -dev and -sources ones: this intermediate would pass for the
// mod.
val remapJar = tasks.named<Jar>("remapJar") {
    archiveClassifier.set("searge")
    destinationDirectory.set(layout.buildDirectory.dir("intermediates"))
}

// A non-searge name is NOT a leak when it resolves to a member inherited from a JDK or library supertype
// (java.lang.Enum.ordinal, a JDK-collection addAll): such names are un-obfuscatable and correct at runtime. The owner's
// supertypes are walked over the MCP-named Minecraft jar; an owner's member is a leak only if some class in that
// hierarchy declares it (a method by name and descriptor, a field by name). The jar is the vanilla one, because
// Forge's also declares the members Forge adds, which have no searge id.
abstract class CheckReobf : DefaultTask() {
    @get:InputFile
    abstract val jarToScan: RegularFileProperty

    @get:InputFile
    abstract val srgClassSource: RegularFileProperty

    @get:InputFiles
    abstract val minecraftClasspath: ConfigurableFileCollection

    @get:Input
    abstract val expectedOffenders: SetProperty<String>

    init {
        expectedOffenders.convention(emptySet())
    }

    @TaskAction
    fun check() {
        val validSrgClasses = HashSet<String>()
        val validSrgMembers = HashSet<String>()
        srgClassSource.get().asFile.forEachLine { line ->
            if (line.isEmpty()) {
                return@forEachLine
            }
            if (line[0] != '\t') {
                val parts = line.split(" ")
                if (parts.size >= 2) {
                    validSrgClasses.add(parts[1])
                }
            } else {
                val parts = line.trim().split(" ")
                if (parts.isNotEmpty()) {
                    validSrgMembers.add(parts.last())
                }
            }
        }

        val classRefs = LinkedHashSet<String>()
        val memberRefs = ArrayList<Array<String>>()
        ZipInputStream(jarToScan.get().asFile.inputStream().buffered()).use { zin ->
            var entry = zin.nextEntry
            while (entry != null) {
                if (entry.name.endsWith(".class")) {
                    val bytes = zin.readBytes()
                    val recorder = object : Remapper(Opcodes.ASM9) {
                        override fun map(internalName: String): String {
                            classRefs.add(internalName)
                            return internalName
                        }

                        override fun mapMethodName(owner: String, name: String, descriptor: String): String {
                            memberRefs.add(arrayOf(owner, name, descriptor))
                            return name
                        }

                        override fun mapFieldName(owner: String, name: String, descriptor: String): String {
                            memberRefs.add(arrayOf(owner, name, descriptor))
                            return name
                        }
                    }
                    ClassReader(bytes).accept(ClassRemapper(ClassWriter(0), recorder), 0)
                }
                entry = zin.nextEntry
            }
        }

        fun isMinecraft(name: String) = name.startsWith("net/minecraft/")

        val mcSuper = HashMap<String, String>()
        val mcInterfaces = HashMap<String, List<String>>()
        val mcMethods = HashMap<String, MutableSet<String>>()
        val mcFields = HashMap<String, MutableSet<String>>()
        for (jar in minecraftClasspath.files) {
            if (!jar.path.endsWith(".jar")) {
                continue
            }
            ZipInputStream(jar.inputStream().buffered()).use { zin ->
                var entry = zin.nextEntry
                while (entry != null) {
                    if (entry.name.endsWith(".class")) {
                        val bytes = zin.readBytes()
                        ClassReader(bytes).accept(object : ClassVisitor(Opcodes.ASM9) {
                            var cur = ""

                            override fun visit(
                                version: Int,
                                access: Int,
                                name: String,
                                signature: String?,
                                superName: String?,
                                interfaces: Array<String>?,
                            ) {
                                cur = name
                                if (superName != null) {
                                    mcSuper[name] = superName
                                }
                                if (interfaces != null && interfaces.isNotEmpty()) {
                                    mcInterfaces[name] = interfaces.toList()
                                }
                            }

                            override fun visitMethod(
                                access: Int,
                                name: String,
                                descriptor: String,
                                signature: String?,
                                exceptions: Array<String>?,
                            ): MethodVisitor? {
                                mcMethods.getOrPut(cur) { HashSet() }.add("$name\t$descriptor")
                                return null
                            }

                            override fun visitField(
                                access: Int,
                                name: String,
                                descriptor: String,
                                signature: String?,
                                value: Any?,
                            ): FieldVisitor? {
                                mcFields.getOrPut(cur) { HashSet() }.add(name)
                                return null
                            }
                        }, ClassReader.SKIP_CODE or ClassReader.SKIP_DEBUG or ClassReader.SKIP_FRAMES)
                    }
                    entry = zin.nextEntry
                }
            }
        }
        fun mcDeclaresMember(owner: String, name: String, descriptor: String, isMethod: Boolean): Boolean {
            if (owner !in mcSuper) return true
            val queue = ArrayDeque<String>()
            val seen = HashSet<String>()
            queue.add(owner)
            while (queue.isNotEmpty()) {
                val c = queue.removeFirst()
                if (!seen.add(c)) {
                    continue
                }
                if (isMethod) {
                    if (mcMethods[c]?.contains("$name\t$descriptor") == true) {
                        return true
                    }
                } else if (mcFields[c]?.contains(name) == true) {
                    return true
                }
                mcSuper[c]?.let { queue.add(it) }
                mcInterfaces[c]?.let { queue.addAll(it) }
            }
            return false
        }

        val found = LinkedHashMap<String, String>()
        for (ref in classRefs.toSortedSet()) {
            if (isMinecraft(ref) && !validSrgClasses.contains(ref)) {
                found["(a) $ref"] = "(a) unknown net/minecraft class name (not a valid 1.13.2 SRG class): $ref"
            }
        }
        val seenMembers = HashSet<String>()
        for (member in memberRefs) {
            val owner = member[0]
            val name = member[1]
            val descriptor = member[2]
            if (!isMinecraft(owner) || name == "<init>" || name == "<clinit>" || validSrgMembers.contains(name)) {
                continue
            }
            val memberId = "$owner.$name$descriptor"
            if (!seenMembers.add(memberId)) {
                continue
            }
            // A method descriptor starts with '(' (memberRefs mixes methods and fields); a field carries a plain type
            // descriptor.
            val isMethod = descriptor.startsWith("(")
            if (!mcDeclaresMember(owner, name, descriptor, isMethod)) {
                continue
            }
            found["(b) $memberId"] = "(b) member did not reobfuscate to a searge id: $memberId"
        }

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
            val mcRefs = classRefs.count { isMinecraft(it) }
            logger.lifecycle(
                "$name: $scanned clean; $mcRefs net/minecraft class refs all valid 1.13.2 SRG, "
                    + "every net/minecraft member reobfuscated to a searge id"
            )
        } else {
            logger.lifecycle(
                "$name: $scanned yields exactly the ${expected.size} expected offender(s):\n"
                    + found.values.joinToString("\n")
            )
        }
    }
}

val reobfFixtureJar = tasks.register<Jar>("reobfFixtureJar") {
    group = "build"
    description = "Packages the reobftest fixtures: classes that call vanilla Minecraft by MCP names, and a net/minecraft package absent from joined.tsrg."
    archiveBaseName.set("reobftest-fixture")
    destinationDirectory.set(layout.buildDirectory.dir("reobf"))
    from(reobftest.output)
}

tasks.register<CheckReobf>("checkReobf") {
    group = "verification"
    description = "Fails if the reobf'd main jar names an unknown Minecraft class (arm a) or an un-searge'd Minecraft member (arm b)."
    jarToScan.set(remapJar.flatMap { it.archiveFile })
    srgClassSource.set(extractSeargeOracle.flatMap { it.joinedTsrg })
    minecraftClasspath.from(vanillaMinecraft)
}

tasks.register<CheckReobf>("checkReobfNegative") {
    group = "verification"
    description = "Proves both arms of checkReobf fire: fails unless the scan of the MCP-named fixture jar finds exactly its expected arm (a) and arm (b) offenders."
    jarToScan.set(reobfFixtureJar.flatMap { it.archiveFile })
    srgClassSource.set(extractSeargeOracle.flatMap { it.joinedTsrg })
    minecraftClasspath.from(vanillaMinecraft)
    expectedOffenders.set(
        setOf(
            "(a) net/minecraft/wdlfixture/package-info",
            "(b) net/minecraft/nbt/NBTTagCompound.putInt(Ljava/lang/String;I)V",
            "(b) net/minecraft/nbt/NBTTagCompound.putString(Ljava/lang/String;Ljava/lang/String;)V",
            "(b) net/minecraft/util/math/BlockPos.down()Lnet/minecraft/util/math/BlockPos;",
            "(b) net/minecraft/util/math/BlockPos.getX()I",
            "(b) net/minecraft/util/math/RayTraceResult.typeLnet/minecraft/util/math/RayTraceResult\$Type;",
        )
    )
}

// Ship the license inside the jar: GPL-3.0 section 4, which LGPL-3.0 incorporates, asks that every recipient get a copy
// of the License with the Program, and a mod jar travels on its own far from any listing page (modpacks, mirrors, a
// copied mods/ folder).
val licenseTexts = listOf(rootDir.resolve("LICENSE"), rootDir.resolve("GPL-3.0.txt"))

val modJar = tasks.register<Jar>("modJar") {
    group = "build"
    description = "Assembles the shippable Forge mod jar: reobf'd SRG classes + resources + accesstransformer.cfg."
    archiveBaseName.set("${project.property("mod_archives_base")}-forge")
    from(zipTree(remapJar.flatMap { it.archiveFile })) { include("**/*.class") }
    from(tasks.named("processResources"))
    from(licenseTexts) { into("META-INF") }
}

// The default jar carries a dev classifier so it never collides with modJar's ship name.
tasks.named<Jar>("jar") {
    archiveClassifier.set("dev")
}

tasks.named("assemble") {
    dependsOn(modJar)
}

// The @Nullable's own descriptor is org.jspecify.*, never net/minecraft, so the load-bearing name is the annotated
// member's descriptor.
abstract class CheckShipJar : DefaultTask() {
    @get:InputFile
    abstract val jarToScan: RegularFileProperty

    @get:InputFile
    abstract val srgClassSource: RegularFileProperty

    @TaskAction
    fun check() {
        val validSrgClasses = HashSet<String>()
        srgClassSource.get().asFile.forEachLine { line ->
            if (line.isNotEmpty() && line[0] != '\t') {
                val parts = line.split(" ")
                if (parts.size >= 2) {
                    validSrgClasses.add(parts[1])
                }
            }
        }

        val mcName = Regex("net/minecraft/[A-Za-z0-9_/\$]+")
        val parseFailures = ArrayList<String>()
        val leaks = ArrayList<String>()
        var classes = 0
        var annotatedMembers = 0

        ZipInputStream(jarToScan.get().asFile.inputStream().buffered()).use { zin ->
            var entry = zin.nextEntry
            while (entry != null) {
                if (entry.name.endsWith(".class")) {
                    val bytes = zin.readBytes()
                    val annotated = ArrayList<Pair<String, String?>>()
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
                                ): FieldVisitor = object : FieldVisitor(Opcodes.ASM9) {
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
                                }
                            },
                            0,
                        )
                    } catch (t: Throwable) {
                        parseFailures.add("(a) ${entry.name} failed to parse: ${t.message}")
                        parsed = false
                    }
                    if (parsed) {
                        classes++
                        for ((descriptor, signature) in annotated) {
                            annotatedMembers++
                            for (text in listOfNotNull(descriptor, signature)) {
                                for (match in mcName.findAll(text)) {
                                    if (!validSrgClasses.contains(match.value)) {
                                        leaks.add(
                                            "(b) ${entry.name}: TYPE_USE-annotated member carries non-SRG "
                                                + "net/minecraft name ${match.value}"
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                entry = zin.nextEntry
            }
        }

        val scanned = jarToScan.get().asFile.name
        val offenders = parseFailures + leaks
        if (offenders.isNotEmpty()) {
            throw GradleException(
                "checkShipJar: ${offenders.size} offender(s) in $scanned:\n" + offenders.joinToString("\n")
            )
        }
        logger.lifecycle(
            "checkShipJar: $scanned healthy; $classes class(es) parsed (arm a); arm (b) scanned "
                + "$annotatedMembers TYPE_USE-annotated member descriptor(s), no unknown net/minecraft name"
        )
    }
}

val checkShipJar = tasks.register<CheckShipJar>("checkShipJar") {
    group = "verification"
    description = "Fails if a shipped class fails to parse (arm a) or a TYPE_USE-annotated member names an unknown Minecraft class (arm b)."
    jarToScan.set(modJar.flatMap { it.archiveFile })
    srgClassSource.set(extractSeargeOracle.flatMap { it.joinedTsrg })
}

tasks.named("check") {
    dependsOn("checkReobf", "checkReobfNegative", checkShipJar)
}

registerVerifyProductionJar("modJar")
val loaderPackages = listOf("net/minecraftforge/", "cpw/mods/")
val shippedJar = modJar.flatMap { it.archiveFile }
registerDeriveLoaderFloor(
    LoaderEra.FORGE,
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
