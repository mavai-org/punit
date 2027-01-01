import java.net.URI
import java.security.MessageDigest
import java.util.Locale

plugins {
    id("signing")
    id("com.vanniktech.maven.publish") version "0.37.0"
}

signing {
    useGpgCmd()
}

dependencies {
    api(project(":punit-decl"))
    testRuntimeOnly(project(":punit-report"))
}

// ---------------------------------------------------------------------------------
// Tests against the family's mock language-model server, mavai-mock-lm: the
// judge and the language-model type over a real HTTP exchange, with the
// mavai-R mock configuration (formats archive, mock/judged.yaml). No
// credentials and no call beyond localhost. Their own source set and task,
// part of `check`: a build that cannot obtain the server fails with a
// message saying why; it is never skipped.
//
// The server comes from MAVAI_MOCK_LM_BIN when set (a local build), and
// otherwise from the release mavaiMockLmVersion pins (gradle.properties),
// downloaded once and checked against mavai-mock-lm.sha256.

val mockServerTest: SourceSet by sourceSets.creating {
    compileClasspath += sourceSets.main.get().output + sourceSets.test.get().output
    runtimeClasspath += sourceSets.main.get().output + sourceSets.test.get().output
}
configurations[mockServerTest.implementationConfigurationName]
    .extendsFrom(configurations.testImplementation.get())
configurations[mockServerTest.runtimeOnlyConfigurationName]
    .extendsFrom(configurations.testRuntimeOnly.get())

/** The Rust target triple of the host, as the server's release assets are named. */
fun mockServerTarget(): String? {
    val os = System.getProperty("os.name").lowercase(Locale.ROOT)
    val arch = when (System.getProperty("os.arch").lowercase(Locale.ROOT)) {
        "amd64", "x86_64", "x64" -> "x86_64"
        "aarch64", "arm64" -> "aarch64"
        else -> return null
    }
    return when {
        os.contains("linux") -> "$arch-unknown-linux-gnu"
        os.contains("mac") || os.contains("darwin") -> "$arch-apple-darwin"
        os.contains("windows") && arch == "x86_64" -> "x86_64-pc-windows-msvc"
        else -> null
    }
}

val mockServerDir = layout.buildDirectory.dir("mavai-mock-lm")
val mockServerVersion = providers.gradleProperty("mavaiMockLmVersion")
val mockServerOverride = providers.environmentVariable("MAVAI_MOCK_LM_BIN")
val mockServerChecksums = file("mavai-mock-lm.sha256")

val obtainMockServer by tasks.registering {
    description = "Obtains the pinned mavai-mock-lm binary, or the one MAVAI_MOCK_LM_BIN names"
    group = "verification"

    outputs.dir(mockServerDir)
    outputs.upToDateWhen { false }
    inputs.file(mockServerChecksums)

    doLast {
        val location = mockServerDir.get().asFile.resolve("location.txt")
        location.parentFile.mkdirs()
        val override = mockServerOverride.orNull?.takeIf { it.isNotBlank() }
        if (override != null) {
            val binary = file(override)
            if (!binary.isFile || !binary.canExecute()) {
                throw GradleException("MAVAI_MOCK_LM_BIN names $override, which is not an executable file")
            }
            location.writeText(binary.absolutePath)
            logger.lifecycle("Using the local mavai-mock-lm: $binary")
            return@doLast
        }
        val version = mockServerVersion.orNull?.takeIf { it.isNotBlank() }
            ?: throw GradleException(
                "the mock-server tests need mavai-mock-lm, and no release is pinned " +
                    "(mavaiMockLmVersion in gradle.properties is empty): set MAVAI_MOCK_LM_BIN " +
                    "to a local build of the server")
        val target = mockServerTarget()
            ?: throw GradleException(
                "no mavai-mock-lm release binary is published for " +
                    "${System.getProperty("os.name")}/${System.getProperty("os.arch")}: " +
                    "set MAVAI_MOCK_LM_BIN to a local build of the server")
        val asset = "mavai-mock-lm-$target" + (if (target.contains("windows")) ".exe" else "")
        val expected = mockServerChecksums.readLines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { it.split(Regex("\\s+"), limit = 2) }
            .firstOrNull { it.size == 2 && it[1].removePrefix("*") == asset }
            ?.get(0)?.lowercase(Locale.ROOT)
            ?: throw GradleException(
                "mavai-mock-lm.sha256 pins no checksum for $asset (version $version): " +
                    "add the release's line, or set MAVAI_MOCK_LM_BIN to a local build")
        val binary = mockServerDir.get().asFile.resolve("$version/$asset")
        fun sha256(f: File): String = MessageDigest.getInstance("SHA-256")
            .digest(f.readBytes()).joinToString("") { "%02x".format(it) }
        if (!binary.isFile || sha256(binary) != expected) {
            binary.parentFile.mkdirs()
            val url = URI(
                "https://github.com/mavai-org/mavai-mock-lm/releases/download/v$version/$asset"
            ).toURL()
            try {
                url.openStream().use { input -> binary.outputStream().use { input.copyTo(it) } }
            } catch (e: java.io.IOException) {
                binary.delete()
                throw GradleException(
                    "could not download mavai-mock-lm $version from $url (${e.message}): " +
                        "set MAVAI_MOCK_LM_BIN to a local build of the server", e)
            }
            val actual = sha256(binary)
            if (actual != expected) {
                binary.delete()
                throw GradleException(
                    "mavai-mock-lm $asset has SHA-256 $actual, but mavai-mock-lm.sha256 pins $expected")
            }
            binary.setExecutable(true, false)
            logger.lifecycle("Fetched mavai-mock-lm $version ($asset)")
        }
        location.writeText(binary.absolutePath)
    }
}

val publishedFormats = project(":punit-decl").layout.buildDirectory.dir("published-formats/formats")

val decisionJudgeCases = publishedFormats.map { it.dir("corpus/decision-judge") }
tasks.named<ProcessResources>("processTestResources") {
    dependsOn(":punit-decl:fetchPublishedFormats")
    from(decisionJudgeCases) { into("decision-judge") }
}
// Each package contains one declaration per contract ID, as in a consumer.
val validOracleCases = publishedFormats.map { it.dir("corpus/valid") }
val museumPackage = "org/mavai/punit/lm/mockserver/museum"
tasks.named<ProcessResources>(mockServerTest.processResourcesTaskName) {
    dependsOn(":punit-decl:fetchPublishedFormats")
    from(decisionJudgeCases) {
        include("contract.json", "qualification.json")
        rename { it.replace(".json", ".yaml") }
        into("org/mavai/punit/lm/mockserver/decision")
    }
    from(validOracleCases) {
        include("contract-bound-visitor.yaml", "contract-bound-passages.yaml", "contract-bound-mixed-sparse.yaml")
        into(museumPackage)
    }
    from(validOracleCases) {
        include("contract-bound-repeat-file.yaml", "contract-legacy-passages.yaml",
            "assets/rubrics/museum-opening.txt")
        into("$museumPackage/repeat")
    }
}

val mockServerTestTask = tasks.register<Test>("mockServerTest") {
    description = "Runs the judge and language-model tests against the mavai-mock-lm server"
    group = "verification"
    testClassesDirs = mockServerTest.output.classesDirs
    classpath = mockServerTest.runtimeClasspath
    useJUnitPlatform()
    testLogging {
        events("passed", "skipped", "failed")
    }
    dependsOn(obtainMockServer, ":punit-decl:fetchPublishedFormats")
    shouldRunAfter(tasks.test)
    inputs.property("mockServerVersion", mockServerVersion)
    inputs.file(mockServerChecksums).withPathSensitivity(PathSensitivity.NONE)
    inputs.files(mockServerOverride.map { path ->
        if (path.isBlank()) emptyList() else listOf(file(path))
    }.orElse(emptyList())).withPropertyName("localMockServer").withPathSensitivity(PathSensitivity.NONE)
    inputs.dir(publishedFormats).withPropertyName("publishedFormats")
    // No environment default may reach a real provider: the server's
    // address is set by the tests' extension once the server is up.
    environment("MAVAI_LLM_ENDPOINT", "")
    environment("MAVAI_LLM_API_KEY", "")
    environment("MAVAI_LLM_MODEL", "")
    systemProperty(
        "punit.mockserver.config",
        publishedFormats.get().asFile.resolve("mock/judged.yaml").absolutePath
    )
    doFirst {
        systemProperty(
            "punit.mockserver.binary",
            mockServerDir.get().asFile.resolve("location.txt").readText().trim()
        )
    }
}

tasks.check {
    dependsOn(mockServerTestTask)
}

tasks.jar {
    manifest {
        attributes(
            "Implementation-Title" to "PUnit LM",
            "Implementation-Version" to project.version,
            "Implementation-Vendor" to "mavai.org",
            "Automatic-Module-Name" to "org.mavai.punit.lm"
        )
    }
}

mavenPublishing {
    publishToMavenCentral()
    signAllPublications()

    coordinates("org.mavai", "punit-lm", version.toString())

    pom {
        name.set("PUnit LM")
        description.set("First-class language-model support for PUnit's declarative surface — the language-model service type and its provider adapters")
        url.set("https://github.com/mavai-org/punit")

        licenses {
            license {
                name.set("The Apache License, Version 2.0")
                url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
            }
        }

        developers {
            developer {
                id.set("mikemannion")
                name.set("Michael Franz Mannion")
                email.set("michaelmannion@me.com")
            }
        }

        scm {
            url.set("https://github.com/mavai-org/punit")
            connection.set("scm:git:git://github.com/mavai-org/punit.git")
            developerConnection.set("scm:git:ssh://github.com/mavai-org/punit.git")
        }
    }
}

// Run the worked offline consumer with --args 'services.yaml output-dir'
// or --args 'lookup baseline.yaml ...' to exercise ordinary baseline selection.
tasks.register<JavaExec>("shoppingDecision") {
    dependsOn(tasks.named("testClasses"))
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("org.mavai.punit.lm.shopping.ShoppingMeasurement")
}
