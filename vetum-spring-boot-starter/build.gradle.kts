description = "Exposes Spring Data repositories as governed MCP tools with staged writes"

dependencies {
    api(project(":vetum-core"))
    api("org.springframework.boot:spring-boot-starter-data-jpa")
    api("org.springframework.boot:spring-boot-starter-webmvc")
    api("org.springframework.ai:spring-ai-model")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testRuntimeOnly("com.h2database:h2")
}
