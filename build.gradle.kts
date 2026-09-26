import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent

plugins {
    java // TODO java launcher tasks
    id("io.papermc.paperweight.patcher") version "2.0.0-beta.20" // SPaper - bumped for MC 26.1.2 compat (was beta.19, pinned to 1.21.11-era Paper); compatible with the existing Gradle 9.4.1 wrapper, unlike beta.24+ which requires Gradle 9.7.1+
}

val paperMavenPublicUrl = "https://repo.papermc.io/repository/maven-public/"

paperweight {
    upstreams.paper {
        ref = providers.gradleProperty("paperCommit")

        patchFile {
            path = "paper-server/build.gradle.kts"
            outputFile = file("spaper-server/build.gradle.kts")
            patchFile = file("spaper-server/build.gradle.kts.patch")
        }
        patchFile {
            path = "paper-api/build.gradle.kts"
            outputFile = file("spaper-api/build.gradle.kts")
            patchFile = file("spaper-api/build.gradle.kts.patch")
        }
        patchDir("paperApi") {
            upstreamPath = "paper-api"
            excludes = setOf("build.gradle.kts")
            patchesDir = file("spaper-api/paper-patches")
            outputDir = file("paper-api")
        }
        // SPaper - paper-checkstyle/.checkstyle upstream wiring removed: neither exists
        // at the 1.21.11 Paper commit this fork targets (that infrastructure is newer
        // than 1.21.11), and SPaper had zero patches of its own against it anyway
        // (spaper-checkstyle was empty scaffolding). Re-add if SPaper ever moves to a
        // Paper commit new enough to have paper-checkstyle again.
    }
}

subprojects {
    apply(plugin = "java-library")
    apply(plugin = "maven-publish")

    extensions.configure<JavaPluginExtension> {
        toolchain {
            languageVersion = JavaLanguageVersion.of(21) // SPaper - match 1.21.11-era Paper's own Java requirement
        }
    }

    tasks.withType<JavaCompile> {
        options.encoding = Charsets.UTF_8.name()
        options.release = 21 // SPaper - match 1.21.11-era Paper's own Java requirement
        options.isFork = true
        options.compilerArgs.addAll(listOf("-Xlint:-deprecation", "-Xlint:-removal"))
    }
    tasks.withType<Javadoc> {
        options.encoding = Charsets.UTF_8.name()
    }
    tasks.withType<ProcessResources> {
        filteringCharset = Charsets.UTF_8.name()
    }
    tasks.withType<Test> {
        testLogging {
            showStackTraces = true
            exceptionFormat = TestExceptionFormat.FULL
            events(TestLogEvent.STANDARD_OUT)
        }
    }

    repositories {
        mavenCentral()
        maven(paperMavenPublicUrl)
    }

    // SPaper: no hosted Maven repo yet, publish tasks are local-only (publishToMavenLocal) until one exists.
}

tasks.register("printMinecraftVersion") {
    doLast {
        println(providers.gradleProperty("mcVersion").get().trim())
    }
}

tasks.register("printSPaperVersion") {
    doLast {
        println(project.version)
    }
}
