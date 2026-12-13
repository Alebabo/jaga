plugins {
    id("org.springframework.boot")
}

description = "Demo: procurement data (suppliers, parts, prices) behind Vetum"

dependencies {
    implementation(project(":vetum-spring-boot-starter"))
    implementation("org.springframework.ai:spring-ai-starter-mcp-server-webmvc")
    runtimeOnly("com.h2database:h2")
    runtimeOnly("org.postgresql:postgresql")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
}
