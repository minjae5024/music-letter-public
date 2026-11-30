import org.springframework.boot.gradle.plugin.SpringBootPlugin
import org.springframework.boot.gradle.tasks.run.BootRun

plugins {
    java
    id("org.springframework.boot") version "4.2.0"
}

group = "kr.musicletter"
version = "0.1.0"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    val bom = platform(SpringBootPlugin.BOM_COORDINATES)
    implementation(bom)
    annotationProcessor(bom)

    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-jackson")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-client")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-mysql")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation("org.springframework.boot:spring-boot-starter-session-data-redis")
    implementation("org.springframework.boot:spring-boot-starter-mail")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("io.micrometer:micrometer-registry-prometheus")
    runtimeOnly("com.mysql:mysql-connector-j")
    annotationProcessor("org.springframework.boot:spring-boot-configuration-processor")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-starter-security-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.testcontainers:testcontainers-mysql")
    testImplementation("com.redis:testcontainers-redis")
    testImplementation("com.icegreen:greenmail-junit5:2.1.15")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
}

// ── 프런트엔드(frontend/, React + Vite). 빌드 결과(build/frontend)를 jar 의 static/ 에 넣는다. ──
val windows = System.getProperty("os.name").lowercase().contains("windows")
val npm: List<String> = if (windows) listOf("cmd", "/c", "npm") else listOf("npm")
val frontendDir = layout.projectDirectory.dir("frontend")

val frontendInstall = tasks.register<Exec>("frontendInstall") {
    description = "Installs frontend dependencies (npm ci)."
    group = "frontend"
    workingDir = frontendDir.asFile
    inputs.files(frontendDir.file("package.json"), frontendDir.file("package-lock.json"))
    outputs.dir(frontendDir.dir("node_modules"))
    commandLine(npm + listOf("ci", "--no-audit", "--no-fund"))
}

val frontendBuild = tasks.register<Exec>("frontendBuild") {
    description = "Builds the React app into build/frontend."
    group = "frontend"
    dependsOn(frontendInstall)
    workingDir = frontendDir.asFile
    inputs.dir(frontendDir.dir("src"))
    inputs.dir(frontendDir.dir("public"))
    inputs.files(frontendDir.file("index.html"), frontendDir.file("vite.config.ts"), frontendDir.file("tsconfig.json"),
            frontendDir.file("package.json"))
    outputs.dir(layout.buildDirectory.dir("frontend"))
    commandLine(npm + listOf("run", "build"))
}

tasks.processResources {
    dependsOn(frontendBuild)
    from(layout.buildDirectory.dir("frontend")) {
        into("static")
    }
}

tasks.test {
    useJUnitPlatform {
        excludeTags("integration")
    }
    jvmArgs("-Duser.timezone=UTC", "-Dfile.encoding=UTF-8")
}

val integrationTest = tasks.register<Test>("integrationTest") {
    description = "Runs integration tests against MySQL and Redis containers (Docker required)."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform {
        includeTags("integration")
    }
    jvmArgs("-Duser.timezone=UTC", "-Dfile.encoding=UTF-8")
    shouldRunAfter(tasks.test)
}

tasks.check {
    dependsOn(integrationTest)
}

tasks.jar {
    enabled = false
}

tasks.bootJar {
    archiveFileName = "musicletter.jar"
}

// 판 표시: jar 의 META-INF/build-info.properties → /actuator/info(127.0.0.1:9083), 디스코드 일일 요약, deploy.sh 출력.
// 커밋은 GitHub Actions 의 GITHUB_SHA 에서 받는다. 로컬 빌드는 "local" 이고 시각을 빼서 매번 다시 만들지 않는다.
val ciCommit: String? = System.getenv("GITHUB_SHA")?.take(12)
springBoot {
    buildInfo {
        properties {
            additional.put("commit", ciCommit ?: "local")
        }
        if (ciCommit == null) {
            excludes.add("time")
        }
    }
}

tasks.named<BootRun>("bootRun") {
    systemProperty("spring.profiles.active", System.getenv("SPRING_PROFILES_ACTIVE") ?: "local")
    jvmArgs("-Duser.timezone=UTC", "-Dfile.encoding=UTF-8")
}
