package kr.musicletter.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import kr.musicletter.infra.discord.DiscordNotifier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BannedWordsTest {

    @TempDir
    Path dir;

    private final List<String> alerts = new ArrayList<>();
    // Redis 없이: 억제 키를 못 쓰면 알림을 그대로 보낸다.
    private final DiscordNotifier discord = new DiscordNotifier(alerts::add, null, false);

    @Test
    void 예시_파일처럼_주석뿐이어도_기본_목록을_쓴다() throws IOException {
        Path file = dir.resolve("banned-words.txt");
        Files.writeString(file, "# 한 줄 한 단어\n# 주석만 있는 파일\n");

        BannedWords fromFile = new BannedWords(file.toString(), discord);
        BannedWords none = new BannedWords((String) null, discord);

        assertThat(none.words()).isNotEmpty().hasSize(none.defaultCount());
        assertThat(fromFile.words()).isEqualTo(none.words());
        assertThat(fromFile.source()).contains(BannedWords.DEFAULT_SOURCE, file.toString());
        assertThat(alerts).isEmpty();
    }

    @Test
    void 운영_파일은_기본_목록에_더하고_빼기_줄만_뺀다() throws IOException {
        Path file = dir.resolve("banned-words.txt");
        Files.writeString(file, "새 욕설\n-시발\n");

        BannedWords words = new BannedWords(file.toString(), discord);

        assertThat(words.words()).contains("새욕설", "씨발").doesNotContain("시발");
        assertThat(words.words()).hasSize(words.defaultCount());
        assertThat(alerts).isEmpty();

        // 빼기만 하면 기본 목록보다 적어져 운영 알림을 보낸다(다시 읽기에서도).
        Files.writeString(file, "-시발\n");
        assertThat(words.reload()).isEqualTo(words.defaultCount() - 1);
        assertThat(alerts).singleElement().asString().contains("금칙어가", "기본 목록");
    }
}
