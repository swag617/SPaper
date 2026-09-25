version = "1.0.0-SNAPSHOT"

// SwagAPI is only published to mavenLocal (no hosted Maven repo yet), so it must be
// declared here rather than in the root project's repositories{} block, which would
// force mavenLocal() on every SPaper subproject. See CONTRIBUTING.md's "Publishing to
// Maven local" section - this mirrors what an external plugin consuming spaper-api
// would do, just from inside the same repo.
repositories {
    mavenLocal()
}

dependencies {
    compileOnly(project(":spaper-api"))
    // SwagAPI - optional/soft integration only, see plugin.yml's dependencies.server block
    // and SPaperDashboardPlugin#hookSwagAPI's presence check before any SwagAPI type is used.
    compileOnly("com.SwagDev:SwagAPI:1.0.9")
}

tasks.processResources {
    val apiVersion = rootProject.providers.gradleProperty("mcVersion").get()
    val props = mapOf(
        "version" to project.version,
        "apiversion" to "\"$apiVersion\"",
    )
    inputs.properties(props)
    filesMatching("paper-plugin.yml") {
        expand(props)
    }
}
