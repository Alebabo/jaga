val springBootVersion = "4.2.0"
val springAiVersion = "2.1.0"

plugins {
    id("org.springframework.boot") version "4.2.0" apply false
    id("com.vanniktech.maven.publish") version "0.37.0" apply false
}

allprojects {
    group = "io.github.alebabo"
    // Releases: ./gradlew publishToMavenCentral -PreleaseVersion=0.1.0
    version = providers.gradleProperty("releaseVersion").getOrElse("0.1.0-SNAPSHOT")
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

// Only the library modules go to Maven Central; demo and benchmark stay local.
configure(listOf(project(":jaga-core"), project(":jaga-spring-boot-starter"))) {
    apply(plugin = "com.vanniktech.maven.publish")

    extensions.configure<com.vanniktech.maven.publish.MavenPublishBaseExtension> {
        publishToMavenCentral()
        signAllPublications()
        coordinates(group.toString(), name, version.toString())
        pom {
            name.set(project.name)
            description.set(project.description)
            url.set("https://github.com/Alebabo/jaga")
            inceptionYear.set("2026")
            licenses {
                license {
                    name.set("Apache License, Version 2.0")
                    url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                }
            }
            developers {
                developer {
                    id.set("alebabo")
                    name.set("Alessandro Bonanno")
                    url.set("https://github.com/Alebabo")
                }
            }
            scm {
                url.set("https://github.com/Alebabo/jaga")
                connection.set("scm:git:https://github.com/Alebabo/jaga.git")
                developerConnection.set("scm:git:ssh://git@github.com/Alebabo/jaga.git")
            }
        }
    }
}
