import java.util.Properties

plugins {
    java
    id("net.minecraftforge.gradle") version "7.0.41"
    id("net.minecraftforge.renamer") version "1.2.0"
    id("me.modmuss50.mod-publish-plugin") version "2.2.1"
}

val band = Properties().apply {
    rootDir.resolve("../gradle.properties").inputStream().use { load(it) }
}
fun band(key: String): String = band.getProperty(key) ?: error("missing '$key' in ../gradle.properties")

group = band("mod_group")
// Match wdl.java-conventions: the MC version rides as SemVer build metadata.
version = "${band("mod_version")}+${band("minecraft_version")}"

base {
    archivesName.set("${band("mod_archives_base")}-forge")
}

// renameJar hands the jar task's output to Renamer, which copies every entry's time into the SRG-named jar it writes,
// so the shipped jar keeps the jar task's fixed entry times.
tasks.withType<AbstractArchiveTask>().configureEach {
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

val islandTarget = band("java_version").toInt()
val islandToolchain = band.getProperty("java_toolchain_version")?.toInt() ?: islandTarget

java {
    toolchain { languageVersion.set(JavaLanguageVersion.of(islandToolchain)) }
}

val islandCompiler = javaToolchains.compilerFor {
    languageVersion.set(JavaLanguageVersion.of(band("java_build_version").takeWhile { it.isDigit() }.toInt()))
    vendor.set(JvmVendorSpec.ADOPTIUM)
}

tasks.withType<JavaCompile>().configureEach {
    javaCompiler.set(islandCompiler)
    options.release.convention(islandTarget)
    if (islandTarget == 8) options.compilerArgs.add("-Xlint:-options")
}

// An Ivy repository reads no maven-metadata.xml, so the JourneyMap API resolves as one timestamped file of its
// snapshot folder rather than as a -SNAPSHOT version.
val journeymapApiBase = band("journeymap_api_coordinate")
val journeymapApiVersion = "$journeymapApiBase-${band("journeymap_api_snapshot")}"
val journeymapApiFolder =
    "https://jm.gserv.me/repository/maven-snapshots/info/journeymap/journeymap-api/$journeymapApiBase-SNAPSHOT/"

repositories {
    minecraft.mavenizer(this)
    maven(fg.forgeMaven)
    maven(fg.minecraftLibsMaven)
    mavenCentral()
    // Ivy rather than maven(...): ForgeGradle hands each Maven repository declared here except the mavenizer one,
    // without its content filter, to the tool that fetches Forge and Minecraft, which tries them when a download from
    // Forge's maven fails. It hands over no Ivy repository.
    ivy {
        url = uri("https://api.modrinth.com/maven")
        patternLayout {
            artifact("[organisation]/[module]/[revision]/[artifact]-[revision](-[classifier])(.[ext])")
            setM2compatible(true)
        }
        metadataSources { artifact() }
        content { includeGroup("maven.modrinth") }
    }
    ivy {
        url = uri(journeymapApiFolder)
        patternLayout { artifact("[artifact]-[revision](-[classifier])(.[ext])") }
        metadataSources { artifact() }
        content { includeVersion("info.journeymap", "journeymap-api", journeymapApiVersion) }
    }
    ivy {
        url = uri("https://maven.blamejared.com")
        patternLayout {
            artifact("[organisation]/[module]/[revision]/[artifact]-[revision](-[classifier])(.[ext])")
            setM2compatible(true)
        }
        metadataSources { artifact() }
        content { includeGroup("info.journeymap") }
    }
}

minecraft {
    mappings("official", band("minecraft_version"))
    // This file is auto-loaded at runtime from META-INF.
    accessTransformers = files("src/main/resources/META-INF/accesstransformer.cfg")
}

dependencies {
    implementation(minecraft.dependency("net.minecraftforge:forge:${band("forge_version")}"))

    compileOnly("org.jspecify:jspecify:1.0.1")

    compileOnly("maven.modrinth:xaeroplus:${band("xaeroplus_version")}+forge-${band("minecraft_version")}")
    compileOnly("info.journeymap:journeymap-api:$journeymapApiVersion")
    compileOnly("info.journeymap:journeymap-api-forge:${band("journeymap_api_v2_coordinate")}")
}

tasks.named<JavaCompile>("compileJava") {
    source(rootDir.resolve("../common/src/main/java"))
}

// At the private member level, a {@link}, {@linkplain}, @see or @throws target the band lacks fails the island the way
// it fails the root.
tasks.withType<Javadoc>().configureEach {
    (options as StandardJavadocDocletOptions).apply {
        memberLevel = JavadocMemberLevel.PRIVATE
        addBooleanOption("Xdoclint:reference", true)
    }
}

if (band.getProperty("javadoc_gate").toBoolean()) {
    tasks.named("check") { dependsOn(tasks.named("javadoc")) }
}

tasks.named<ProcessResources>("processResources") {
    from(rootDir.resolve("../common/src/main/resources")) {
        exclude("**/.gitkeep")
    }
    val tokens = mapOf(
        "version" to version.toString(),
        "minecraft_version" to band("minecraft_version"),
        "forge_version_min" to band("forge_version_min"),
        "modrinth_id" to band("modrinth_id"),
        "mod_id" to band("mod_id"),
    )
    inputs.properties(tokens)
    filesMatching("META-INF/mods.toml") { expand(tokens) }
    filesMatching("wdl-publishing.properties") { expand(tokens) }
}

// Coordinates come from band() (the island reads the root gradle.properties), not providers.gradleProperty. There is no
// github block: the release workflow funnels every band's jars into one shared GitHub release with gh.
publishMods {
    // Resolve the shipped jar by path: every island build system emits build/libs/archive-wdl-forge-<version>.jar, and
    // the release job builds the island before invoking publishMods, so one path form works on every band without a
    // build-system-specific task handle.
    file.set(layout.buildDirectory.file("libs/${band("mod_archives_base")}-forge-${project.version}.jar"))
    changelog.set(providers.environmentVariable("CHANGELOG").orElse(""))
    type.set(STABLE)
    version.set(project.version.toString())
    displayName.set("${project.version} (Forge)")
    modLoaders.add("forge")
    dryRun.set(
        providers.environmentVariable("PUBLISH_DRY_RUN").map { it.toBooleanStrict() }.orElse(false),
    )

    modrinth {
        projectId.set(band("modrinth_id"))
        accessToken.set(providers.environmentVariable("MODRINTH_TOKEN"))
        minecraftVersions.add(band("minecraft_version"))
    }

    curseforge {
        projectId.set(band("curseforge_id"))
        accessToken.set(providers.environmentVariable("CURSEFORGE_TOKEN"))
        minecraftVersions.add(band("minecraft_version"))
        // Client-only mod: CurseForge requires at least one declared environment.
        client.set(true)
        server.set(false)
    }
}

tasks.named<Jar>("jar") { archiveClassifier.set("dev") }

renamer.classes(tasks.named<Jar>("jar")) {
    map.from(minecraft.dependency.toSrgFile)
    archiveClassifier.set("")
    additionalArgs.add("--disable-abstract-param")
    // Renamer writes the shipped jar and would otherwise pick its own Java, so it runs on the daemon's JDK, whose
    // exact build java_build_version records.
    javaLauncher.set(javaToolchains.launcherFor {})
}
