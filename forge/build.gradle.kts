import net.fabricmc.loom.LoomGradleExtension
import net.fabricmc.loom.api.mappings.layered.MappingsNamespace
import wdl.buildlogic.LoaderEra
import wdl.buildlogic.registerCheckLoaderFloor
import wdl.buildlogic.registerDeriveLoaderFloor
import wdl.buildlogic.registerVerifyProductionJar

// The non-Fabric jar for this deep band. ForgeGradle 6 cannot build it at 1.16.5: below the 1.17 Great Rename it serves
// the frozen mcp_config SRG package layout (net.minecraft.network.play.server) and its official channel overlays only
// member names, so the mod's Mojang-official source (net.minecraft.network.protocol.game) resolves to nothing.
plugins {
    alias(libs.plugins.architectury.loom)
    alias(libs.plugins.mod.publish.plugin)
    id("com.diffplug.spotless")
    id("wdl.java-conventions")
    id("wdl.nullness-conventions")
    id("wdl.remap-lock")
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
    maven("https://maven.minecraftforge.net/")
    maven("https://maven.blamejared.com") { content { includeGroup("info.journeymap") } }
}

loom {
    silentMojangMappingsLicense()
}

dependencies {
    minecraft("com.mojang:minecraft:${property("minecraft_version")}")
    mappings(loom.officialMojangMappings())
    "forge"("net.minecraftforge:forge:${property("forge_version")}")

    // This project compiles under officialMojangMappings, so it takes the -common flavor, not -forge: at this band the
    // -forge flavor carries MCP names that would not resolve, while -common carries the official names the merged
    // source uses.
    compileOnly("info.journeymap:journeymap-api-common:${property("journeymap_api_v2_coordinate")}")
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

// GPL-3.0 section 4, which LGPL-3.0 incorporates, asks that every recipient be given a copy of the License along with
// the Program, and a mod jar travels on its own far from any listing page: modpacks, mirrors, a copied mods/ folder.
val licenseTexts = listOf(rootProject.file("LICENSE"), rootProject.file("GPL-3.0.txt"))
tasks.named<Jar>("jar") {
    from(licenseTexts) { into("META-INF") }
}

registerVerifyProductionJar("remapJar")
val loaderPackages = listOf("net/minecraftforge/", "cpw/mods/")
val shippedJar = tasks.remapJar.flatMap { it.archiveFile }
registerDeriveLoaderFloor(
    LoaderEra.FORGE,
    "forge_version_min",
    loaderPackages,
    shippedJar,
    layout.file(provider { LoomGradleExtension.get(project).getMinecraftJars(MappingsNamespace.SRG).single().toFile() }),
)
registerCheckLoaderFloor("forge_version_min", loaderPackages, shippedJar)

// There is no github block: the release workflow funnels every band's jars into one shared GitHub release with gh.
publishMods {
    file.set(tasks.remapJar.flatMap { it.archiveFile })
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
