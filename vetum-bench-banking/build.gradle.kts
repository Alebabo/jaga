plugins {
    id("org.springframework.boot")
}

description = "Concurrent agents moving money: raw JDBC vs Vetum, on embedded Postgres"

dependencies {
    implementation(project(":vetum-spring-boot-starter"))
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("io.zonky.test:embedded-postgres:2.2.3")
    runtimeOnly("io.zonky.test.postgres:embedded-postgres-binaries-windows-amd64:18.7.0")
    runtimeOnly("io.zonky.test.postgres:embedded-postgres-binaries-linux-amd64:18.7.0")
    runtimeOnly("io.zonky.test.postgres:embedded-postgres-binaries-darwin-arm64v8:18.7.0")
    runtimeOnly("org.postgresql:postgresql")
}

tasks.named<org.springframework.boot.gradle.tasks.run.BootRun>("bootRun") {
    jvmArgs("-Xmx1g")
}
