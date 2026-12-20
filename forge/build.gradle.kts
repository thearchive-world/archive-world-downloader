import net.minecraftforge.renamer.gradle.RenameJar
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import wdl.buildlogic.LoaderEra
import wdl.buildlogic.registerCheckLoaderFloor
import wdl.buildlogic.registerDeriveLoaderFloor
import wdl.buildlogic.registerVerifyProductionJar

plugins {
    id("net.minecraftforge.gradle")
    id("net.minecraftforge.renamer")
    alias(libs.plugins.mod.publish.plugin)
    id("com.diffplug.spotless")
    id("wdl.java-conventions")
    id("wdl.nullness-conventions")
    id("wdl.common-merge")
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

// An Ivy repository reads no maven-metadata.xml, so the JourneyMap API resolves as one timestamped file of its
// snapshot folder rather than as a -SNAPSHOT version.
val journeymapApiBase = property("journeymap_api_coordinate") as String
val journeymapApiVersion = "$journeymapApiBase-${property("journeymap_api_snapshot")}"
val journeymapApiFolder =
    "https://jm.gserv.me/repository/maven-snapshots/info/journeymap/journeymap-api/$journeymapApiBase-SNAPSHOT/"

repositories {
    minecraft.mavenizer(this)
    maven(fg.forgeMaven)
    maven(fg.minecraftLibsMaven)
    // Ivy rather than maven(...): ForgeGradle hands each of this project's Maven repositories except the mavenizer
    // one, without its content filter, to the tool that fetches Forge and Minecraft, which tries them when a download
    // from Forge's maven fails. It hands over no Ivy repository.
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
    mappings("official", project.property("minecraft_version") as String)
    // This file is auto-loaded at runtime from META-INF.
    accessTransformers = files("src/main/resources/META-INF/accesstransformer.cfg")
}

dependencies {
    implementation(minecraft.dependency("net.minecraftforge:forge:${property("forge_version")}"))

    compileOnly("maven.modrinth:xaeroplus:${property("xaeroplus_version")}+forge-${property("minecraft_version")}")
    compileOnly("info.journeymap:journeymap-api:$journeymapApiVersion")
    compileOnly("info.journeymap:journeymap-api-forge:${property("journeymap_api_v2_coordinate")}")
}

tasks.named<ProcessResources>("processResources") {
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

tasks.named<Jar>("jar") { archiveClassifier.set("dev") }

renamer.classes(tasks.named<Jar>("jar")) {
    map.from(minecraft.dependency.toSrgFile)
    archiveClassifier.set("")
    additionalArgs.add("--disable-abstract-param")
    // Renamer writes the shipped jar and would otherwise pick its own Java, so it runs on the daemon's JDK, whose
    // exact build java_build_version records.
    javaLauncher.set(javaToolchains.launcherFor {})
}

registerVerifyProductionJar(tasks.named<RenameJar>("renameJar").flatMap { it.output })
// This build takes Minecraft from ForgeGradle in Mojang's names, so the derivation reads it renamed as renameJar
// renames the shipped jar.
val renameMinecraftJar = tasks.register<RenameJar>("renameMinecraftJar", renamer)
renameMinecraftJar {
    input.fileProvider(
        configurations.compileClasspath.flatMap { it.incoming.artifacts.resolvedArtifacts }.map { artifacts ->
            artifacts.single {
                (it.id.componentIdentifier as? ModuleComponentIdentifier)?.moduleIdentifier?.toString() ==
                    "net.minecraftforge:forge"
            }.file
        },
    )
    map.from(minecraft.dependency.toSrgFile)
}
val loaderPackages = listOf("net/minecraftforge/", "cpw/mods/")
val shippedJar = tasks.named<RenameJar>("renameJar").flatMap { it.output }
registerDeriveLoaderFloor(
    LoaderEra.FORGE,
    "forge_version_min",
    loaderPackages,
    shippedJar,
    renameMinecraftJar.flatMap { it.output },
)
registerCheckLoaderFloor("forge_version_min", loaderPackages, shippedJar)

// There is no github block: the release workflow funnels every band's jars into one shared GitHub release with gh.
publishMods {
    file.set(tasks.named<RenameJar>("renameJar").flatMap { it.output })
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
