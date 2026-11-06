package kr.musicletter.config;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.joran.JoranConfigurator;
import ch.qos.logback.classic.util.LogbackMDCAdapter;
import ch.qos.logback.core.status.Status;
import ch.qos.logback.core.status.StatusUtil;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 운영 로그 설정이 틀리면 파일 로그가 조용히 사라지므로, prod 블록을 실제로 읽어 파일에 쓰는 데까지 본다. */
class LogbackProdConfigTest {

    private static final Path CONFIG = Path.of("src/main/resources/logback-spring.xml");

    @TempDir
    Path logDir;

    @Test
    void 운영_설정은_오류_없이_읽히고_세_로그_파일에_쓴다() throws Exception {
        LoggerContext context = new LoggerContext();
        context.putProperty("LOG_PATH", logDir.toString());
        context.setMDCAdapter(new LogbackMDCAdapter());
        try {
            JoranConfigurator configurator = new JoranConfigurator();
            configurator.setContext(context);
            configurator.doConfigure(new ByteArrayInputStream(prodOnly().getBytes(StandardCharsets.UTF_8)));

            context.getLogger("ACCESS").info("access");
            context.getLogger("ADMIN").info("admin");
            context.getLogger("app").info("app");
            assertThat(new StatusUtil(context).getHighestLevel(0)).isLessThan(Status.ERROR);
        } finally {
            context.stop();
        }
        assertThat(logDir.resolve("access.log")).content(StandardCharsets.UTF_8).contains("access");
        assertThat(logDir.resolve("admin.log")).content(StandardCharsets.UTF_8).contains("admin");
        assertThat(logDir.resolve("app.log")).content(StandardCharsets.UTF_8).contains("app");
    }

    @Test
    void app과_access_로그에만_크기_상한이_있고_관리자_기록은_1년을_지킨다() throws Exception {
        String xml = Files.readString(CONFIG);

        assertThat(appender(xml, "APP_FILE")).contains("<maxHistory>90<", "<totalSizeCap>2GB<");
        assertThat(appender(xml, "ACCESS_FILE")).contains("<maxHistory>90<", "<totalSizeCap>3GB<");
        assertThat(appender(xml, "ADMIN_FILE")).contains("<maxHistory>365<").doesNotContain("totalSizeCap");
    }

    private static String appender(String xml, String name) {
        int start = xml.indexOf("<appender name=\"" + name + "\"");
        return xml.substring(start, xml.indexOf("</appender>", start));
    }

    /** logback-spring.xml 의 springProfile 은 Spring 이 처리하므로, prod 블록만 남겨 logback 이 바로 읽게 한다. */
    private static String prodOnly() throws Exception {
        return Files.readString(CONFIG)
                .replaceAll("(?s)<springProfile name=\"test\">.*?</springProfile>", "")
                .replaceAll("(?s)<springProfile name=\"!prod &amp; !test\">.*?</springProfile>", "")
                .replace("<springProfile name=\"prod\">", "")
                .replace("</springProfile>", "");
    }
}
