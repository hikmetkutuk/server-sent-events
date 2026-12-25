import com.diffplug.gradle.spotless.SpotlessExtension
import org.springframework.boot.gradle.plugin.SpringBootPlugin

plugins {
    id("org.springframework.boot") version "4.2.1" apply false
    id("com.diffplug.spotless") version "8.12.0" apply false
    id("com.github.node-gradle.node") version "7.1.0" apply false
}

allprojects {
    group = "com.hikmetkutuk.sse"
    version = "1.0.0"
}

// `web` is a Node project; everything below applies to the Java modules only. Each of them applies
// the plugins itself, and the shared settings follow as soon as a plugin is there.
configure(listOf(project(":app"), project(":client"))) {
    pluginManager.withPlugin("java") {
        extensions.configure<JavaPluginExtension> {
            toolchain {
                languageVersion = JavaLanguageVersion.of(25)
            }
        }

        // The Spring Boot BOM pins every library version, also for `client`, which is not a Boot app.
        dependencies {
            add(JavaPlugin.IMPLEMENTATION_CONFIGURATION_NAME, platform(SpringBootPlugin.BOM_COORDINATES))
            add(JavaPlugin.TEST_IMPLEMENTATION_CONFIGURATION_NAME, "org.junit.jupiter:junit-jupiter")
            add(JavaPlugin.TEST_IMPLEMENTATION_CONFIGURATION_NAME, "org.assertj:assertj-core")
            add(JavaPlugin.TEST_RUNTIME_ONLY_CONFIGURATION_NAME, "org.junit.platform:junit-platform-launcher")
        }

        tasks.withType<JavaCompile>().configureEach {
            options.encoding = "UTF-8"
            options.compilerArgs.addAll(listOf("-Xlint:all", "-Werror", "-parameters"))
        }

        tasks.withType<Test>().configureEach {
            useJUnitPlatform()
        }
    }

    pluginManager.withPlugin("com.diffplug.spotless") {
        extensions.configure<SpotlessExtension> {
            java {
                googleJavaFormat("2.0.0")
                removeUnusedImports()
                trimTrailingWhitespace()
                endWithNewline()
            }
        }
    }
}
