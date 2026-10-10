package kr.musicletter.infra.discord;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 웹훅이 없을 때(로컬·테스트). 로그와 메모리에 남긴다. */
public class LoggingDiscordTransport implements DiscordTransport {

    private static final Logger log = LoggerFactory.getLogger(LoggingDiscordTransport.class);
    private final List<String> posted = new CopyOnWriteArrayList<>();

    @Override
    public void post(String content) {
        posted.add(content);
        log.info("[discord] {}", content.replace('\n', ' '));
    }

    public List<String> posted() {
        return posted;
    }

    public void clear() {
        posted.clear();
    }
}
