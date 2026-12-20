import net.neoforged.nfrtgradle.CreateMinecraftArtifacts
import net.neoforged.nfrtgradle.NeoFormRuntimeTask
import wdl.buildlogic.LoaderEra
import wdl.buildlogic.registerCheckLoaderFloor
import wdl.buildlogic.registerDeriveLoaderFloor
import wdl.buildlogic.registerVerifyProductionJar

plugins {
    id("net.neoforged.moddev")
    alias(libs.plugins.mod.publish.plugin)
    id("com.diffplug.spotless")
    id("wdl.java-conventions")
    id("wdl.nullness-conventions")
    id("wdl.common-merge")
}

base {
    archivesName.set("${property("mod_archives_base")}-neoforge")
}

spotless {
    java {
        target("src/**/*.java")
        eclipse("4.40").configFile(rootProject.file("config/spotless/eclipse-formatter.prefs"))
        trimTrailingWhitespace()
        endWithNewline()
    }
}

val parchmentMinecraft = providers.gradleProperty("parchment_minecraft_version")
val parchmentMappings = providers.gradleProperty("parchment_mappings_version")

neoForge {
    // ModDevGradle recompiles Minecraft unless the CI variable is "true"; this gives local builds CI's pipeline.
    enable {
        version = property("neoforge_version") as String
        isDisableRecompilation = true
    }
    if (parchmentMinecraft.isPresent && parchmentMappings.isPresent) {
        parchment {
            minecraftVersion = parchmentMinecraft.get()
            mappingsVersion  = parchmentMappings.get()
        }
    }

    mods {
        create(property("mod_id") as String) {
            sourceSet(sourceSets["main"])
        }
    }

    runs {
        create("client") {
            client()
        }
    }

    if (providers.gradleProperty("neoforge_fml_unit_test").map { it.toBoolean() }.orElse(true).get()) {
        unitTest {
            enable()
            testedMod = mods[property("mod_id") as String]
        }
    }
}

if (!providers.gradleProperty("neoforge_fml_unit_test").map { it.toBoolean() }.orElse(true).get()) {
    sourceSets.named("test") { java.exclude("**/NeoForgeServiceResolutionTest.java") }
    tasks.named<Test>("test") { failOnNoDiscoveredTests = false }
}

// The NeoForm runner and its tools run on the Java that runs the build, so they need no toolchain of their own.
val buildJavaExecutable = javaToolchains.launcherFor {}.map { it.executablePath.asFile.absolutePath }
tasks.withType<NeoFormRuntimeTask>().configureEach {
    javaExecutable = buildJavaExecutable
}
tasks.withType<CreateMinecraftArtifacts>().configureEach {
    toolsJavaExecutable = buildJavaExecutable
}

tasks.named<ProcessResources>("processResources") {
    // Keep mods.toml's templated fields in sync with gradle.properties: the mod version, the MC pin, and the NeoForge
    // floor (neoforge_version_min, a deliberate value distinct from the build coordinate neoforge_version).
    val tokens = mapOf(
        "version" to project.version.toString(),
        "minecraft_version" to project.property("minecraft_version").toString(),
        "neoforge_version_min" to project.property("neoforge_version_min").toString(),
        "modrinth_id" to project.property("modrinth_id").toString(),
    )
    // Gradle does not track the values expand() fills in, so without this line a changed token leaves stale resources.
    inputs.properties(tokens)
    filesMatching("META-INF/mods.toml") { expand(tokens) }
    filesMatching("wdl-publishing.properties") { expand(tokens) }
}

registerVerifyProductionJar("jar")
val loaderPackages = listOf("net/neoforged/")
val shippedJar = tasks.named<Jar>("jar").flatMap { it.archiveFile }
registerDeriveLoaderFloor(
    LoaderEra.NEOFORGE,
    "neoforge_version_min",
    loaderPackages,
    shippedJar,
    tasks.named<CreateMinecraftArtifacts>("createMinecraftArtifacts").flatMap { it.gameJarArtifact },
)
registerCheckLoaderFloor("neoforge_version_min", loaderPackages, shippedJar)

repositories {
    maven("https://api.modrinth.com/maven") { content { includeGroup("maven.modrinth") } }
    maven("https://jm.gserv.me/repository/maven-snapshots/") { content { includeGroup("info.journeymap") } }
}

dependencies {
    // XaeroPlus hard-depends on xaeroworldmap, so the whole Xaero family is kept off every run.
    compileOnly("maven.modrinth:xaeroplus:${property("xaeroplus_version")}+neoforge-${property("minecraft_version")}")

    compileOnly("info.journeymap:journeymap-api:${property("journeymap_api_coordinate")}-neoforge-SNAPSHOT")
}

// There is no github block, because the plugin's parent() link is a same-build dependency and cannot reach a release
// another band's separate run created.
publishMods {
    file.set(tasks.jar.flatMap { it.archiveFile })
    changelog.set(providers.environmentVariable("CHANGELOG").orElse(""))
    type.set(STABLE)
    version.set(project.version.toString())
    displayName.set("${project.version} (NeoForge)")
    modLoaders.add("neoforge")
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
