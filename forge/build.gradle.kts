import wdl.buildlogic.registerVerifyProductionJar

// The non-Fabric jar, which ForgeGradle 6 cannot build below the 1.17 Great Rename: there it serves the frozen
// mcp_config SRG package layout (net.minecraft.network.play.server) and its official channel overlays only member
// names, so the mod's Mojang-official source (net.minecraft.network.protocol.game) resolves to nothing.
plugins {
    id("dev.architectury.loom") version "1.17.495"
    alias(libs.plugins.mod.publish.plugin)
    id("com.diffplug.spotless")
    id("wdl.java-conventions")
    id("wdl.nullness-conventions")
    id("wdl.remap-lock")
}

base {
    archivesName.set("${property("mod_archives_base")}-forge")
}

// Spotless is applied per-subproject, not via build-logic: loaded from the included build, its Eclipse JDT formatter
// fails intermittently under the configuration cache + build cache + parallel execution, while from the root
// buildscript classpath it is stable.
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
    maven("https://jm.gserv.me/repository/maven-snapshots/") { content { includeGroup("info.journeymap") } }
}

loom {
    silentMojangMappingsLicense()
    forge {
        accessTransformer(file("src/main/resources/META-INF/accesstransformer.cfg"))
    }
}

dependencies {
    minecraft("com.mojang:minecraft:${property("minecraft_version")}")
    mappings(loom.officialMojangMappings())
    "forge"("net.minecraftforge:forge:${property("forge_version")}")

    compileOnly("info.journeymap:journeymap-api:${property("journeymap_api_coordinate")}-SNAPSHOT")
}

tasks.named<JavaCompile>("compileJava") {
    source(rootDir.resolve("common/src/main/java"))
}

tasks.named<ProcessResources>("processResources") {
    from(rootDir.resolve("common/src/main/resources")) {
        exclude("**/.gitkeep")
    }
    val tokens = mapOf(
        "version" to version.toString(),
        "minecraft_version" to project.property("minecraft_version") as String,
        "forge_version_min" to project.property("forge_version_min") as String,
        "modrinth_id" to project.property("modrinth_id") as String,
        "mod_id" to project.property("mod_id") as String,
    )
    inputs.properties(tokens)
    filesMatching("META-INF/mods.toml") { expand(tokens) }
    filesMatching("wdl-publishing.properties") { expand(tokens) }
}

registerVerifyProductionJar("remapJar")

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
