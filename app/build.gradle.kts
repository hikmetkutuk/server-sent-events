// Spring Boot WebFlux: SSE streams, orders, lab panel, event store, metrics. Serves the `web` UI.
plugins {
    java
    id("com.diffplug.spotless")
    id("org.springframework.boot")
}

// Resolves the built UI through a configuration, so `app` never reaches into the `web` project.
// The role-based configuration API is still incubating in Gradle.
@Suppress("UnstableApiUsage")
val webDist = configurations.dependencyScope("webDist")

@Suppress("UnstableApiUsage")
val webDistFiles = configurations.resolvable("webDistFiles") { extendsFrom(webDist.get()) }

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-data-redis-reactive")
    implementation("org.springframework.boot:spring-boot-starter-webflux")

    testImplementation("org.springframework.boot:spring-boot-starter-webflux-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")

    add(webDist.name, project(path = ":web", configuration = "dist"))
}

tasks.processResources {
    from(webDistFiles) { into("static") }
}
