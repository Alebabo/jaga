# Releasing to Maven Central

`jaga-core` and `jaga-spring-boot-starter` are published to Maven Central as `io.github.alebabo:<module>`.
Demo and benchmark modules are not published. Publishing uses the
[vanniktech maven-publish plugin](https://vanniktech.github.io/gradle-maven-publish-plugin/central/) and the
Central Portal.

## One-time setup

1. Sign in at https://central.sonatype.com with the GitHub account `Alebabo`; the namespace `io.github.alebabo`
   is verified automatically.
2. Account → **Generate User Token**.
3. Create a signing key and publish the public part:

   ```bash
   gpg --full-generate-key
   gpg --keyserver keyserver.ubuntu.com --send-keys <KEY-ID>
   ```

4. Put the credentials into `~/.gradle/gradle.properties` (never into the repository):

   ```properties
   mavenCentralUsername=<token username>
   mavenCentralPassword=<token password>
   signingInMemoryKey=<gpg --export-secret-keys --armor KEY-ID, newlines as \n>
   signingInMemoryKeyPassword=<key passphrase>
   ```

## Release

```bash
./gradlew build
./gradlew publishToMavenCentral -PreleaseVersion=0.1.0
```

The upload appears under https://central.sonatype.com/publishing/deployments. Check it and press **Publish**
(releases are not published automatically). After a few minutes the artifacts are at
https://central.sonatype.com/artifact/io.github.alebabo/jaga-spring-boot-starter.

Then tag the release (`git tag v0.1.0`) and add it to `CHANGELOG.md`.

Without `-PreleaseVersion` the build stays on the `-SNAPSHOT` version; `./gradlew publishToMavenLocal` installs
that locally without signing.

## Using it

```kotlin
implementation("io.github.alebabo:jaga-spring-boot-starter:0.1.0")
```

```xml
<dependency>
  <groupId>io.github.alebabo</groupId>
  <artifactId>jaga-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```
