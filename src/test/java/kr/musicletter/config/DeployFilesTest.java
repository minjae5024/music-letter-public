package kr.musicletter.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.core.io.FileSystemResource;

/**
 * 배포 파일(systemd 유닛·.gitattributes·워크플로)이 앱 설정과 어긋나지 않는지 본다.
 * Gradle 은 프로젝트 폴더에서 테스트를 돌린다.
 */
class DeployFilesTest {

    /** README "JVM 메모리 확인"의 로컬 실측(카드 88장 렌더 뒤 힙 밖 약 365MB)에 여유를 조금 더한 값. */
    private static final long MEASURED_OFF_HEAP_MB = 370;

    private static String read(String path) throws IOException {
        return Files.readString(Path.of(path), StandardCharsets.UTF_8);
    }

    /** 유닛 파일의 키=값(주석 제외, 같은 키는 마지막 값). */
    private static Map<String, String> unit() throws IOException {
        Map<String, String> out = new LinkedHashMap<>();
        for (String line : read("deploy/musicletter.service").split("\n")) {
            int eq = line.indexOf('=');
            if (!line.startsWith("#") && eq > 0) {
                out.put(line.substring(0, eq).strip(), line.substring(eq + 1).strip());
            }
        }
        return out;
    }

    private static Properties appYaml() {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new FileSystemResource("src/main/resources/application.yml"));
        return yaml.getObject();
    }

    private static long megabytes(String execStart, String regex) {
        Matcher m = Pattern.compile(regex).matcher(execStart);
        assertThat(m.find()).as(regex).isTrue();
        long n = Long.parseLong(m.group(1));
        return m.group(2).equalsIgnoreCase("g") ? n * 1024 : n;
    }

    @Test
    void 앱의_종료_단계가_systemd_대기_시간_안에_끝난다() throws IOException {
        Properties app = appYaml();
        Duration web = DurationStyle.detectAndParse(app.getProperty("spring.lifecycle.timeout-per-shutdown-phase"));
        Duration jobs = DurationStyle.detectAndParse(
                app.getProperty("spring.task.scheduling.shutdown.await-termination-period"));
        long stop = Long.parseLong(unit().get("TimeoutStopSec"));

        assertThat(app.getProperty("spring.task.scheduling.shutdown.await-termination")).isEqualTo("true");
        // 넘으면 SIGKILL 로 끝나 Redis 잡 락이 TTL 동안 남는다.
        assertThat(web.plus(jobs).toSeconds()).isLessThan(stop);
    }

    @Test
    void JVM_힙과_실측_힙_밖_메모리가_MemoryMax_안에_들어간다() throws IOException {
        Map<String, String> unit = unit();
        String exec = unit.get("ExecStart");

        assertThat(exec).contains("-XX:+ExitOnOutOfMemoryError", "-XX:MaxMetaspaceSize=", "-XX:MaxDirectMemorySize=");
        long heap = megabytes(exec, "-Xmx(\\d+)([mMgG])");
        long max = megabytes(unit.get("MemoryMax"), "^(\\d+)([MG])$");
        // 10% 는 남겨 둔다(리눅스와 로컬의 차이, 글꼴 캐시 증가).
        assertThat(heap + MEASURED_OFF_HEAP_MB).isLessThanOrEqualTo(max * 9 / 10);
    }

    @Test
    void 리눅스에서_도는_파일은_LF로_고정하고_워크플로는_bash로_gradlew를_부른다() throws IOException {
        String attributes = read(".gitattributes");
        assertThat(attributes).containsPattern("(?m)^/gradlew\\s+text eol=lf$")
                .containsPattern("(?m)^\\*\\.sh\\s+text eol=lf$")
                .containsPattern("(?m)^deploy/\\*\\*\\s+text eol=lf$");
        for (String file : List.of("gradlew", "deploy/deploy.sh", "deploy/backup.sh", "deploy/musicletter.service",
                "deploy/musicletter.env.example")) {
            assertThat(read(file)).as(file).doesNotContain("\r");
        }
        for (String workflow : List.of(".github/workflows/ci.yml", ".github/workflows/deploy.yml")) {
            String text = read(workflow);
            assertThat(text).as(workflow).contains("run: bash ./gradlew ").doesNotContain("run: ./gradlew");
        }
    }

    @Test
    void 배포는_커밋을_넘기고_스크립트는_되돌리기와_배포_전_덤프를_한다() throws IOException {
        assertThat(read(".github/workflows/deploy.yml")).contains("sudo /opt/musicletter/deploy.sh ${GITHUB_SHA::12}");
        String deploy = read("deploy/deploy.sh");
        assertThat(deploy).contains("backup.sh\" pre-deploy", "rollback)", "ROLLBACK OK", "ROLLBACK FAILED");
        assertThat(read("deploy/backup.sh")).contains("pre-deploy)");
    }
}
