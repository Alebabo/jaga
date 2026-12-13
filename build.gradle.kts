val springBootVersion = "4.2.0"
val springAiVersion = "2.1.0"

plugins {
    id("org.springframework.boot") version "4.2.0" apply false
}

allprojects {
    group = "io.github.alebabo"
    version = "0.1.0-SNAPSHOT"
    repositories { mavenCentral() }
}

subprojects {
    apply(plugin = "java-library")

    dependencies {
        "implementation"(platform("org.springframework.boot:spring-boot-dependencies:$springBootVersion"))
        "implementation"(platform("org.springframework.ai:spring-ai-bom:$springAiVersion"))
        "testImplementation"(platform("org.springframework.boot:spring-boot-dependencies:$springBootVersion"))
        "testImplementation"("org.junit.jupiter:junit-jupiter")
        "testImplementation"("org.assertj:assertj-core")
        "testRuntimeOnly"("org.junit.platform:junit-platform-launcher")
    }

    tasks.withType<JavaCompile> {
        options.release = 21
        options.compilerArgs.add("-parameters")
    }
    tasks.withType<Test> { useJUnitPlatform() }
}
