// Plain Java command-line SSE consumer built on WebClient. Knows the protocol, not the server code.
dependencies {
    implementation("org.springframework:spring-webflux")
    implementation("io.projectreactor.netty:reactor-netty-http")
    implementation("tools.jackson.core:jackson-databind")
}
