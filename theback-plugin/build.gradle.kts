import java.util.zip.ZipFile

plugins {
    java
    id("com.gradleup.shadow") version "9.6.1"
}

group = "com.theback"
version = "0.1.0"

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://repo.viaversion.com")
    maven("https://maven.maxhenkel.de/repository/public")
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT")
    implementation("com.github.ben-manes.caffeine:caffeine:3.2.0")
    compileOnly("org.joml:joml:1.10.8")
    compileOnly("com.viaversion:viaversion-api:5.13.2")
    compileOnly("de.maxhenkel.voicechat:voicechat-api:2.5.27")
    compileOnly("io.github.toxicity188:bettermodel-bukkit-api:3.9.0")

    testImplementation("io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT")
    testImplementation("org.joml:joml:1.10.8")
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
    System.getProperty("theback.updateGolden")?.let {
        systemProperty("theback.updateGolden", it)
    }
}

tasks.jar {
    archiveBaseName.set("TheBack-plugin")
    archiveClassifier.set("thin")
}

tasks.shadowJar {
    archiveBaseName.set("TheBack-plugin")
    archiveClassifier.set("")
    relocate("com.github.benmanes.caffeine", "com.theback.libs.caffeine")
    minimize {
        exclude(dependency("com.github.ben-manes.caffeine:caffeine:.*"))
    }
}

tasks.assemble {
    dependsOn(tasks.shadowJar)
}

tasks.processResources {
    // Bundle repo-root verbatim GPL-3.0 LICENSE and NOTICE at JAR root; third-party META-INF/LICENSE stays intact.
    // (theback-plugin/ is a standalone Gradle root, so ../LICENSE and ../NOTICE resolve to the repository root.)
    from(file("../LICENSE")) {
        into("")
    }
    from(file("../NOTICE")) {
        into("")
    }
    from("../upstream/src/main/resources/data/spb-revamped/structures") {
        into("data/spb-revamped/structures")
    }
    from("../upstream/src/main/resources/data/spb-revamped/loot_tables/crate_loot_table.json") {
        into("data/spb-revamped/loot_tables")
    }
    val datapackDir = file("../datapack")
    if (datapackDir.exists()) {
        from(datapackDir) {
            into("datapack")
        }
    }
    val carrierManifest = file("../resourcepack/carrier-manifest.json")
    if (carrierManifest.exists()) {
        from(carrierManifest)
    }
    val soundDurations = file("../resourcepack/sound-durations.json")
    if (soundDurations.exists()) {
        from(soundDurations)
    }
    val stepSoundMuteMap = file("../docs/step-sound-mute-map.json")
    if (stepSoundMuteMap.exists()) {
        from(stepSoundMuteMap)
    }
}

tasks.register("verifyJarBudget") {
    dependsOn(tasks.shadowJar)
    val jarFileProvider = tasks.shadowJar.flatMap { it.archiveFile }
    val projectVersion = project.version.toString()

    doLast {
        check(projectVersion != "unspecified") {
            "Project version must not be 'unspecified'"
        }

        val jarFile = jarFileProvider.get().asFile
        val expectedName = "TheBack-plugin-$projectVersion.jar"
        check(jarFile.name == expectedName) {
            "Expected shadow jar named '$expectedName', got '${jarFile.name}'"
        }

        val maxBytes = 5L * 1024L * 1024L
        val actualBytes = jarFile.length()
        check(actualBytes < maxBytes) {
            "Shadow jar exceeds 5 MB budget: $actualBytes bytes (>= $maxBytes)"
        }

        val requiredEntries = listOf(
            "data/spb-revamped/structures/level0/megaroom1.nbt",
            "data/spb-revamped/structures/level324/gas_station.nbt",
            "data/spb-revamped/loot_tables/crate_loot_table.json",
            "carrier-manifest.json",
            "sound-durations.json",
            "step-sound-mute-map.json"
        )

        var caffeineCount = 0
        var hasBoundedLocalCache = false
        var hasNodeFactory = false
        var jomlCount = 0
        val forbiddenMedia = mutableListOf<String>()
        val foundRequired = mutableSetOf<String>()

        ZipFile(jarFile).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val name = entries.nextElement().name
                val lower = name.lowercase()
                if (lower.endsWith(".png") || lower.endsWith(".ogg")) {
                    forbiddenMedia.add(name)
                }
                if (name in requiredEntries) {
                    foundRequired.add(name)
                }
                if (name.startsWith("com/theback/libs/caffeine/")) {
                    caffeineCount++
                    if (name == "com/theback/libs/caffeine/cache/BoundedLocalCache.class") {
                        hasBoundedLocalCache = true
                    }
                    if (name == "com/theback/libs/caffeine/cache/NodeFactory.class") {
                        hasNodeFactory = true
                    }
                }
                if (name.startsWith("com/theback/libs/joml/") || name.startsWith("org/joml/")) {
                    jomlCount++
                }
            }
        }

        check(forbiddenMedia.isEmpty()) {
            "Forbidden texture/audio entries found in plugin jar: ${forbiddenMedia.take(10)}"
        }
        val missingRequired = requiredEntries.filterNot { it in foundRequired }
        check(missingRequired.isEmpty()) {
            "Missing required bundled resources: $missingRequired"
        }
        check(caffeineCount > 0 && hasBoundedLocalCache && hasNodeFactory) {
            "Relocated Caffeine reflective classes missing (entries=$caffeineCount, BoundedLocalCache=$hasBoundedLocalCache, NodeFactory=$hasNodeFactory)"
        }

        check(jomlCount == 0) {
            "org.joml must not be bundled/relocated (Paper 1.21.11 provides org.joml:joml:1.10.8 at runtime); found $jomlCount entries"
        }

        val mb = String.format("%.3f", actualBytes / (1024.0 * 1024.0))
        logger.lifecycle("verifyJarBudget OK: ${jarFile.name} = $actualBytes bytes ($mb MB), caffeineEntries=$caffeineCount, jomlEntries=$jomlCount")
    }
}
