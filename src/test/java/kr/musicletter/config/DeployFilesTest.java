package kr.musicletter.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.FileSystemResource;

/**
 * 배포 파일(env 예시·cloudflared·deploy.sh·backup.sh·.gitattributes·워크플로)이 앱 설정과 어긋나지 않는지 본다.
 * 컨테이너 쪽 파일(compose·ml-nginx·Dockerfile)은 DockerFilesTest 가 본다.
 * deploy.sh 의 동작 자체는 bash 로 deploy/test/deploy-sh-test.sh 가 본다(Gradle 은 돌리지 않는다). 여기서는 본문만 정적으로 본다.
 * Gradle 은 프로젝트 폴더에서 테스트를 돌린다.
 */
class DeployFilesTest {

    private static String read(String path) throws IOException {
        return Files.readString(Path.of(path), StandardCharsets.UTF_8);
    }

    private static Properties appYaml() {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new FileSystemResource("src/main/resources/application.yml"));
        return yaml.getObject();
    }

    /** bash 스크립트에서 "이름() {" 로 시작해 들여쓰기 없는 "}" 로 끝나는 함수 본문. */
    private static String function(String script, String name) {
        Matcher m = Pattern.compile("(?ms)^" + Pattern.quote(name) + "\\(\\) \\{$(.*?)^\\}$").matcher(script);
        assertThat(m.find()).as("function " + name).isTrue();
        return m.group(1);
    }

    @Test
    void 포트는_슬롯마다_환경_변수로_정하고_env_예시에는_두지_않는다() throws IOException {
        // 앱은 같은 이름의 환경 변수로 포트를 정한다(슬롯 값은 compose.yml, DockerFilesTest).
        Properties app = appYaml();
        assertThat(app.getProperty("server.port")).isEqualTo("${ML_PORT:8083}");
        assertThat(app.getProperty("management.server.port")).isEqualTo("${ML_MANAGEMENT_PORT:9083}");
        String example = read("deploy/musicletter.env.example");
        assertThat(example).doesNotContainPattern("(?m)^ML_PORT=").doesNotContainPattern("(?m)^ML_MANAGEMENT_PORT=");
        // 메일 모드(smtp·log·disabled)는 예시에 주석으로 둔다(기본 smtp).
        assertThat(example).containsPattern("(?m)^#ML_MAIL_MODE=smtp$");
    }

    @Test
    void cloudflared_는_ml_nginx_로_보내고_관리_경로는_404_로_막는다() throws IOException {
        String ingress = read("deploy/cloudflared-ingress.yml");
        assertThat(ingress).contains("service: http://localhost:8080").doesNotContain("localhost:8083")
                .containsPattern("path: \\^/\\(admin\\|api/admin\\|actuator\\)");
    }

    @Test
    void 배포_스크립트는_헬스를_본_뒤_업스트림을_바꾸고_nginx_검사_뒤_reload_하며_옛_슬롯은_그_뒤에_끈다() throws IOException {
        String deploy = read("deploy/deploy.sh");

        String activate = function(deploy, "activate");
        assertThat(activate.indexOf("wait_healthy")).isNotNegative().isLessThan(activate.indexOf("switch_upstream"));
        assertThat(activate.indexOf("switch_upstream")).isLessThan(activate.indexOf("stop_slot \"$old\""));
        String switching = function(deploy, "switch_upstream");
        assertThat(switching.indexOf("docker exec \"$NGINX\" nginx -t")).isNotNegative()
                .isLessThan(switching.indexOf("docker exec \"$NGINX\" nginx -s reload"));
        // 배포는 이미지 준비 → 덤프 → 기록 → activate 순서다.
        String deployNew = function(deploy, "deploy_new");
        assertThat(deployNew.indexOf("prepare_image")).isNotNegative()
                .isLessThan(deployNew.indexOf("backup.sh\" pre-deploy"));
        assertThat(deployNew.indexOf("backup.sh\" pre-deploy")).isLessThan(deployNew.indexOf("stage \""));
        assertThat(deployNew.indexOf("stage \"")).isLessThan(deployNew.indexOf("activate "));

        // if·|| 안에서 부른 함수에서는 bash 가 set -e 를 끄므로, set -e 는 맨 위 한 번뿐이고 함수는 반환값으로 올린다.
        assertThat(deploy.lines().filter(l -> l.strip().startsWith("set -e")).toList())
                .containsExactly("set -euo pipefail");
        // 업스트림 파일은 ml-nginx 가 폴더째 붙인 곳에 있다(슬롯 주소가 compose.yml 과 같은지는 DockerFilesTest).
        assertThat(deploy).contains("UPSTREAM=\"$APP_DIR/nginx-upstream/upstream.conf\"", "NGINX=ml-nginx",
                "COMPOSE_FILE=\"$APP_DIR/docker/compose.yml\"");
        assertThat(deploy).contains("flock -n", "DEPLOY OK", "DEPLOY FAILED", "ROLLBACK OK", "ROLLBACK FAILED",
                "export LC_ALL=C");
        // bash 테스트가 바꾸는 줄.
        assertThat(deploy).containsPattern("(?m)^ROOT=$");
        assertThat(read("deploy/test/deploy-sh-test.sh")).contains("s#^ROOT=\\$#ROOT=$ROOT#");
    }

    @Test
    void 리눅스에서_도는_파일은_LF로_고정하고_워크플로는_bash로_gradlew를_부른다() throws IOException {
        String attributes = read(".gitattributes");
        assertThat(attributes).containsPattern("(?m)^/gradlew\\s+text eol=lf$")
                .containsPattern("(?m)^\\*\\.sh\\s+text eol=lf$")
                .containsPattern("(?m)^deploy/\\*\\*\\s+text eol=lf$")
                .containsPattern("(?m)^/Dockerfile\\s+text eol=lf$");
        for (String file : List.of("gradlew", "deploy/deploy.sh", "deploy/backup.sh", "deploy/ml-sql.sh",
                "deploy/test/deploy-sh-test.sh", "deploy/test/docker-stack-test.sh", "deploy/docker/compose.yml",
                "deploy/docker/nginx/musicletter.conf", "Dockerfile", "deploy/cloudflared-ingress.yml",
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
        assertThat(ci).contains("branches-ignore: [main, \"dependabot/**\"]").contains("pull_request:")
                .doesNotContain("branches: [main]");
    }

    /** 회귀: 실행마다 jar 를 아티팩트로 올려 저장 공간 한도가 차면, 빌드가 통과해도 CI 가 실패로 끝났다. */
    @Test
    void CI는_실패했을_때의_테스트_보고서만_올린다() throws IOException {
        String ci = read(".github/workflows/ci.yml");
        assertThat(ci).doesNotContain("musicletter.jar").doesNotContain("build/libs");
        assertThat(ci.split("uses: actions/upload-artifact@", -1)).hasSize(2);
        assertThat(ci).containsPattern("if: failure\\(\\)\\s*\\n\\s+uses: actions/upload-artifact@");
    }

    @Test
    void 배포는_커밋을_넘기고_스크립트는_되돌리기와_배포_전_덤프를_한다() throws IOException {
        String workflow = read(".github/workflows/deploy.yml");
        assertThat(workflow).contains("echo \"tag=${GITHUB_SHA::12}\"", "sudo /opt/musicletter/deploy.sh $args",
                "args=\"$TAG\"", "args=\"pull $TAG\"");
        // 레지스트리 토큰은 SSH 의 stdin 으로만 넘긴다(서버의 명령줄·ps·로그에 남지 않게).
        assertThat(workflow).contains("printf '%s\\n%s\\n' \"$REGISTRY_USER\" \"$REGISTRY_TOKEN\"", "packages: write")
                .doesNotContainPattern("deploy\\.sh[^\\n]*REGISTRY_TOKEN");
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
        // 덤프는 임시 파일로만 받는다(실패하면 반쪽 파일이 백업 이름으로 남지 않게). 줄 이음(\)은 다음 줄과 붙여 본다.
        String dumpCommand = lines.get(dump).endsWith("\\") ? lines.get(dump) + " " + lines.get(dump + 1) : lines.get(dump);
        assertThat(dumpCommand).endsWith("| gzip > \"$TMP\"");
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
