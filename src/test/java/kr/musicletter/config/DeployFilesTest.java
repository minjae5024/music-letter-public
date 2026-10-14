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
                "deploy/musicletter.env.example", "deploy/backup.env.example")) {
            assertThat(read(file)).as(file).doesNotContain("\r");
        }
        for (String workflow : List.of(".github/workflows/ci.yml", ".github/workflows/deploy.yml")) {
            String text = read(workflow);
            assertThat(text).as(workflow).contains("run: bash ./gradlew ").doesNotContain("run: ./gradlew");
        }
    }

    @Test
    void main_푸시는_배포_워크플로가_받고_CI는_그_밖의_푸시와_PR만_돈다() throws IOException {
        // 두 워크플로가 같은 빌드를 두 번 돌리지 않게 트리거를 나눈다. 수동 실행은 배포 쪽에 남긴다.
        String deploy = read(".github/workflows/deploy.yml");
        assertThat(deploy).containsPattern("(?m)^on:\\s*\\n\\s+push:\\s*\\n\\s+branches: \\[main\\]")
                .contains("workflow_dispatch:");
        String ci = read(".github/workflows/ci.yml");
        assertThat(ci).contains("branches-ignore: [main]").contains("pull_request:")
                .doesNotContain("branches: [main]");
    }

    @Test
    void 배포는_커밋을_넘기고_스크립트는_되돌리기와_배포_전_덤프를_한다() throws IOException {
        assertThat(read(".github/workflows/deploy.yml")).contains("sudo /opt/musicletter/deploy.sh ${GITHUB_SHA::12}");
        String deploy = read("deploy/deploy.sh");
        assertThat(deploy).contains("backup.sh\" pre-deploy", "rollback)", "ROLLBACK OK", "ROLLBACK FAILED");
        assertThat(read("deploy/backup.sh")).contains("pre-deploy)");
    }

    /** 주석을 뺀 스크립트 줄(앞뒤 공백 제거). */
    private static List<String> codeLines(String path) throws IOException {
        return read(path).lines().map(String::strip).filter(l -> !l.isEmpty() && !l.startsWith("#")).toList();
    }

    private static int firstLine(List<String> lines, String needle) {
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).contains(needle)) {
                return i;
            }
        }
        throw new AssertionError("not found: " + needle);
    }

    @Test
    void 백업은_임시_이름으로_덤프하고_끝까지_받았을_때만_이름을_바꾼다() throws IOException {
        List<String> lines = codeLines("deploy/backup.sh");

        assertThat(lines).contains("set -euo pipefail");
        int dump = firstLine(lines, "mysqldump ");
        // 덤프는 임시 파일로만 받는다(실패하면 반쪽 파일이 백업 이름으로 남지 않게).
        assertThat(lines.get(dump)).endsWith("| gzip > \"$TMP\"");
        assertThat(firstLine(lines, "gzip -t \"$TMP\"")).isGreaterThan(dump);
        assertThat(firstLine(lines, "mv -f \"$TMP\" \"$DIR/$NAME\"")).isGreaterThan(firstLine(lines, "-- Dump completed"));
        // 서버 보관 7일(처리방침). -mtime 은 날 수를 내림하므로 분 단위로 센다.
        assertThat(read("deploy/backup.sh")).contains("pre-deploy)", "LOCAL_DAYS=7",
                "LOCAL_MINUTES=$((LOCAL_DAYS * 24 * 60))", "-mmin +\"$LOCAL_MINUTES\" -delete");
    }

    @Test
    void 집_밖_백업은_암호문만_올리고_배포_전_덤프는_올리지_않는다() throws IOException {
        List<String> lines = codeLines("deploy/backup.sh");
        List<String> rclone = lines.stream().filter(l -> l.startsWith("rclone ")).toList();

        assertThat(rclone).isNotEmpty().allSatisfy(l -> assertThat(l).matches("rclone (copyto|delete) .*"));
        // 올리는 것은 암호화한 $WORK/*.age 뿐이다.
        assertThat(rclone.stream().filter(l -> l.startsWith("rclone copyto")))
                .isNotEmpty().allSatisfy(l -> assertThat(l).matches("rclone copyto \"\\$WORK/[^\"]+\\.age\" \".+\\.age\""));
        int encrypt = firstLine(lines, "encrypt \"$DIR/$NAME\"");
        int upload = firstLine(lines, "rclone copyto");
        assertThat(encrypt).isLessThan(upload);
        // 암호화 결과가 age 머리글로 시작하는지 확인한 뒤에만 올린다.
        assertThat(lines).anySatisfy(l -> assertThat(l).contains("= \"age-encryption.org/v1\""));
        // 배포 전 덤프는 업로드 단계 전에 끝난다(구글 쪽 장애로 배포가 막히지 않게).
        int preDeployExit = firstLine(lines, "if [ \"$MODE\" = pre-deploy ]");
        assertThat(lines.get(preDeployExit + 2)).isEqualTo("exit 0");
        assertThat(preDeployExit).isLessThan(firstLine(lines, "STAGE=config"));
        // 외부 사본은 30일 지나면 휴지통을 거치지 않고 지운다(처리방침의 보관 기간).
        assertThat(read("deploy/backup.sh")).contains("REMOTE_DAYS=30", "--min-age \"${REMOTE_DAYS}d\"",
                "--drive-use-trash=false");
    }

    @Test
    void 백업_스크립트는_설정_파일을_실행하지_않고_주소를_명령줄에_넣지_않는다() throws IOException {
        List<String> lines = codeLines("deploy/backup.sh");

        assertThat(lines).noneSatisfy(l -> assertThat(l).matches("(source|\\.) .*"));
        // 웹훅·핑 주소는 curl 설정(표준 입력)으로만 넘긴다(ps 로 보이지 않게).
        assertThat(lines.stream().filter(l -> l.matches(".*\\bcurl -.*")))
                .isNotEmpty().allSatisfy(l -> assertThat(l).contains(" -K - "));
        assertThat(read("deploy/backup.sh")).contains("ML_DISCORD_WEBHOOK_URL", "/etc/musicletter.env",
                "/etc/musicletter-backup.env");
        assertThat(read("deploy/backup.env.example")).contains("\nML_BACKUP_AGE_RECIPIENT=\n",
                "\nML_BACKUP_RCLONE_DEST=\n", "\nML_BACKUP_PING_URL=\n");
    }
}
