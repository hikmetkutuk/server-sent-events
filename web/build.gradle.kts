// Vite + TypeScript UI. Gradle downloads Node, so no local Node installation is needed.
import com.github.gradle.node.npm.task.NpmTask

plugins {
    base
    id("com.github.node-gradle.node")
}

node {
    version = "26.15.1"
    download = true
    // The Node repository is declared in settings.gradle.kts (FAIL_ON_PROJECT_REPOS).
    distBaseUrl = null
    // Installs exactly what package-lock.json says; use `npm install` to change dependencies.
    npmInstallCommand = "ci"
}

val sources = files(
    "src",
    "index.html",
    "package.json",
    "package-lock.json",
    "tsconfig.json",
    "vite.config.ts",
)

val npmBuild = tasks.register<NpmTask>("npmBuild") {
    group = LifecycleBasePlugin.BUILD_GROUP
    description = "Builds the UI into web/dist."
    dependsOn(tasks.npmInstall)
    args = listOf("run", "build")
    inputs.files(sources).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.dir("dist")
}

val npmCheck = tasks.register<NpmTask>("npmCheck") {
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    description = "Runs the type check, unit tests and format check."
    dependsOn(tasks.npmInstall)
    args = listOf("run", "check")
    inputs.files(sources).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(
        "test",
        "e2e",
        "scripts",
        "playwright.config.ts",
        "tsconfig.src.json",
        ".prettierrc.json",
        ".prettierignore",
    ).withPathSensitivity(PathSensitivity.RELATIVE)
    val marker = layout.buildDirectory.file("npm-check.ok")
    outputs.file(marker)
    doLast { marker.get().asFile.writeText("ok") }
}

tasks.check { dependsOn(npmCheck) }
tasks.assemble { dependsOn(npmBuild) }
tasks.clean { delete("dist") }

// The role-based configuration API is still incubating in Gradle.
@Suppress("UnstableApiUsage")
configurations.consumable("dist")
artifacts.add("dist", layout.projectDirectory.dir("dist")) { builtBy(npmBuild) }
