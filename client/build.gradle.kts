// Plain Java command-line SSE consumer built on WebClient. Knows the protocol, not the server code.
plugins {
    java
    application
    id("com.diffplug.spotless")
}

dependencies {
    implementation("org.springframework:spring-webflux")
    implementation("io.projectreactor.netty:reactor-netty-http")
    implementation("tools.jackson.core:jackson-databind")
    // The Reactor Netty connector of WebClient implements a lifecycle interface from here.
    runtimeOnly("org.springframework:spring-context")

    testImplementation("io.projectreactor:reactor-test")
}

application {
    mainClass = "com.hikmetkutuk.sse.client.SseClientApplication"
    // Netty loads its native transport.
    applicationDefaultJvmArgs = listOf("--enable-native-access=ALL-UNNAMED")
}
