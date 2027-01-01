import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipFile

plugins {
    id("signing")
    id("com.vanniktech.maven.publish") version "0.37.0"
}

signing {
    useGpgCmd()
}

dependencies {
    api(project(":punit-core"))
    testImplementation(project(":punit-report"))

    // The declarative reader's own YAML parser: snakeyaml-engine implements
    // YAML 1.2 (Core Schema), which the format family pins for the yaml
    // transform's projection — distinct from the snakeyaml 1.1 punit-core
    // uses for spec serialisation. Per the optional-module rule, this
    // dependency lives here and never in punit-core.
    implementation("org.snakeyaml:snakeyaml-engine:3.2")

    // The format-conformance gate drives the FULL services format, whose
    // `language-model` built-in type ships in punit-lm. Runtime-only and
    // test-only: punit-lm's main source depends on punit-decl's, so the
    // task graph stays acyclic — the gate simply runs with the family's
    // service types on the classpath, exactly as a consumer would.
    testRuntimeOnly(project(":punit-lm"))
}

// ---------------------------------------------------------------------------------
// The full commit pin covers merged formats before their first release.
// Continue to accept the existing -PmavaiRFormatsTag release override.
val publishedFormatsDir = layout.buildDirectory.dir("published-formats")
val formatsRef = providers.gradleProperty("mavaiRFormatsTag")
    .orElse(providers.gradleProperty("mavaiRFormatsRef"))

val fetchPublishedFormats by tasks.registering {
    description = "Fetches the pinned mavai-R declarative-format corpus"
    group = "verification"

    outputs.dir(publishedFormatsDir)
    outputs.upToDateWhen { false }

    val formatsDirOverride = providers.gradleProperty("formatsDir")

    doLast {
        val destDir = publishedFormatsDir.get().asFile.resolve("formats")
        val overrideDir = formatsDirOverride.orNull
        if (overrideDir != null) {
            val srcDir = file(overrideDir)
            require(srcDir.resolve("manifest.yaml").isFile) {
                "formatsDir does not resolve to a formats bundle (no manifest.yaml): $srcDir"
            }
            if (destDir.exists()) destDir.deleteRecursively()
            destDir.mkdirs()
            copy {
                from(srcDir)
                into(destDir)
            }
            logger.lifecycle("Using local declarative-format corpus: $srcDir")
            return@doLast
        }
        val ref = formatsRef.get()
        val commit = ref.matches(Regex("[0-9a-f]{40}"))
        require(commit || ref.matches(Regex("v\\d+\\.\\d+\\.\\d+"))) {
            "Expected a full mavai-R commit or vX.Y.Z release tag, got '$ref'"
        }
        val prefix = if (commit) "mavai-R-$ref/inst/formats/" else ""
        val cacheZip = layout.buildDirectory.file("formats-cache/formats-$ref.zip").get().asFile
        if (!cacheZip.exists()) {
            check(!gradle.startParameter.isOffline) {
                "The format archive for $ref is not cached. Supply a local corpus with -PformatsDir."
            }
            val url = if (commit) {
                "https://github.com/mavai-org/mavai-R/archive/$ref.zip"
            } else {
                "https://github.com/mavai-org/mavai-R/releases/download/$ref/formats-$ref.zip"
            }
            cacheZip.parentFile.mkdirs()
            val download = Files.createTempFile(cacheZip.parentFile.toPath(), "formats-", ".zip")
            try {
                URI(url).toURL().openStream().use { input ->
                    Files.copy(input, download, StandardCopyOption.REPLACE_EXISTING)
                }
                ZipFile(download.toFile()).use { archive ->
                    check(archive.getEntry("${prefix}manifest.yaml") != null) {
                        "Missing format manifest in $url"
                    }
                }
                Files.move(download, cacheZip.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } finally {
                Files.deleteIfExists(download)
            }
        }
        sync {
            from(zipTree(cacheZip)) {
                if (commit) {
                    include("$prefix**")
                    eachFile { path = path.removePrefix(prefix) }
                    includeEmptyDirs = false
                }
            }
            into(destDir)
        }
        logger.lifecycle("Using declarative-format corpus: $ref")
    }
}

tasks.processTestResources {
    dependsOn(fetchPublishedFormats)
    from(rootProject.file("punit-core/src/test/resources/baselines/feotest")) {
        into("baselines/feotest")
    }
    from(publishedFormatsDir.map { it.dir("formats/corpus/valid") }) {
        include("contract-bound-passages.yaml")
        into("org/mavai/punit/decl/internal/run")
    }
}

tasks.test {
    dependsOn(fetchPublishedFormats)
    // The corpus is what the conformance tests read: a moved pin must
    // run them again, never reuse the result of the previous corpus.
    inputs.dir(publishedFormatsDir).withPropertyName("publishedFormats")
    // The corpus binds format-layer outcomes under an empty user
    // environment plus each case's requires: registrations. punit's
    // endpoint-less-provider veto is an environment fail-fast, not a
    // format refusal, so the harness provisions a placeholder endpoint
    // exactly as it provisions the registrations; nothing connects.
    // The decision corpus loads both deployment profiles without invoking them.
    environment("MAVAI_SYSTEM_ONE_PROFILES", """
        {"fixture":{"deployment":"local-museum","url":"http://127.0.0.1:1/v1/systemone"},
         "fixture-a":{"deployment":"local-a","url":"http://127.0.0.1:1/v1/systemone"},
         "fixture-b":{"deployment":"local-b","url":"http://127.0.0.1:1/v1/systemone"}}
    """.trimIndent())
    environment("MAVAI_LLM_ENDPOINT", "https://conformance.invalid/v1")
    environment("MAVAI_LLM_MODEL", "conformance-model")
    environment("MAVAI_LLM_API_KEY", "conformance-placeholder")
    systemProperty(
        "punit.formats.dir",
        publishedFormatsDir.get().asFile.resolve("formats").absolutePath
    )
}

// ---------------------------------------------------------------------------------

tasks.jar {
    manifest {
        attributes(
            "Implementation-Title" to "PUnit Decl",
            "Implementation-Version" to project.version,
            "Implementation-Vendor" to "mavai.org",
            "Automatic-Module-Name" to "org.mavai.punit.decl"
        )
    }
}

mavenPublishing {
    publishToMavenCentral()
    signAllPublications()

    coordinates("org.mavai", "punit-decl", version.toString())

    pom {
        name.set("PUnit Decl")
        description.set("Declarative authoring front-end for PUnit — the mavai contract and service-definition file reader")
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
