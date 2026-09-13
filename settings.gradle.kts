import java.util.Locale

pluginManagement {
    repositories {
        gradlePluginPortal()
        maven("https://repo.papermc.io/repository/maven-public/")
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

if (!file(".git").exists()) {
    val errorText = """

        =====================[ ERROR ]=====================
         The SPaper project directory is not a properly cloned Git repository.

         In order to build SPaper from source you must clone
         the SPaper repository using Git, not download a code
         zip from GitHub.

         See https://github.com/swag617/SPaper/blob/HEAD/CONTRIBUTING.md
         for further information on building and modifying SPaper.
        ===================================================
    """.trimIndent()
    error(errorText)
}

rootProject.name = "spaper"
// SPaper - "spaper-checkstyle" dropped: that upstream infrastructure doesn't exist
// at the 1.21.11 Paper commit this fork targets, and it was empty scaffolding anyway.
for (name in listOf("spaper-api", "spaper-server")) {
    val projName = name.lowercase(Locale.ENGLISH)
    include(projName)
    findProject(":$projName")!!.projectDir = file(name)
}

optionalInclude("test-plugin")

fun optionalInclude(name: String, op: (ProjectDescriptor.() -> Unit)? = null) {
    val settingsFile = file("$name.settings.gradle.kts")
    if (settingsFile.exists()) {
        apply(from = settingsFile)
        findProject(":$name")?.let { op?.invoke(it) }
    } else {
        settingsFile.writeText(
            """
            // Uncomment to enable the '$name' project
            // include(":$name")

            """.trimIndent()
        )
    }
}

gradle.lifecycle.beforeProject {
    val mcVersion = providers.gradleProperty("mcVersion").get().trim()
    val spaperChannel = providers.gradleProperty("channel").get().trim()
    val spaperBuildNumber = providers.environmentVariable("BUILD_NUMBER").orNull?.trim()?.toInt()
    val versionString = if (spaperBuildNumber == null) {
        "$mcVersion.local-SNAPSHOT"
    } else {
        "$mcVersion.build.$spaperBuildNumber-${spaperChannel.lowercase()}"
    }
    version = versionString
}
