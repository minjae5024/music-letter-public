package kr.musicletter.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.core.io.FileSystemResource;

/**
 * 컨테이너 운영 파일(Dockerfile·deploy/docker/compose.yml·ml-nginx 설정·deploy.sh·docker 프로필·Ansible 변수)이 서로 맞는지 본다.
 * 서브넷·고정 IP·포트는 다섯 곳에 흩어져 있어 하나만 바꾸면 관리 접근이나 블루그린 전환이 조용히 깨진다.
 * 실제로 띄워 보는 것은 deploy/test/docker-stack-test.sh(Linux Docker)다. 여기서는 본문만 정적으로 본다.
 */
class DockerFilesTest {

    private static final String COMPOSE = "deploy/docker/compose.yml";

    /** README "JVM 메모리 확인"의 로컬 실측(카드 88장 렌더 뒤 힙 밖 약 365MB)에 여유를 조금 더한 값. */
    private static final long MEASURED_OFF_HEAP_MB = 370;

    private static String read(String path) throws IOException {
        return Files.readString(Path.of(path), StandardCharsets.UTF_8);
    }

    private static Properties yaml(String path) {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new FileSystemResource(path));
        return yaml.getObject();
    }

    /** bash 스크립트의 NAME=값 한 줄. */
    private static String shellVar(String script, String name) {
        Matcher m = Pattern.compile("(?m)^" + name + "=(\\S+)$").matcher(script);
        assertThat(m.find()).as(name).isTrue();
        return m.group(1);
    }

    @Test
    void 서브넷과_게이트웨이가_앱의_신뢰_프록시와_관리_대역에_맞는다() {
        Properties compose = yaml(COMPOSE);
        assertThat(compose.getProperty("networks.ml.ipam.config[0].subnet")).isEqualTo("172.31.240.0/24");
        assertThat(compose.getProperty("networks.ml.ipam.config[0].gateway")).isEqualTo("172.31.240.1");

        Properties docker = yaml("src/main/resources/application-docker.yml");
        String proxies = docker.getProperty("server.tomcat.remoteip.internal-proxies");
        // 게이트웨이(호스트에서 온 요청)와 nginx 컨테이너는 신뢰 프록시, 바깥 주소는 아니다.
        for (String ip : List.of("172.31.240.1", "172.31.240.10", "127.0.0.1")) {
            assertThat(ip).as(ip).matches(proxies);
        }
        assertThat("203.0.113.5").doesNotMatch(proxies);
        assertThat("172.31.241.1").doesNotMatch(proxies);
        // 관리 대역에는 게이트웨이 하나만 더한다(서버 env 의 ML_ADMIN_CIDRS 는 덮어쓰지 않는다).
        assertThat(docker.getProperty("ml.security.admin-cidrs")).startsWith("${ML_ADMIN_CIDRS:")
                .endsWith(",172.31.240.1/32");
        assertThat(docker.getProperty("management.server.address")).isEqualTo("0.0.0.0");
    }

    @Test
    void 슬롯_주소와_포트가_compose_deploy_sh_Ansible_에서_같다() throws IOException {
        Properties compose = yaml(COMPOSE);
        String deploy = read("deploy/deploy.sh");
        String vars = read("deploy/ansible/group_vars/all/main.yml");

        assertThat(compose.getProperty("services.app-blue.networks.ml.ipv4_address")).isEqualTo(shellVar(deploy, "BLUE_IP"));
        assertThat(compose.getProperty("services.app-green.networks.ml.ipv4_address"))
                .isEqualTo(shellVar(deploy, "GREEN_IP"));
        assertThat(compose.getProperty("services.app-blue.environment.ML_PORT")).isEqualTo(shellVar(deploy, "BLUE_PORT"));
        assertThat(compose.getProperty("services.app-green.environment.ML_PORT")).isEqualTo(shellVar(deploy, "GREEN_PORT"));
        assertThat(compose.getProperty("services.app-blue.environment.ML_MANAGEMENT_PORT"))
                .isEqualTo(shellVar(deploy, "BLUE_MANAGEMENT_PORT"));
        assertThat(compose.getProperty("services.app-green.environment.ML_MANAGEMENT_PORT"))
                .isEqualTo(shellVar(deploy, "GREEN_MANAGEMENT_PORT"));
        // 호스트에서는 같은 번호로 보인다(deploy.sh 가 127.0.0.1:<포트>/healthz 를 본다).
        assertThat(compose.getProperty("services.app-blue.ports[0]")).isEqualTo("127.0.0.1:8083:8083");
        assertThat(compose.getProperty("services.app-green.ports[0]")).isEqualTo("127.0.0.1:8084:8084");
        assertThat(compose.getProperty("services.nginx.ports[0]")).isEqualTo("127.0.0.1:8080:8080");

        // 앱이 붙는 DB·Redis 주소와 Ansible 이 만드는 DB 사용자의 호스트 범위.
        assertThat(compose.getProperty("x-app.environment.ML_DB_URL"))
                .contains("//" + compose.getProperty("services.mysql.networks.ml.ipv4_address") + ":3306/musicletter");
        assertThat(compose.getProperty("x-app.environment.ML_REDIS_HOST"))
                .isEqualTo(compose.getProperty("services.redis.networks.ml.ipv4_address"));
        assertThat(vars).contains("stack_first_upstream: " + shellVar(deploy, "BLUE_IP") + ":" + shellVar(deploy, "BLUE_PORT"),
                "stack_db_host: 172.31.240.%", "stack_mysql_container: ml-mysql",
                "stack_nginx_container: " + shellVar(deploy, "NGINX"));
    }

    @Test
    void 게시_포트는_모두_127_0_0_1_에만_연다() throws IOException {
        // Docker 가 연 포트는 UFW 를 우회한다. 0.0.0.0(또는 주소 없는 "8080:8080")이면 바로 바깥에 열린다.
        Matcher m = Pattern.compile("(?m)^\\s+- \"([^\"]+)\"$").matcher(read(COMPOSE));
        int ports = 0;
        while (m.find()) {
            if (m.group(1).matches("[0-9.:]+")) {
                ports++;
                assertThat(m.group(1)).startsWith("127.0.0.1:");
            }
        }
        assertThat(ports).isEqualTo(5);
        assertThat(read(COMPOSE)).doesNotContain("network_mode: host");
    }

    @Test
    void 이미지의_JVM_힙과_실측_힙_밖_메모리가_컨테이너_상한_안에_들어간다() throws IOException {
        String dockerfile = read("Dockerfile");
        assertThat(dockerfile).contains("\"-XX:+ExitOnOutOfMemoryError\"", "\"-XX:MaxMetaspaceSize=",
                "\"-XX:MaxDirectMemorySize=", "\"-Duser.timezone=UTC\"",
                "\"--spring.profiles.active=prod,docker\"");
        Matcher heap = Pattern.compile("\"-Xmx(\\d+)m\"").matcher(dockerfile);
        assertThat(heap.find()).isTrue();
        String limit = yaml(COMPOSE).getProperty("x-app.mem_limit");
        assertThat(limit).isEqualTo("1g");
        assertThat(Long.parseLong(heap.group(1)) + MEASURED_OFF_HEAP_MB).isLessThanOrEqualTo(1024 * 9 / 10);
    }

    @Test
    void 컨테이너_정지_대기가_앱의_종료_단계보다_길다() throws IOException {
        Properties app = yaml("src/main/resources/application.yml");
        Duration web = DurationStyle.detectAndParse(app.getProperty("spring.lifecycle.timeout-per-shutdown-phase"));
        Duration jobs = DurationStyle.detectAndParse(
                app.getProperty("spring.task.scheduling.shutdown.await-termination-period"));
        Duration grace = DurationStyle.detectAndParse(yaml(COMPOSE).getProperty("x-app.stop_grace_period"));
        assertThat(app.getProperty("spring.task.scheduling.shutdown.await-termination")).isEqualTo("true");
        // 넘으면 SIGKILL 로 끝나 Redis 잡 락이 TTL 동안 남는다. deploy.sh 도 같은 시간을 준다.
        assertThat(web.plus(jobs)).isLessThan(grace);
        assertThat(read("deploy/deploy.sh")).contains("stop -t " + grace.toSeconds() + " ");
    }

    @Test
    void nginx_컨테이너는_업스트림_폴더를_읽고_Host_와_전달_헤더를_그대로_넘긴다() throws IOException {
        String nginx = read("deploy/docker/nginx/musicletter.conf");
        assertThat(nginx).contains("listen 8080;", "include /etc/nginx/ml/upstream.conf;", "proxy_pass http://musicletter;",
                "proxy_http_version 1.1;",
                // 포트까지 그대로 넘겨야 OAuth 콜백 주소(localhost:8083)가 맞는다.
                "proxy_set_header Host $http_host;", "proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;",
                "proxy_set_header X-Forwarded-Proto $http_x_forwarded_proto;", "client_max_body_size 1m;",
                // IP 원값은 앱이 해시로만 남긴다. nginx 접속 로그는 끈다.
                "access_log off;", "proxy_max_temp_file_size 0;");
        // 슬롯 주소는 업스트림 파일에만 있고(deploy.sh 가 바꾼다), TLS 는 Cloudflare 가 맡는다.
        assertThat(nginx).doesNotContainPattern("(?m)^\\s*server\\s+\\d").doesNotContain("ssl", "443");
        // 간단한 문법 검사: 중괄호 짝, 지시문 줄은 ; 또는 { } 로 끝난다.
        assertThat(nginx.chars().filter(c -> c == '{').count()).isEqualTo(nginx.chars().filter(c -> c == '}').count());
        for (String line : nginx.split("\n")) {
            String s = line.strip();
            if (!s.isEmpty() && !s.startsWith("#")) {
                assertThat(s).as(line).matches(".*[;{]$|\\}");
            }
        }
        // deploy.sh(mv)·Ansible(copy)이 파일을 새 inode 로 바꾸므로 파일이 아니라 폴더를 붙여야 reload 때 nginx 가 새 내용을 본다.
        assertThat(read(COMPOSE)).contains("- /opt/musicletter/nginx-upstream:/etc/nginx/ml:ro",
                "- ./nginx:/etc/nginx/conf.d:ro").doesNotContain("upstream.conf:/", "musicletter.conf:/");
    }

    @Test
    void 비밀값은_compose_와_예시에_없고_Redis_기본_사용자는_꺼져_있다() throws IOException {
        String compose = read(COMPOSE);
        assertThat(compose).doesNotContainPattern("(?i)(PASSWORD|SECRET|TOKEN)\\s*[:=]\\s*\\S")
                .contains("- /etc/musicletter.env", "- /etc/musicletter/mysql.env", "- /etc/musicletter/redis.env");
        assertThat(read("deploy/docker/redis/redis.conf.example")).contains("user default off", "<앱 비밀번호>",
                "~ml:* resetchannels +@all -@dangerous +info");
        assertThat(read("deploy/ansible/roles/stack/templates/redis.conf.j2")).contains("user default off",
                "{{ vault_ml_redis_password }}");
        assertThat(read(".dockerignore")).containsPattern("(?m)^\\*$").contains("!build/libs/musicletter.jar");
    }
}
