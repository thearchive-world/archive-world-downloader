package wdl.buildlogic

import groovy.json.JsonSlurper
import java.io.File
import java.io.InputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileCollection
import org.gradle.api.file.RegularFile
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction
import org.gradle.kotlin.dsl.register
import org.objectweb.asm.AnnotationVisitor
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.ConstantDynamic
import org.objectweb.asm.FieldVisitor
import org.objectweb.asm.Handle
import org.objectweb.asm.Label
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type

enum class LoaderEra { LEGACY_FORGE, FORGE, NEOFORGE, FABRIC }

fun Project.registerDeriveLoaderFloor(
    era: LoaderEra,
    floorProperty: String,
    packages: List<String>,
    shippedJar: Provider<RegularFile>,
    minecraftJar: Provider<RegularFile>,
    fabricApiJar: FileCollection? = null,
) {
    val projectPath = path
    val record = layout.projectDirectory.file("loader-floor.txt")
    val cache = layout.buildDirectory.dir("loader-floor")
    val gradleProperties = providers
    tasks.register<DeriveLoaderFloor>("deriveLoaderFloor") {
        group = "help"
        description = "Derives the oldest published loader build that carries every loader reference the shipped " +
            "jar makes and writes loader-floor.txt. Run by hand; it downloads the line's builds."
        this.era.set(era)
        this.packages.set(packages)
        this.shippedJar.set(shippedJar)
        this.minecraftJar.set(minecraftJar)
        fabricApiJar?.let { this.fabricApiJar.from(it) }
        minecraftVersion.set(gradleProperties.gradleProperty("minecraft_version"))
        javaVersion.set(gradleProperties.gradleProperty("java_version").map { it.toInt() })
        pinnedVersion.set(gradleProperties.gradleProperty(pinnedProperty(era)))
        this.floorProperty.set(floorProperty)
        floorValue.set(gradleProperties.gradleProperty(floorProperty))
        this.projectPath.set(projectPath)
        this.record.set(record)
        cacheDirectory.set(cache)
    }
}

fun Project.registerCheckLoaderFloor(
    floorProperty: String,
    packages: List<String>,
    shippedJar: Provider<RegularFile>,
    fabricApiJar: FileCollection? = null,
) {
    val projectPath = path
    val record = layout.projectDirectory.file("loader-floor.txt").asFile
    val floorValue = providers.gradleProperty(floorProperty)
    val checkLoaderFloor = tasks.register("checkLoaderFloor") {
        group = "verification"
        description = "Fails if $floorProperty or the shipped jar's loader references no longer match " +
            "loader-floor.txt."
        inputs.files(shippedJar, record)
        inputs.property(floorProperty, floorValue)
        fabricApiJar?.let { inputs.files(it) }
        doLast {
            fun fail(reason: String): Nothing =
                throw GradleException("$reason; re-run ./gradlew $projectPath:deriveLoaderFloor")
            if (!record.isFile) fail("no record at $record")
            val lines = record.readLines()
            fun field(key: String) = lines.filter { it.startsWith("$key ") }.map { it.removePrefix("$key ") }
            val value = floorValue.get()
            val floor = field("floor").singleOrNull()
            if (value != floor) fail("$floorProperty is $value but the record's floor is $floor")
            val refs = scanShippedJar(shippedJar.get().asFile, packages).refs.keys.map { it.toString() }.toSet()
            val unlisted = refs - field("ref").toSet()
            if (unlisted.isNotEmpty()) {
                fail("the jar references ${unlisted.sorted().joinToString(", ")}, which the record does not list")
            }
            val lacks = field("lacks")
            if (lacks.isNotEmpty() && lacks.none { it in refs }) {
                fail("the record's floor rests on references the jar no longer makes")
            }
            if (fabricApiJar != null) {
                val api = fabricApi(fabricApiJar.files)
                if (LoaderBuild(value, value) < LoaderBuild(api.bound, api.bound)) {
                    fail("$floorProperty is $value, below Fabric API ${api.version}'s fabricloader need ${api.bound}")
                }
            }
        }
    }
    tasks.named("check") { dependsOn(checkLoaderFloor) }
}

private fun pinnedProperty(era: LoaderEra): String = when (era) {
    LoaderEra.LEGACY_FORGE, LoaderEra.FORGE -> "forge_version"
    LoaderEra.NEOFORGE -> "neoforge_version"
    LoaderEra.FABRIC -> "fabric_loader_version"
}

abstract class DeriveLoaderFloor : DefaultTask() {
    @get:Input
    abstract val era: Property<LoaderEra>

    @get:Input
    abstract val packages: ListProperty<String>

    @get:InputFile
    abstract val shippedJar: RegularFileProperty

    @get:InputFile
    abstract val minecraftJar: RegularFileProperty

    @get:InputFiles
    abstract val fabricApiJar: ConfigurableFileCollection

    @get:Input
    abstract val minecraftVersion: Property<String>

    @get:Input
    abstract val javaVersion: Property<Int>

    @get:Input
    abstract val pinnedVersion: Property<String>

    @get:Input
    abstract val floorProperty: Property<String>

    @get:Input
    abstract val floorValue: Property<String>

    @get:Input
    abstract val projectPath: Property<String>

    @get:Internal
    abstract val record: RegularFileProperty

    @get:Internal
    abstract val cacheDirectory: DirectoryProperty

    @TaskAction
    fun derive() {
        val era = era.get()
        val packages = packages.get()
        val minecraftVersion = minecraftVersion.get()
        val recordFile = record.get().asFile
        val scan = scanShippedJar(shippedJar.get().asFile, packages)
        val needs = readNeeds(recordFile).filterNot { it.reason.startsWith(FABRIC_API_NEED) }.toMutableList()
        if (era == LoaderEra.FABRIC) needs += fabricApi(fabricApiJar.files).need

        val fetcher = Fetcher(cacheDirectory.get().asFile)
        val sources = SourceCache()
        try {
            val line = publishedLine(era, fetcher, minecraftVersion, pinnedVersion.get())
            val jdk = sources.keep(CtSymSource(javaVersion.get()))
            val shipped = sources.jar(shippedJar.get().asFile)
            val minecraft = sources.jar(minecraftJar.get().asFile)
            val seargeNames = if (era == LoaderEra.LEGACY_FORGE) {
                SeargeNames.read(
                    fetcher.fetch("$MCP_MAVEN/$minecraftVersion/mcp-$minecraftVersion-srg.zip")
                        ?: throw GradleException("no MCP srg zip is published for Minecraft $minecraftVersion"),
                )
            } else {
                null
            }
            val pinnedName = buildName(era, minecraftVersion, pinnedVersion.get())
            val pinned = line.firstOrNull { it.name == pinnedName }
                ?: throw GradleException("the pinned build $pinnedName is not a published build of the line")
            val results = HashMap<LoaderBuild, CandidateResult?>()
            fun check(build: LoaderBuild): CandidateResult? {
                if (build in results) return results[build]
                val result = librarySet(era, build, fetcher)?.let { libraries ->
                    val librarySources = libraries.map { file ->
                        seargeNames?.let { sources.remapped(file, it) } ?: sources.jar(file)
                    }
                    val universe = Universe(jdk, shipped, librarySources, minecraft, packages)
                    checkCandidate(scan, universe, build == pinned)
                }
                results[build] = result
                return result
            }
            val pinnedResult = check(pinned) ?: throw GradleException("the pinned build $pinnedName has no artifact")
            pinnedResult.inheritedFromLoader?.let { throw GradleException(it) }
            if (pinnedResult.lacking.isNotEmpty()) {
                throw GradleException(
                    "these references resolve nowhere in $pinnedName, the build the jar compiles against:\n" +
                        pinnedResult.lacking.sorted().joinToString("\n") { "  $it" },
                )
            }
            var scanFloor: LoaderBuild? = null
            for (build in line) {
                val result = check(build)
                if (result == null) {
                    logger.lifecycle("${build.name}: no artifact published, skipped")
                    continue
                }
                logger.lifecycle("${build.name}: lacks ${result.lacking.size} reference(s)")
                if (result.lacking.isEmpty()) {
                    scanFloor = build
                    break
                }
            }
            checkNotNull(scanFloor)

            var floor: LoaderBuild = scanFloor
            for (need in needs) {
                val build = line.firstOrNull { it.name == need.build }
                    ?: throw GradleException("need ${need.build} names no published build of the line")
                if (build > floor) floor = build
            }
            val floorResult = check(floor) ?: throw GradleException("the floor ${floor.name} has no artifact")
            if (floorResult.lacking.isNotEmpty()) {
                throw GradleException(
                    "the floor ${floor.name}, set by a need, lacks:\n" +
                        floorResult.lacking.sorted().joinToString("\n") { "  $it" },
                )
            }
            val throughMinecraft = sortedMapOf<Ref, MutableList<String>>()
            for ((build, result) in listOf(pinned to pinnedResult, floor to floorResult).distinctBy { it.first }) {
                result.throughMinecraft.forEach { throughMinecraft.getOrPut(it) { mutableListOf() } += build.name }
            }
            for ((ref, builds) in throughMinecraft) {
                logger.warn(
                    "$ref resolves through a class read from Minecraft as the toolchain hands it over, not as " +
                        "each build patches it, on ${builds.joinToString(" and ")}; search it by hand",
                )
            }
            val before = line.filter { it < floor }.asReversed().firstOrNull { check(it) != null }
            val beforeLacks = before?.let { check(it)!!.lacking } ?: emptySet()

            val lines = mutableListOf(
                "# ${projectPath.get()} on Minecraft $minecraftVersion; re-derive with " +
                    "./gradlew ${projectPath.get()}:deriveLoaderFloor",
                "floor ${floor.name}",
                "before ${before?.name ?: "none"}",
            )
            beforeLacks.sorted().forEach { lines += "lacks $it" }
            needs.forEach { lines += "need ${it.build} ${it.reason}" }
            scan.refs.keys.sorted().forEach { lines += "ref $it" }
            recordFile.writeText(lines.joinToString("\n", postfix = "\n"))

            logger.lifecycle("floor ${floor.name}, before ${before?.name ?: "none"}, written to $recordFile")
            if (floorValue.get() != floor.name) {
                logger.lifecycle("${floorProperty.get()} is ${floorValue.get()}, not the derived ${floor.name}")
            }
        } finally {
            sources.close()
        }
    }
}

private const val FABRIC_API_NEED = "fabric-api "
private const val FORGE_MAVEN = "https://maven.minecraftforge.net/net/minecraftforge/forge"
private const val NEOFORGE_MAVEN = "https://maven.neoforged.net/releases/net/neoforged/neoforge"
private const val FABRIC_LOADER_MAVEN = "https://maven.fabricmc.net/net/fabricmc/fabric-loader"
private const val MINECRAFT_LIBRARIES = "https://libraries.minecraft.net/"
private const val MCP_MAVEN = "https://maven.minecraftforge.net/de/oceanlabs/mcp/mcp"

private val FORGE_VERSION = Regex("""(\d+(?:\.\d+)+)(-\d+\.\d+(?:\.\d+)?)?""")
private val NEOFORGE_BUILD = Regex("""\d+(-beta)?""")
private val FABRIC_LOADER_VERSION = Regex("""(\d+(?:\.\d+)+)(?:\+build\.\d+)?""")
private val NUMBER = Regex("""\d+""")
private val AT_LEAST = Regex(""">=\s*(\S+)""")

private data class Ref(val kind: Char, val owner: String, val name: String, val descriptor: String) : Comparable<Ref> {
    override fun toString() = if (kind == 'C') "C $owner" else "$kind $owner $name $descriptor"

    override fun compareTo(other: Ref) = toString().compareTo(other.toString())
}

private class RefUse(val isInterface: Boolean) {
    val users = HashSet<String>()
}

private class Scan(val refs: Map<Ref, RefUse>, val shippedOwned: Map<Ref, RefUse>)

private class Need(val build: String, val reason: String)

private class LoaderBuild(val name: String, val coordinate: String) : Comparable<LoaderBuild> {
    private val numbers = NUMBER.findAll(name).map { it.value.toInt() }.toList()
    private val preRelease = name.endsWith("-beta")

    override fun compareTo(other: LoaderBuild): Int {
        for (i in 0 until minOf(numbers.size, other.numbers.size)) {
            val order = numbers[i].compareTo(other.numbers[i])
            if (order != 0) return order
        }
        val order = numbers.size.compareTo(other.numbers.size)
        return if (order != 0) order else other.preRelease.compareTo(preRelease)
    }

    override fun equals(other: Any?) = other is LoaderBuild && other.coordinate == coordinate

    override fun hashCode() = coordinate.hashCode()
}

private class CandidateResult(val lacking: Set<Ref>, val throughMinecraft: Set<Ref>, val inheritedFromLoader: String?)

private fun inPackages(name: String, packages: List<String>) = packages.any { name.startsWith(it) }

private fun scanShippedJar(jar: File, packages: List<String>): Scan {
    val refs = HashMap<Ref, RefUse>()
    val otherMembers = HashMap<Ref, RefUse>()
    val shippedClasses = HashSet<String>()
    ZipFile(jar).use { zip ->
        for (entry in zip.entries()) {
            if (!entry.name.endsWith(".class") || entry.name.startsWith("META-INF/")) continue
            val bytes = zip.getInputStream(entry).use { it.readBytes() }
            val collector = ReferenceCollector(packages, refs, otherMembers)
            ClassReader(bytes).accept(collector, ClassReader.SKIP_DEBUG or ClassReader.SKIP_FRAMES)
            shippedClasses += collector.user
        }
    }
    return Scan(refs, otherMembers.filterKeys { it.owner in shippedClasses })
}

private class ReferenceCollector(
    private val packages: List<String>,
    private val refs: HashMap<Ref, RefUse>,
    private val otherMembers: HashMap<Ref, RefUse>,
) : ClassVisitor(Opcodes.ASM9) {
    var user = ""
        private set

    private fun addClass(name: String?) {
        if (name == null) return
        if (name.startsWith("[")) {
            addType(Type.getType(name))
        } else if (inPackages(name, packages)) {
            refs.getOrPut(Ref('C', name, "", "")) { RefUse(false) }.users += user
        }
    }

    private fun addType(type: Type) {
        when (type.sort) {
            Type.ARRAY -> addType(type.elementType)
            Type.OBJECT -> addClass(type.internalName)
            Type.METHOD -> {
                type.argumentTypes.forEach { addType(it) }
                addType(type.returnType)
            }
        }
    }

    private fun addDescriptor(descriptor: String?) {
        if (descriptor != null) addType(Type.getType(descriptor))
    }

    private fun addMember(kind: Char, owner: String, name: String, descriptor: String, isInterface: Boolean) {
        addClass(owner)
        addDescriptor(descriptor)
        if (owner.startsWith("[")) return
        val ref = Ref(kind, owner, name, descriptor)
        (if (inPackages(owner, packages)) refs else otherMembers).getOrPut(ref) { RefUse(isInterface) }.users += user
    }

    private fun addHandle(handle: Handle) {
        val kind = if (handle.tag <= Opcodes.H_PUTSTATIC) 'F' else 'M'
        addMember(kind, handle.owner, handle.name, handle.desc, handle.isInterface)
    }

    private fun addConstant(value: Any?) {
        when (value) {
            is Type -> addType(value)
            is Handle -> addHandle(value)
            is ConstantDynamic -> {
                addDescriptor(value.descriptor)
                addHandle(value.bootstrapMethod)
                for (i in 0 until value.bootstrapMethodArgumentCount) addConstant(value.getBootstrapMethodArgument(i))
            }
        }
    }

    private fun annotationCollector(): AnnotationVisitor = object : AnnotationVisitor(Opcodes.ASM9) {
        override fun visit(name: String?, value: Any?) = addConstant(value)

        override fun visitEnum(name: String?, descriptor: String, value: String) {
            val type = Type.getType(descriptor)
            addMember('F', type.internalName, value, descriptor, false)
        }

        override fun visitAnnotation(name: String?, descriptor: String): AnnotationVisitor {
            addDescriptor(descriptor)
            return annotationCollector()
        }

        override fun visitArray(name: String?): AnnotationVisitor = annotationCollector()
    }

    private fun annotation(descriptor: String): AnnotationVisitor {
        addDescriptor(descriptor)
        return annotationCollector()
    }

    override fun visit(
        version: Int,
        access: Int,
        name: String,
        signature: String?,
        superName: String?,
        interfaces: Array<out String>?,
    ) {
        user = name
        addClass(superName)
        interfaces?.forEach { addClass(it) }
    }

    override fun visitAnnotation(descriptor: String, visible: Boolean) = annotation(descriptor)

    override fun visitField(
        access: Int,
        name: String,
        descriptor: String,
        signature: String?,
        value: Any?,
    ): FieldVisitor {
        addDescriptor(descriptor)
        return object : FieldVisitor(Opcodes.ASM9) {
            override fun visitAnnotation(descriptor: String, visible: Boolean) = annotation(descriptor)
        }
    }

    override fun visitMethod(
        access: Int,
        name: String,
        descriptor: String,
        signature: String?,
        exceptions: Array<out String>?,
    ): MethodVisitor {
        addDescriptor(descriptor)
        exceptions?.forEach { addClass(it) }
        return object : MethodVisitor(Opcodes.ASM9) {
            override fun visitAnnotation(descriptor: String, visible: Boolean) = annotation(descriptor)

            override fun visitParameterAnnotation(parameter: Int, descriptor: String, visible: Boolean) =
                annotation(descriptor)

            override fun visitAnnotationDefault() = annotationCollector()

            override fun visitTypeInsn(opcode: Int, type: String) = addClass(type)

            override fun visitFieldInsn(opcode: Int, owner: String, name: String, descriptor: String) =
                addMember('F', owner, name, descriptor, false)

            override fun visitMethodInsn(
                opcode: Int,
                owner: String,
                name: String,
                descriptor: String,
                isInterface: Boolean,
            ) = addMember('M', owner, name, descriptor, isInterface)

            override fun visitInvokeDynamicInsn(
                name: String,
                descriptor: String,
                bootstrapMethodHandle: Handle,
                vararg bootstrapMethodArguments: Any?,
            ) {
                addDescriptor(descriptor)
                addHandle(bootstrapMethodHandle)
                bootstrapMethodArguments.forEach { addConstant(it) }
            }

            override fun visitLdcInsn(value: Any?) = addConstant(value)

            override fun visitMultiANewArrayInsn(descriptor: String, numDimensions: Int) = addDescriptor(descriptor)

            override fun visitTryCatchBlock(start: Label, end: Label, handler: Label, type: String?) = addClass(type)
        }
    }
}

private fun readNeeds(record: File): List<Need> {
    if (!record.isFile) return emptyList()
    return record.readLines().filter { it.startsWith("need ") }.map { line ->
        val parts = line.split(" ", limit = 3)
        if (parts.size < 3 || parts[2].isBlank()) throw GradleException("$record: a need line has no reason: $line")
        Need(parts[1], parts[2])
    }
}

private class FabricApi(val version: Any?, val depends: String, val bound: String) {
    val need get() = Need(bound, "$FABRIC_API_NEED$version depends on fabricloader $depends")
}

private fun fabricApi(files: Set<File>): FabricApi {
    val found = files.filter { it.isFile && it.name.endsWith(".jar") }.mapNotNull { file ->
        ZipFile(file).use { zip ->
            val entry = zip.getEntry("fabric.mod.json") ?: return@use null
            val json = parseJson(zip, entry)
            // Fabric API's mod id is "fabric" in its older builds.
            if (json["id"] == "fabric-api" || json["id"] == "fabric") json else null
        }
    }
    val json = found.singleOrNull()
        ?: throw GradleException(
            "fabricApiJar holds ${found.size} jars whose fabric.mod.json id is fabric-api or fabric",
        )
    val depends = (json["depends"] as Map<*, *>?)?.get("fabricloader")
    val bound = (depends as? String)?.let { AT_LEAST.matchEntire(it.trim()) }?.groupValues?.get(1)
    if (depends !is String || bound == null) {
        throw GradleException("fabric-api's depends.fabricloader is $depends, not a single >= bound")
    }
    return FabricApi(json["version"], depends, bound)
}

private fun parseJson(zip: ZipFile, entry: ZipEntry): Map<*, *> =
    zip.getInputStream(entry).use { JsonSlurper().parse(it) } as Map<*, *>

private fun buildName(era: LoaderEra, minecraftVersion: String, version: String): String = when (era) {
    LoaderEra.LEGACY_FORGE, LoaderEra.FORGE -> version.removePrefix("$minecraftVersion-")
    LoaderEra.NEOFORGE -> version
    LoaderEra.FABRIC -> version.substringBefore("+build.")
}

private fun publishedLine(
    era: LoaderEra,
    fetcher: Fetcher,
    minecraftVersion: String,
    pinned: String,
): List<LoaderBuild> {
    val metadata = when (era) {
        LoaderEra.LEGACY_FORGE, LoaderEra.FORGE -> "$FORGE_MAVEN/maven-metadata.xml"
        LoaderEra.NEOFORGE -> "$NEOFORGE_MAVEN/maven-metadata.xml"
        LoaderEra.FABRIC -> "$FABRIC_LOADER_MAVEN/maven-metadata.xml"
    }
    val factory = DocumentBuilderFactory.newInstance()
    factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
    val versionNodes = fetcher.stream(metadata).use { factory.newDocumentBuilder().parse(it) }
        .getElementsByTagName("version")
    val versions = (0 until versionNodes.length).map { versionNodes.item(it).textContent.trim() }
    val builds = when (era) {
        LoaderEra.LEGACY_FORGE, LoaderEra.FORGE -> versions.mapNotNull { version ->
            if (!version.startsWith("$minecraftVersion-")) return@mapNotNull null
            FORGE_VERSION.matchEntire(version.removePrefix("$minecraftVersion-"))
                ?.let { LoaderBuild(it.groupValues[1], version) }
        }
        LoaderEra.NEOFORGE -> {
            val prefix = pinned.substringBeforeLast('.') + "."
            versions.filter { it.startsWith(prefix) && NEOFORGE_BUILD.matches(it.removePrefix(prefix)) }
                .map { LoaderBuild(it, it) }
        }
        LoaderEra.FABRIC -> versions.mapNotNull { version ->
            FABRIC_LOADER_VERSION.matchEntire(version)?.let { LoaderBuild(it.groupValues[1], version) }
        }
    }
    return builds.sorted()
}

private fun librarySet(era: LoaderEra, build: LoaderBuild, fetcher: Fetcher): List<File>? {
    val coordinate = build.coordinate
    return when (era) {
        LoaderEra.LEGACY_FORGE -> {
            val universal = fetcher.fetch("$FORGE_MAVEN/$coordinate/forge-$coordinate-universal.jar") ?: return null
            val versionJson = ZipFile(universal).use { zip -> zip.getEntry("version.json")?.let { parseJson(zip, it) } }
            if (versionJson != null) {
                listOf(universal) + legacyLibraries(versionJson, universal, fetcher)
            } else {
                val installer = fetcher.fetch("$FORGE_MAVEN/$coordinate/forge-$coordinate-installer.jar")
                    ?: throw GradleException("$universal has no version.json and ${build.name} no installer")
                installerLibraries(installer, fetcher)
            }
        }
        LoaderEra.FORGE -> installerLibraries(
            fetcher.fetch("$FORGE_MAVEN/$coordinate/forge-$coordinate-installer.jar") ?: return null,
            fetcher,
        )
        LoaderEra.NEOFORGE -> installerLibraries(
            fetcher.fetch("$NEOFORGE_MAVEN/$coordinate/neoforge-$coordinate-installer.jar") ?: return null,
            fetcher,
        )
        LoaderEra.FABRIC -> listOf(
            fetcher.fetch("$FABRIC_LOADER_MAVEN/$coordinate/fabric-loader-$coordinate.jar") ?: return null,
        )
    }
}

private fun legacyLibraries(json: Map<*, *>, universal: File, fetcher: Fetcher): List<File> =
    (json["libraries"] as List<*>).map { it as Map<*, *> }
        .filterNot { (it["name"] as String).startsWith("net.minecraftforge:forge:") || it["clientreq"] == false }
        .map { library ->
            val base = (library["url"] as String?)?.ifEmpty { null } ?: MINECRAFT_LIBRARIES
            val url = secure(base.trimEnd('/') + "/" + mavenPath(library["name"] as String))
            fetcher.fetch(url) ?: throw GradleException("$url, a library of $universal, is not published")
        }

private fun installerLibraries(installer: File, fetcher: Fetcher): List<File> = ZipFile(installer).use { zip ->
    val files = LinkedHashSet<File>()
    for (name in listOf("version.json", "install_profile.json")) {
        val json = parseJson(zip, zip.getEntry(name) ?: throw GradleException("$installer has no $name"))
        for (library in json["libraries"] as List<*>) {
            val artifact = ((library as Map<*, *>)["downloads"] as Map<*, *>?)?.get("artifact") as Map<*, *>?
                ?: throw GradleException("$installer's $name lists ${library["name"]} with no artifact")
            val path = artifact["path"] as String
            if (!path.endsWith(".jar")) continue
            val url = artifact["url"] as String?
            if (!url.isNullOrEmpty()) {
                files += fetcher.fetch(secure(url))
                    ?: throw GradleException("$url, a library of $installer, is not published")
            } else {
                zip.getEntry("maven/$path")?.let { files += fetcher.extract(zip, it, installer.nameWithoutExtension) }
            }
        }
    }
    files.toList()
}

private fun mavenPath(name: String): String {
    val extension = name.substringAfter('@', "jar")
    val parts = name.substringBefore('@').split(':')
    val (group, artifact, version) = parts
    val classifier = parts.getOrNull(3)?.let { "-$it" } ?: ""
    return "${group.replace('.', '/')}/$artifact/$version/$artifact-$version$classifier.$extension"
}

private fun secure(url: String) =
    url.replace("http://files.minecraftforge.net/maven/", "https://maven.minecraftforge.net/")
        .replace(Regex("^http://"), "https://")

private class Fetcher(private val root: File) {
    private val client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build()

    fun stream(url: String) = request(url, HttpResponse.BodyHandlers.ofInputStream()).let { response ->
        if (response.statusCode() != 200) {
            response.body().close()
            throw GradleException("$url answered HTTP ${response.statusCode()}")
        }
        response.body()
    }

    fun fetch(url: String): File? {
        val uri = URI(url)
        val target = File(root, "download/${uri.host}${uri.path}")
        if (target.isFile) return target
        val response = request(url, HttpResponse.BodyHandlers.ofInputStream())
        when (response.statusCode()) {
            200 -> {
                response.body().use { write(it, target) }
                return target
            }
            404 -> {
                response.body().close()
                return null
            }
            else -> {
                response.body().close()
                throw GradleException("$url answered HTTP ${response.statusCode()}")
            }
        }
    }

    fun extract(zip: ZipFile, entry: ZipEntry, owner: String): File {
        val target = File(root, "embedded/$owner/${entry.name}")
        if (!target.isFile) zip.getInputStream(entry).use { write(it, target) }
        return target
    }

    private fun write(input: InputStream, target: File) {
        target.parentFile.mkdirs()
        val partial = File(target.path + ".part")
        Files.copy(input, partial.toPath(), StandardCopyOption.REPLACE_EXISTING)
        Files.move(partial.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    private fun <T> request(url: String, handler: HttpResponse.BodyHandler<T>): HttpResponse<T> =
        client.send(HttpRequest.newBuilder(URI(url)).GET().build(), handler)
}

private class ClassInfo(
    val name: String,
    val access: Int,
    val superName: String?,
    val interfaces: List<String>,
    val fields: Map<String, Int>,
    val methods: Map<String, Int>,
) {
    val isInterface get() = access and Opcodes.ACC_INTERFACE != 0
}

private fun memberKey(name: String, descriptor: String) = "$name $descriptor"

private fun readClassInfo(bytes: ByteArray): ClassInfo {
    val fields = HashMap<String, Int>()
    val methods = HashMap<String, Int>()
    var header: Triple<String, Int, String?>? = null
    var interfaces = emptyList<String>()
    ClassReader(bytes).accept(
        object : ClassVisitor(Opcodes.ASM9) {
            override fun visit(
                version: Int,
                access: Int,
                name: String,
                signature: String?,
                superName: String?,
                interfaceNames: Array<out String>?,
            ) {
                header = Triple(name, access, superName)
                interfaces = interfaceNames?.toList() ?: emptyList()
            }

            override fun visitField(
                access: Int,
                name: String,
                descriptor: String,
                signature: String?,
                value: Any?,
            ): FieldVisitor? {
                fields[memberKey(name, descriptor)] = access
                return null
            }

            override fun visitMethod(
                access: Int,
                name: String,
                descriptor: String,
                signature: String?,
                exceptions: Array<out String>?,
            ): MethodVisitor? {
                methods[memberKey(name, descriptor)] = access
                return null
            }
        },
        ClassReader.SKIP_CODE or ClassReader.SKIP_DEBUG or ClassReader.SKIP_FRAMES,
    )
    val (name, access, superName) = header!!
    return ClassInfo(name, access, superName, interfaces, fields, methods)
}

private interface ClassSource {
    fun find(name: String): ClassInfo?
}

private class JarSource(file: File) : ClassSource, AutoCloseable {
    private val zip = ZipFile(file)
    private val read = HashMap<String, ClassInfo?>()

    override fun find(name: String): ClassInfo? = read.getOrPut(name) {
        zip.getEntry("$name.class")?.let { entry -> readClassInfo(zip.getInputStream(entry).use { it.readBytes() }) }
    }

    override fun close() = zip.close()
}

// The Java API a --release compile sees: the running JDK's lib/ct.sym, whose top-level directory names list the
// releases (8, 9, then A for 10 onward) each file belongs to.
private class CtSymSource(release: Int) : ClassSource, AutoCloseable {
    private val zip = ZipFile(File(System.getProperty("java.home"), "lib/ct.sym"))
    private val entries = HashMap<String, ZipEntry>()
    private val read = HashMap<String, ClassInfo?>()

    init {
        val letter = if (release < 10) '0' + release else 'A' + (release - 10)
        for (entry in zip.entries()) {
            val parts = entry.name.split('/', limit = 3)
            if (parts.size == 3 && letter in parts[0] && entry.name.endsWith(".sig")) {
                entries[parts[2].removeSuffix(".sig")] = entry
            }
        }
        if (entries.isEmpty()) {
            zip.close()
            throw GradleException("the JDK running Gradle has no ct.sym data for Java $release")
        }
    }

    override fun find(name: String): ClassInfo? = read.getOrPut(name) {
        entries[name]?.let { entry -> readClassInfo(zip.getInputStream(entry).use { it.readBytes() }) }
    }

    override fun close() = zip.close()
}

private class SourceCache : AutoCloseable {
    private val jars = HashMap<File, JarSource>()
    private val remapped = HashMap<File, ClassSource>()
    private val others = mutableListOf<AutoCloseable>()

    fun jar(file: File): JarSource = jars.getOrPut(file.canonicalFile) { JarSource(file) }

    fun remapped(file: File, names: SeargeNames): ClassSource =
        remapped.getOrPut(file.canonicalFile) { SeargeSource(jar(file), names) }

    fun <T : AutoCloseable> keep(source: T): T = source.also { others += it }

    override fun close() {
        jars.values.forEach { it.close() }
        others.forEach { it.close() }
    }
}

private class Located(val info: ClassInfo, val inMinecraft: Boolean)

private class Load(val loads: Boolean, val readsMinecraft: Boolean)

private class Universe(
    private val jdk: ClassSource,
    private val shipped: ClassSource,
    private val libraries: List<ClassSource>,
    private val minecraft: ClassSource,
    val packages: List<String>,
) {
    private val located = HashMap<String, Located?>()
    private val loads = HashMap<String, Load>()
    var touchedMinecraft = false

    fun locate(name: String): Located? {
        val found = if (name in located) {
            located[name]
        } else {
            ((jdk.find(name) ?: shipped.find(name) ?: libraries.firstNotNullOfOrNull { it.find(name) })
                ?.let { Located(it, false) }
                ?: minecraft.takeUnless { inPackages(name, packages) }?.find(name)?.let { Located(it, true) })
                .also { located[name] = it }
        }
        if (found?.inMinecraft == true) touchedMinecraft = true
        return found
    }

    fun info(name: String): ClassInfo? = locate(name)?.info

    fun isLoadable(name: String): Boolean {
        val load = load(name)
        if (load.readsMinecraft) touchedMinecraft = true
        return load.loads
    }

    private fun load(name: String): Load {
        loads[name]?.let { return it }
        loads[name] = Load(loads = true, readsMinecraft = false)
        val found = locate(name)
        val supertypes = found?.info?.let { listOfNotNull(it.superName) + it.interfaces }.orEmpty().map { load(it) }
        return Load(
            loads = found != null && supertypes.all { it.loads },
            readsMinecraft = found?.inMinecraft == true || supertypes.any { it.readsMinecraft },
        ).also { loads[name] = it }
    }
}

private class Resolved(val declaring: ClassInfo, val access: Int)

private fun resolveField(universe: Universe, owner: String, key: String): Resolved? {
    val info = universe.info(owner) ?: return null
    info.fields[key]?.let { return Resolved(info, it) }
    for (superInterface in info.interfaces) resolveField(universe, superInterface, key)?.let { return it }
    return info.superName?.let { resolveField(universe, it, key) }
}

private fun resolveMethod(
    universe: Universe,
    owner: String,
    name: String,
    key: String,
    isInterface: Boolean,
): Resolved? {
    val ownerInfo = universe.info(owner) ?: return null
    if (ownerInfo.isInterface != isInterface) return null
    if (name == "<init>") return ownerInfo.methods[key]?.let { Resolved(ownerInfo, it) }
    var current: ClassInfo? = ownerInfo
    while (current != null) {
        val access = current.methods[key]
        if (access != null) return Resolved(current, access)
        if (isInterface) break
        current = current.superName?.let { universe.info(it) }
    }
    if (isInterface) {
        universe.info("java/lang/Object")?.let { objectInfo ->
            val access = objectInfo.methods[key]
            if (access != null && access and Opcodes.ACC_PUBLIC != 0 && access and Opcodes.ACC_STATIC == 0) {
                return Resolved(objectInfo, access)
            }
        }
    }
    return superInterfaceMethod(universe, ownerInfo, key, HashSet())
}

private fun superInterfaceMethod(universe: Universe, info: ClassInfo, key: String, seen: HashSet<String>): Resolved? {
    for (name in listOfNotNull(info.superName) + info.interfaces) {
        if (!seen.add(name)) continue
        val superInfo = universe.info(name) ?: continue
        if (superInfo.isInterface) {
            val access = superInfo.methods[key]
            if (access != null && access and (Opcodes.ACC_PRIVATE or Opcodes.ACC_STATIC) == 0) {
                return Resolved(superInfo, access)
            }
        }
        superInterfaceMethod(universe, superInfo, key, seen)?.let { return it }
    }
    return null
}

private fun resolve(universe: Universe, ref: Ref, use: RefUse): Resolved? {
    val key = memberKey(ref.name, ref.descriptor)
    return if (ref.kind == 'F') {
        resolveField(universe, ref.owner, key)
    } else {
        resolveMethod(universe, ref.owner, ref.name, key, use.isInterface)
    }
}

// A shipped class is never in a loader, Minecraft or Java package, so below public only protected access, used from a
// subclass, can admit it.
private fun accessible(universe: Universe, resolved: Resolved, users: Set<String>): Boolean {
    val access = resolved.access
    if (access and Opcodes.ACC_PUBLIC != 0) return true
    if (access and Opcodes.ACC_PROTECTED == 0) return false
    return users.all { isSubclass(universe, it, resolved.declaring.name) }
}

private fun isSubclass(universe: Universe, name: String, ancestor: String): Boolean {
    var current: String? = name
    while (current != null) {
        if (current == ancestor) return true
        current = universe.info(current)?.superName
    }
    return false
}

private fun checkCandidate(scan: Scan, universe: Universe, readInherited: Boolean): CandidateResult {
    val inheritedFromLoader = scan.shippedOwned.entries.takeIf { readInherited }?.firstNotNullOfOrNull { (ref, use) ->
        val declaring = resolve(universe, ref, use)?.declaring?.name
        if (declaring != null && inPackages(declaring, universe.packages)) {
            "${use.users.sorted().first()} makes $ref, which resolves to $declaring; the scan reads loader " +
                "references by their owner, so name the member through its loader owner"
        } else {
            null
        }
    }
    val lacking = HashSet<Ref>()
    val throughMinecraft = HashSet<Ref>()
    for ((ref, use) in scan.refs) {
        universe.touchedMinecraft = false
        val ownerInfo = universe.info(ref.owner)
        val carried = ownerInfo != null && universe.isLoadable(ref.owner) &&
            ownerInfo.access and Opcodes.ACC_PUBLIC != 0 &&
            (ref.kind == 'C' || resolve(universe, ref, use)?.let { accessible(universe, it, use.users) } == true)
        if (!carried) lacking += ref
        if (universe.touchedMinecraft) throughMinecraft += ref
    }
    return CandidateResult(lacking, throughMinecraft, inheritedFromLoader)
}

// Legacy Forge's own classes name Minecraft's types by their obfuscated names, which FML renames to searge names as
// it loads them. Only those type names are renamed here, in supertypes and descriptors; a method a class overrides
// keeps its obfuscated name.
private class SeargeNames(private val classes: Map<String, String>) {
    fun className(name: String) = classes[name] ?: name

    fun descriptor(descriptor: String) = OBJECT_TYPE.replace(descriptor) { "L${className(it.groupValues[1])};" }

    companion object {
        private val OBJECT_TYPE = Regex("""L([^;]+);""")

        fun read(zip: File): SeargeNames {
            val classes = HashMap<String, String>()
            ZipFile(zip).use { file ->
                val entry = file.getEntry("joined.srg") ?: throw GradleException("$zip has no joined.srg")
                file.getInputStream(entry).bufferedReader().forEachLine { line ->
                    val columns = line.trim().split(' ')
                    if (columns[0] == "CL:") classes[columns[1]] = columns[2]
                }
            }
            return SeargeNames(classes)
        }
    }
}

private class SeargeSource(private val jar: ClassSource, private val names: SeargeNames) : ClassSource {
    private val read = HashMap<String, ClassInfo?>()

    override fun find(name: String): ClassInfo? = read.getOrPut(name) {
        jar.find(name)?.let { info ->
            ClassInfo(
                info.name,
                info.access,
                info.superName?.let { names.className(it) },
                info.interfaces.map { names.className(it) },
                info.fields.mapKeys { (key) -> remapKey(key) },
                info.methods.mapKeys { (key) -> remapKey(key) },
            )
        }
    }

    private fun remapKey(key: String): String {
        val (memberName, descriptor) = key.split(' ')
        return memberKey(memberName, names.descriptor(descriptor))
    }
}
