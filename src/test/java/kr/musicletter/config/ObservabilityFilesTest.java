package kr.musicletter.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import kr.musicletter.infra.Json;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.FileSystemResource;
import org.yaml.snakeyaml.Yaml;

/**
 * 관측 파일(Alloy 설정·Grafana 대시보드·경보 규칙·apply.sh)이 앱의 메트릭 이름·관리 포트·로그 경로와 어긋나지 않는지 본다.
 * Gradle 은 프로젝트 폴더에서 테스트를 돌린다.
 */
class ObservabilityFilesTest {

    private static final String ALLOY = "deploy/alloy/config.alloy";
    private static final String SECRETS = "deploy/alloy/secrets.env.example";
    private static final String DASHBOARD = "deploy/grafana/dashboards/musicletter.json";
    private static final String ALERTS = "deploy/grafana/alerts/musicletter.yaml";
    private static final String APPLY = "deploy/grafana/apply.sh";
    private static final List<String> SECRET_NAMES = List.of("GCLOUD_HOSTED_METRICS_URL", "GCLOUD_HOSTED_METRICS_ID",
            "GCLOUD_HOSTED_LOGS_URL", "GCLOUD_HOSTED_LOGS_ID", "GCLOUD_RW_API_KEY");
    private static final String CONTACT_POINT = "musicletter-discord";
    private static final String DS_PLACEHOLDER = "${DS_PROMETHEUS_UID}";

    private static String read(String path) throws IOException {
        return Files.readString(Path.of(path), StandardCharsets.UTF_8);
    }

    private static Properties appYaml() {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new FileSystemResource("src/main/resources/application.yml"));
        return yaml.getObject();
    }

    /** src/main/java 의 문자열 리터럴에 있는 ml.* 메트릭 이름(MlMetrics·OpsGauges). */
    private static Set<String> declaredMetrics() throws IOException {
        Pattern literal = Pattern.compile("\"(ml\\.[a-z0-9.]+)\"");
        Set<String> out = new TreeSet<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                Matcher m = literal.matcher(read(file.toString()));
                while (m.find()) {
                    out.add(m.group(1));
                }
            }
        }
        return out;
    }

    /** 본문에 쓰인 Prometheus 이름(ml_*). 라벨처럼 '=' 가 뒤따르는 토큰은 뺀다. */
    private static Set<String> referencedMetrics(String text) {
        Matcher m = Pattern.compile("\\bml_[a-z0-9_]+\\b(?!\\s*=)").matcher(text);
        Set<String> out = new TreeSet<>();
        while (m.find()) {
            out.add(m.group());
        }
        return out;
    }

    /** Prometheus 이름 → Micrometer 이름: 접미사(_total, _seconds_count 등)를 떼고 '_' 를 '.' 로. */
    static String micrometerName(String prom) {
        String base = prom;
        for (String suffix : List.of("_bucket", "_count", "_sum", "_max", "_total")) {
            if (base.endsWith(suffix)) {
                base = base.substring(0, base.length() - suffix.length());
                break;
            }
        }
        if (base.endsWith("_seconds")) {
            base = base.substring(0, base.length() - "_seconds".length());
        }
        return base.replace('_', '.');
    }

    /** JSON·YAML 트리에서 key 의 문자열 값을 모두 모은다. */
    private static void collect(Object node, String key, List<String> out) {
        if (node instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (key.equals(e.getKey()) && e.getValue() instanceof String s) {
                    out.add(s);
                }
                collect(e.getValue(), key, out);
            }
        } else if (node instanceof List<?> list) {
            for (Object o : list) {
                collect(o, key, out);
            }
        }
    }

    private static void assertMetricsDeclared(List<String> exprs) throws IOException {
        Set<String> declared = declaredMetrics();
        assertThat(declared).contains("ml.letters.sent", "ml.job.last.success.epoch", "ml.outbox.failed");
        Set<String> referenced = referencedMetrics(String.join("\n", exprs));
        assertThat(referenced).isNotEmpty();
        for (String prom : referenced) {
            assertThat(declared).as(prom).contains(micrometerName(prom));
        }
    }

    @Test
    void Prometheus_이름을_Micrometer_이름으로_되돌린다() {
        assertThat(micrometerName("ml_letters_sent_total")).isEqualTo("ml.letters.sent");
        assertThat(micrometerName("ml_card_render_seconds_bucket")).isEqualTo("ml.card.render");
        assertThat(micrometerName("ml_external_call_seconds_max")).isEqualTo("ml.external.call");
        assertThat(micrometerName("ml_temp_blocks_expiring_7d")).isEqualTo("ml.temp.blocks.expiring.7d");
        assertThat(referencedMetrics("ml_job=~\"X\" by (exported_job) ml_outbox_failed{job=\"a\"} (ml_*)"))
                .containsExactly("ml_outbox_failed");
    }

    @Test
    void 대시보드가_파싱되고_쓰인_ml_메트릭이_앱_코드에_있다() throws IOException {
        Map<String, Object> dashboard = Json.map(read(DASHBOARD));
        assertThat(dashboard.get("uid")).isEqualTo("musicletter");
        List<?> panels = (List<?>) dashboard.get("panels");
        assertThat(panels).hasSizeGreaterThan(30);

        // 데이터소스는 변수로만 가리킨다(스택마다 uid 가 다르다). apply.sh 가 그대로 올릴 수 있다.
        List<String> uids = new ArrayList<>();
        collect(panels, "uid", uids);
        assertThat(uids).isNotEmpty().allMatch(u -> u.equals("${ds_prom}") || u.equals("${ds_loki}"));
        List<String> variables = new ArrayList<>();
        collect(dashboard.get("templating"), "name", variables);
        assertThat(variables).contains("ds_prom", "ds_loki");
        // Grafana Cloud 스택에는 Loki 데이터소스가 셋(logs·alert-state-history·usage-insights)이고 변수는 이름순 첫 것을
        // 기본으로 잡아 로그 패널이 경보 이력 저장소를 보고 비었다. 부속 둘을 빼야 기본이 logs 가 된다.
        List<String> regexes = new ArrayList<>();
        collect(dashboard.get("templating"), "regex", regexes);
        assertThat(regexes).anySatisfy(r -> {
            assertThat(r).contains("alert-state-history", "usage-insights");
            String pattern = r.substring(1, r.lastIndexOf('/'));
            assertThat("grafanacloud-x-logs").matches(pattern);
            assertThat("grafanacloud-x-alert-state-history").doesNotMatch(pattern);
            assertThat("grafanacloud-x-usage-insights").doesNotMatch(pattern);
        });

        List<String> exprs = new ArrayList<>();
        collect(panels, "expr", exprs);
        assertThat(exprs).hasSizeGreaterThan(40);
        assertMetricsDeclared(exprs);
        // 앱 메트릭은 모두 수집 설정의 job 이름으로 고른다. job 태그가 겹치는 잡 이름은 exported_job 으로 온다.
        assertThat(exprs).filteredOn(e -> e.contains("ml_")).allMatch(e -> e.contains("job=\"musicletter\""));
        assertThat(exprs).anyMatch(e -> e.contains("ml_job_last_success_epoch") && e.contains("exported_job"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void 경보_규칙이_파싱되고_규칙마다_조건_연락처_데이터소스_자리표시가_맞다() throws IOException {
        Map<String, Object> doc = new Yaml().load(read(ALERTS));
        List<Map<String, Object>> groups = (List<Map<String, Object>>) doc.get("groups");
        assertThat(groups).hasSize(1);
        Map<String, Object> group = groups.get(0);
        assertThat(group.get("name")).isEqualTo("musicletter");
        assertThat(group.get("interval")).isEqualTo("1m");
        List<Map<String, Object>> rules = (List<Map<String, Object>>) group.get("rules");
        assertThat(rules).hasSizeGreaterThanOrEqualTo(9);

        Set<String> uids = new HashSet<>();
        Set<String> alertingOnNoData = new HashSet<>();
        for (Map<String, Object> rule : rules) {
            String uid = (String) rule.get("uid");
            assertThat(uid).startsWith("ml-");
            assertThat(uids.add(uid)).as("uid 중복: " + uid).isTrue();
            Set<String> refIds = new HashSet<>();
            for (Map<String, Object> query : (List<Map<String, Object>>) rule.get("data")) {
                refIds.add((String) query.get("refId"));
                assertThat((String) query.get("datasourceUid")).as(uid).isIn(DS_PLACEHOLDER, "__expr__");
            }
            assertThat(refIds).as(uid).contains((String) rule.get("condition"));
            assertThat(rule.get("for")).as(uid).isInstanceOf(String.class);
            assertThat((String) rule.get("noDataState")).as(uid).isIn("OK", "NoData", "Alerting");
            if ("Alerting".equals(rule.get("noDataState"))) {
                alertingOnNoData.add(uid);
            }
            Map<String, Object> notify = (Map<String, Object>) rule.get("notification_settings");
            assertThat(notify.get("receiver")).as(uid).isEqualTo(CONTACT_POINT);
        }
        // 데드맨 하나만 "데이터 없음" 을 경보로 본다. 나머지는 수집이 끊겼을 때 겹쳐 울리지 않는다.
        assertThat(alertingOnNoData).containsExactly("ml-no-data");
        assertThat(uids).contains("ml-app-down", "ml-5xx-ratio", "ml-p95-slow", "ml-hikari-pending",
                "ml-outbox-failed-increase", "ml-job-daily-stale", "ml-disk-full", "ml-memory-low");

        List<String> exprs = new ArrayList<>();
        collect(doc, "expr", exprs);
        assertMetricsDeclared(exprs);

        String apply = read(APPLY);
        assertThat(apply).contains("CONTACT_NAME=" + CONTACT_POINT, DS_PLACEHOLDER, "/rule-groups/",
                "/api/dashboards/db", "dashboards/musicletter.json", "alerts/musicletter.yaml");
    }

    /** 운영 로그를 Grafana Cloud 로 보내는 동안은 처리방침 5절 위탁·국외 이전 표에 Grafana Labs 가 있어야 한다. */
    @Test
    void 로그를_밖으로_보내면_처리방침_위탁_표에_Grafana_Labs_가_있다() throws IOException {
        if (read(ALLOY).contains("loki.write")) {
            String policy = Files.readString(Path.of("frontend", "src", "pages", "Policy.tsx"), StandardCharsets.UTF_8);
            assertThat(policy).contains("Raintank, Inc.(Grafana Labs)").contains("privacy@grafana.com");
        }
    }

    @Test
    void Alloy_설정이_관리_포트_로그_경로_유닛_비밀값_이름을_앱과_같게_쓴다() throws IOException {
        Properties app = appYaml();
        assertThat(app.getProperty("management.server.port")).isEqualTo("${ML_MANAGEMENT_PORT:9083}");
        assertThat(app.getProperty("management.server.address")).isEqualTo("127.0.0.1");
        assertThat(app.getProperty("management.endpoints.web.exposure.include")).contains("prometheus");

        String alloy = read(ALLOY);
        assertThat(alloy).contains("127.0.0.1:9083", "127.0.0.1:9084", "/actuator/prometheus")
                .containsPattern("job_name\\s*=\\s*\"musicletter\"")
                .containsPattern("slot\\s*=\\s*\"blue\"")
                .containsPattern("slot\\s*=\\s*\"green\"")
                .containsPattern("job_name\\s*=\\s*\"integrations/node_exporter\"")
                // 내장 unix 수집기의 타깃은 job="integrations/unix" 를 달고 와 job_name 을 덮는다. relabel 로 바꿔야
                // 대시보드·경보의 job="integrations/node_exporter" 가 맞는다(실서버에서 integrations/unix 로 올라왔던 것).
                .containsPattern("target_label = \"job\"\\s+replacement\\s+= \"integrations/node_exporter\"")
                .contains("/var/log/musicletter/app.log", "/var/log/musicletter/access.log",
                        "/var/log/musicletter/admin.log")
                // 저널은 alloy 만 남긴다. 앱·nginx 는 컨테이너라 호스트 유닛(musicletter@*·nginx.service)이 없다.
                .contains("loki.source.journal", "alloy\\\\.service")
                .doesNotContain("musicletter@", "nginx\\\\.service");
        // 접속 로그의 라벨은 method·status 뿐이다. uri·요청 ID 를 라벨로 두면 시리즈가 끝없이 는다.
        assertThat(alloy).containsPattern("values = \\{\\s*method = \"\",\\s*status = \"\",\\s*\\}")
                .doesNotContainPattern("(?m)^\\s*uri\\s*=\\s*\"\"")
                .doesNotContainPattern("(?m)^\\s*req\\s*=\\s*\"\"");

        String secrets = read(SECRETS);
        for (String name : SECRET_NAMES) {
            assertThat(alloy).contains("sys.env(\"" + name + "\")");
            assertThat(secrets).containsPattern("(?m)^" + name + "=$");
        }
        // 대시보드·경보는 수집 설정과 같은 job 이름으로 고른다.
        String dashboard = read(DASHBOARD);
        assertThat(dashboard).contains("job=\\\"musicletter\\\"", "integrations/node_exporter");
        assertThat(read(ALERTS)).contains("job=\"musicletter\"", "job=\"integrations/node_exporter\"");
    }

    @Test
    void 메일_헬스_지표는_꺼_둔다() {
        // Boot 의 mail 헬스 지표는 호출마다 SMTP 로그인을 시도해, 메일을 끈 모드(log·disabled)나 자격 증명이 없으면
        // /actuator/health 를 DOWN(503)으로 만든다(실서버에서 liveness·readiness 는 UP 인데 전체가 DOWN 이던 것).
        assertThat(appYaml().getProperty("management.health.mail.enabled")).isEqualTo("false");
    }

    @Test
    void 분위수_패널이_쓰는_타이머는_application_yml에_SLO_버킷이_있다() throws IOException {
        Properties app = appYaml();
        Matcher m = Pattern.compile("\\b([a-z0-9_]+)_seconds_bucket\\b").matcher(read(DASHBOARD) + read(ALERTS));
        Set<String> timers = new TreeSet<>();
        while (m.find()) {
            timers.add(m.group(1).replace('_', '.'));
        }
        assertThat(timers).contains("http.server.requests");
        for (String timer : timers) {
            String slo = app.getProperty("management.metrics.distribution.slo[" + timer + "]");
            String histogram = app.getProperty("management.metrics.distribution.percentiles-histogram[" + timer + "]");
            assertThat(slo != null || "true".equals(histogram)).as(timer + " 의 히스토그램 버킷 설정").isTrue();
        }
        // 경보 기준(p95 > 2s)이 버킷 경계에 있어 보간 오차 없이 판단한다.
        assertThat(app.getProperty("management.metrics.distribution.slo[http.server.requests]").split(","))
                .contains("2s");
    }

    @Test
    void 리눅스에서_도는_관측_파일은_LF이고_apply_sh는_비밀값을_인자로_넘기지_않는다() throws IOException {
        for (String file : List.of(ALLOY, SECRETS, DASHBOARD, ALERTS, APPLY)) {
            assertThat(read(file)).as(file).doesNotContain("\r");
        }
        String apply = read(APPLY);
        assertThat(apply).startsWith("#!/usr/bin/env bash").contains("set -euo pipefail");
        // 값을 펼치는 곳($GRAFANA_TOKEN)이 curl 인자나 echo 에 없어야 한다(이름만 적은 안내 문구는 괜찮다).
        assertThat(apply).doesNotContainPattern("(curl|echo)[^\\n]*\\$\\{?GRAFANA_(TOKEN|DISCORD_WEBHOOK_URL)");
        assertThat(read(SECRETS)).doesNotContainPattern("(?m)^GCLOUD_[A-Z_]+=.+$");
    }
}
