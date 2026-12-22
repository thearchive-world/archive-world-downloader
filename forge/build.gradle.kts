import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.FieldVisitor
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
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

// This band's joined.tsrg parses to exactly these counts under a correct TSRG reader: 4027 class lines, and 40635
// member entries (14542 field lines and 26093 method lines).
val seargeOracleClasses = 4027
val seargeOracleMembers = 40635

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

// A member referenced on a net/minecraft owner is passed over when a class of the owner's hierarchy lists it on the
// searge side of joined.tsrg: a method by name and descriptor, a field by name, joined.tsrg giving a field no
// descriptor. Of the rest, one is a leak only if some class of that hierarchy declares it in the MCP-named Minecraft
// jar, matched the same way, or that jar lacks the owner. Any other comes from a JDK or library supertype
// (java.lang.Enum.ordinal, a JDK-collection addAll) or is a member Forge adds: such names are un-obfuscatable and
// correct at runtime. The jar is the vanilla one, because Forge's also declares the members Forge adds, which have no
// searge id.
abstract class CheckReobf : DefaultTask() {
    @get:InputFile
    abstract val jarToScan: RegularFileProperty

    @get:InputFile
    abstract val srgClassSource: RegularFileProperty

    @get:InputFiles
    abstract val minecraftClasspath: ConfigurableFileCollection

    // A reader that keeps too much can make the scans pass over more members with both results unchanged, and one that
    // drops a line shows only where a scanned reference needs it. The counts hold the parse to this band's file, and
    // they are checked in the parse so that both tasks that read the oracle check them.
    @get:Input
    abstract val expectedOracleClasses: Property<Int>

    @get:Input
    abstract val expectedOracleMembers: Property<Int>

    @get:Input
    abstract val expectedOffenders: SetProperty<String>

    init {
        expectedOffenders.convention(emptySet())
    }

    @TaskAction
    fun check() {
        val oracle = srgClassSource.get().asFile
        val oracleLines = oracle.readLines()
        val srgClassNames = oracleLines.filter { !it.startsWith("\t") }
            .associate { line -> line.split(" ").let { (obfuscated, srg) -> obfuscated to srg } }
        val validSrgClasses = srgClassNames.values.toHashSet()

        // A method line's descriptor names Minecraft classes by their obfuscated names, and the line of a class it
        // names can come later.
        val classInDescriptor = Regex("L([^;]+);")
        val srgFields = HashMap<String, MutableSet<String>>()
        val srgMethods = HashMap<String, MutableSet<String>>()
        var srgClass = ""
        for (line in oracleLines) {
            val parts = line.trim().split(" ")
            if (!line.startsWith("\t")) {
                srgClass = parts[1]
            } else if (parts.size == 2) {
                srgFields.getOrPut(srgClass) { HashSet() }.add(parts[1])
            } else {
                val (_, obfuscatedDescriptor, name) = parts
                val descriptor = classInDescriptor.replace(obfuscatedDescriptor) { match ->
                    val className = match.groupValues[1]
                    "L${srgClassNames[className] ?: className};"
                }
                srgMethods.getOrPut(srgClass) { HashSet() }.add("$name\t$descriptor")
            }
        }
        val classes = validSrgClasses.size
        val entries = srgFields.values.sumOf { it.size } + srgMethods.values.sumOf { it.size }
        val expectedClasses = expectedOracleClasses.get()
        val expectedMembers = expectedOracleMembers.get()
        if (classes != expectedClasses || entries != expectedMembers) {
            throw GradleException(
                "$name: the searge oracle parsed to $classes class(es) and $entries member entries, but "
                    + "${oracle.name} for this band pins $expectedClasses and $expectedMembers. Another version's file "
                    + "misses them in either direction; with this band's file, too few means the reader drops class "
                    + "lines or member lines, or keeps member entries by name alone where it must keep them per class "
                    + "and, for a method, per descriptor; too many means it takes lines other than class lines as "
                    + "classes or keeps more than one entry for a member line."
            )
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

        fun mcHierarchy(owner: String): Set<String> {
            val hierarchy = LinkedHashSet<String>()
            val queue = ArrayDeque<String>()
            queue.add(owner)
            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                if (!hierarchy.add(current)) {
                    continue
                }
                mcSuper[current]?.let { queue.add(it) }
                mcInterfaces[current]?.let { queue.addAll(it) }
            }
            return hierarchy
        }

        fun srgKeepsMember(owner: String, name: String, descriptor: String, isMethod: Boolean): Boolean =
            mcHierarchy(owner).any { ancestor ->
                if (isMethod) {
                    srgMethods[ancestor]?.contains("$name\t$descriptor") == true
                } else {
                    srgFields[ancestor]?.contains(name) == true
                }
            }

        fun mcDeclaresMember(owner: String, name: String, descriptor: String, isMethod: Boolean): Boolean {
            if (owner !in mcSuper) return true
            return mcHierarchy(owner).any { ancestor ->
                if (isMethod) {
                    mcMethods[ancestor]?.contains("$name\t$descriptor") == true
                } else {
                    mcFields[ancestor]?.contains(name) == true
                }
            }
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
            if (!isMinecraft(owner) || name == "<init>" || name == "<clinit>") {
                continue
            }
            val memberId = "$owner.$name$descriptor"
            if (!seenMembers.add(memberId)) {
                continue
            }
            // A method descriptor starts with '(' (memberRefs mixes methods and fields); a field carries a plain type
            // descriptor.
            val isMethod = descriptor.startsWith("(")
            if (srgKeepsMember(owner, name, descriptor, isMethod)
                || !mcDeclaresMember(owner, name, descriptor, isMethod)
            ) {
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
                    + "every member referenced on a net/minecraft owner kept by joined.tsrg in the owner's hierarchy "
                    + "or declared by no class of that hierarchy"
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
    description = "Packages the reobftest fixtures: classes that name vanilla Minecraft members by MCP names and one by its real name, and the package-info of a net/minecraft package absent from joined.tsrg, without the class files of that package's two types, each named only in a descriptor or a signature."
    archiveBaseName.set("reobftest-fixture")
    destinationDirectory.set(layout.buildDirectory.dir("reobf"))
    from(reobftest.output) {
        exclude(
            "net/minecraft/wdlfixture/AbsentDescriptorType.class",
            "net/minecraft/wdlfixture/AbsentSignatureType.class",
        )
    }
}

tasks.register<CheckReobf>("checkReobfNegative") {
    group = "verification"
    description = "Proves both arms of checkReobf fire: fails unless the scan of the MCP-named fixture jar finds exactly its expected arm (a) and arm (b) offenders."
    jarToScan.set(reobfFixtureJar.flatMap { it.archiveFile })
    srgClassSource.set(extractSeargeOracle.flatMap { it.joinedTsrg })
    minecraftClasspath.from(vanillaMinecraft)
    expectedOracleClasses.set(seargeOracleClasses)
    expectedOracleMembers.set(seargeOracleMembers)
    expectedOffenders.set(
        setOf(
            "(a) net/minecraft/wdlfixture/AbsentDescriptorType",
            "(a) net/minecraft/wdlfixture/AbsentSignatureType",
            "(a) net/minecraft/wdlfixture/package-info",
            "(b) net/minecraft/block/state/IBlockState.has(Lnet/minecraft/state/IProperty;)Z",
            "(b) net/minecraft/client/gui/GuiSlot.mouseClicked(IIDD)Z",
            "(b) net/minecraft/nbt/NBTTagCompound.getInt(Ljava/lang/String;)I",
            "(b) net/minecraft/nbt/NBTTagCompound.putInt(Ljava/lang/String;I)V",
            "(b) net/minecraft/nbt/NBTTagCompound.putString(Ljava/lang/String;Ljava/lang/String;)V",
            "(b) net/minecraft/util/DamageSource.FALLLnet/minecraft/util/DamageSource;",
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

tasks.register<CheckReobf>("checkReobf") {
    group = "verification"
    description = "Fails if the shipped mod jar names a net/minecraft class absent from joined.tsrg (arm a), or a member on a net/minecraft owner that a class of the owner's hierarchy declares in Minecraft's MCP-named jar and joined.tsrg does not keep there under that name and, for a method, that descriptor (arm b)."
    jarToScan.set(modJar.flatMap { it.archiveFile })
    srgClassSource.set(extractSeargeOracle.flatMap { it.joinedTsrg })
    minecraftClasspath.from(vanillaMinecraft)
    expectedOracleClasses.set(seargeOracleClasses)
    expectedOracleMembers.set(seargeOracleMembers)
}

tasks.named("check") {
    dependsOn("checkReobf", "checkReobfNegative")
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
