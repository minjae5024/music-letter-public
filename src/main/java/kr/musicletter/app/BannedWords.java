package kr.musicletter.app;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import kr.musicletter.config.MusicLetterProperties;
import kr.musicletter.domain.MessagePolicy;
import kr.musicletter.infra.discord.DiscordNotifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 금칙어 목록. 클래스패스 기본 목록에 ML_BANNED_WORDS_FILE(운영)을 더한다.
 * 운영 파일의 한 줄은 더할 단어이고, "-단어"는 기본 목록에서 뺄 단어다. 파일만 읽던 때에는 예시 파일(주석뿐)을
 * 그대로 두면 목록이 비어 검사가 꺼졌다. 읽은 개수가 기본 목록보다 적으면 운영 알림을 보낸다.
 * 관리 화면에서 다시 읽을 수 있다. 저장 형태는 MessagePolicy.compact 로 정규화한 값.
 */
@Component
public class BannedWords {

    private static final Logger log = LoggerFactory.getLogger(BannedWords.class);
    static final String DEFAULT_SOURCE = "classpath:banned-words-default.txt";

    private final String file;
    private final DiscordNotifier discord;
    private volatile Set<String> words = Set.of();
    private volatile String source = "none";
    private volatile int defaultCount;

    @Autowired
    public BannedWords(MusicLetterProperties props, DiscordNotifier discord) {
        this(props.storage().bannedWordsFile(), discord);
    }

    BannedWords(String file, DiscordNotifier discord) {
        this.file = file;
        this.discord = discord;
        reload();
    }

    public Set<String> words() {
        return words;
    }

    public String source() {
        return source;
    }

    /** 기본 목록의 단어 수. 읽은 목록이 이보다 적으면 운영 파일에서 뺀 것이 있다는 뜻이다. */
    public int defaultCount() {
        return defaultCount;
    }

    public synchronized int reload() {
        Set<String> defaults;
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("banned-words-default.txt")) {
            defaults = parse(in == null ? List.of()
                    : new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList());
        } catch (IOException e) {
            log.warn("default banned words load failed: {}", e.getMessage());
            return words.size();
        }
        Set<String> next = new LinkedHashSet<>(defaults);
        String src = DEFAULT_SOURCE;
        if (StringUtils.hasText(file) && Files.isRegularFile(Path.of(file))) {
            List<String> lines;
            try {
                lines = Files.readAllLines(Path.of(file), StandardCharsets.UTF_8);
            } catch (IOException e) {
                // 운영 파일을 못 읽으면 지금 목록을 그대로 쓴다(처음이면 기본 목록).
                log.warn("banned words file load failed: {}", e.getMessage());
                if (words.isEmpty()) {
                    apply(defaults, DEFAULT_SOURCE, defaults.size());
                }
                return words.size();
            }
            for (String line : lines) {
                String l = line.strip();
                if (l.isEmpty() || l.startsWith("#")) {
                    continue;
                }
                if (l.startsWith("-")) {
                    next.remove(MessagePolicy.compact(l.substring(1)));
                    continue;
                }
                String c = MessagePolicy.compact(l);
                if (!c.isEmpty()) {
                    next.add(c);
                }
            }
            src = DEFAULT_SOURCE + " + " + file;
        }
        apply(next, src, defaults.size());
        return next.size();
    }

    private void apply(Set<String> next, String src, int defaults) {
        this.words = Set.copyOf(next);
        this.source = src;
        this.defaultCount = defaults;
        log.info("banned words loaded: {} from {}", next.size(), src);
        if (next.size() < defaults && discord != null) {
            discord.alert("banned-words-few", "금칙어가 " + next.size() + "개로 기본 목록(" + defaults
                    + "개)보다 적어요. " + file + " 에서 '-'로 뺀 줄을 확인해 주세요.");
        }
    }

    private static Set<String> parse(List<String> lines) {
        Set<String> out = new LinkedHashSet<>();
        for (String line : lines) {
            String l = line.strip();
            if (l.isEmpty() || l.startsWith("#")) {
                continue;
            }
            String c = MessagePolicy.compact(l);
            if (!c.isEmpty()) {
                out.add(c);
            }
        }
        return out;
    }
}
