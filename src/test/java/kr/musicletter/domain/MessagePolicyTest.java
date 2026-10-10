package kr.musicletter.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class MessagePolicyTest {

    private final MessagePolicy policy = new MessagePolicy(
            () -> Set.of(MessagePolicy.compact("나쁜말"), MessagePolicy.compact("금지 단어")));
    /** 실제 기본 금칙어(banned-words-default.txt)로 검사한다. */
    private static final Set<String> DEFAULT_WORDS = loadDefaultWords();
    private final MessagePolicy defaults = new MessagePolicy(() -> DEFAULT_WORDS);

    private static Set<String> loadDefaultWords() {
        try (InputStream in = MessagePolicyTest.class.getClassLoader().getResourceAsStream("banned-words-default.txt")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().map(String::strip)
                    .filter(l -> !l.isEmpty() && !l.startsWith("#")).map(MessagePolicy::compact)
                    .collect(Collectors.toUnmodifiableSet());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void 평범한_메시지와_별명은_통과하고_정규화된다() {
        MessagePolicy.Result r = policy.check("  월요일 아침마다 듣는 노래야.\r\n오늘도 힘내!  ", " 회사 옆자리 ", true);

        assertThat(r.ok()).isTrue();
        assertThat(r.message()).isEqualTo("월요일 아침마다 듣는 노래야.\n오늘도 힘내!");
        assertThat(r.nickname()).isEqualTo("회사 옆자리");
    }

    @Test
    void 메시지_없이_노래만_보내도_된다() {
        MessagePolicy.Result r = policy.check("   ", null, false);

        assertThat(r.ok()).isTrue();
        assertThat(r.message()).isNull();
        assertThat(r.nickname()).isNull();
    }

    @Test
    void 메시지는_100자_이모지도_한_글자로_센다() {
        // 이모지가 섞인 6글자 묶음(반복 규칙에 걸리지 않는 길이)으로 정확히 100글자를 만든다.
        String cycle = "🎵노래가좋아".repeat(17);
        String hundred = cycle.substring(0, cycle.offsetByCodePoints(0, 100));
        String hundredOne = cycle.substring(0, cycle.offsetByCodePoints(0, 101));
        assertThat(hundred.length()).isGreaterThan(100);

        assertThat(policy.check(hundred, null, false).ok()).isTrue();
        MessagePolicy.Result over = policy.check(hundredOne, null, false);
        assertThat(over.ok()).isFalse();
        assertThat(over.rule()).isEqualTo(MessagePolicy.RULE_LENGTH);
    }

    @Test
    void 별명을_고르고_비워_두면_막는다() {
        MessagePolicy.Result r = policy.check("좋은 노래", "   ", true);

        assertThat(r.ok()).isFalse();
        assertThat(r.rule()).isEqualTo(MessagePolicy.RULE_NICKNAME_REQUIRED);
    }

    @Test
    void 별명은_20자까지() {
        String twenty = "가나다라마바사아자차카타파하거너더러머버";
        assertThat(twenty.codePointCount(0, twenty.length())).isEqualTo(20);
        assertThat(policy.check("노래", twenty, true).ok()).isTrue();
        assertThat(policy.check("노래", twenty + "서", true).rule()).isEqualTo(MessagePolicy.RULE_LENGTH);
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://evil.example 여기로", "www.naver.com 봐", "내 블로그 abc.kr 와줘", "open.kakao.com"})
    void 링크는_막는다(String text) {
        assertThat(policy.check(text, null, false).rule()).isEqualTo(MessagePolicy.RULE_URL);
    }

    @ParameterizedTest
    @ValueSource(strings = {"010-1234-5678 연락해", "01012345678", "02-123-4567로 전화", "me@example.de",
            "인스타 @my_account 팔로우"})
    void 연락처와_계정_아이디는_막는다(String text) {
        assertThat(policy.check(text, null, false).rule()).isEqualTo(MessagePolicy.RULE_CONTACT);
    }

    @ParameterizedTest
    @ValueSource(strings = {"카톡 abc1234 연락줘", "카톡 아이디 minji 로 연락해", "인스타 ootd_2024 팔로우",
            "인스타그램 아이디는 my.account", "텔레 id abcd", "오픈채팅 room123 들어와", "ㅋㅌ abc12",
            "+82 10 1234 5678", "+82-10-1234-5678", "+821012345678", "+82 (0)10 1234 5678", "010 - 1234 - 5678",
            "010.1234.5678"})
    void 메신저_아이디와_띄어_쓴_번호도_막는다(String text) {
        assertThat(policy.check(text, null, false).rule()).isEqualTo(MessagePolicy.RULE_CONTACT);
    }

    @ParameterizedTest
    @ValueSource(strings = {"linktr.ee/abc", "open . kakao . com/o/abc", "youtu . be/abc", "bit.ly/abc", "han.gl/abc"})
    void 단축_주소와_점을_띄운_주소도_막는다(String text) {
        assertThat(policy.check(text, null, false).rule()).isEqualTo(MessagePolicy.RULE_URL);
    }

    @ParameterizedTest
    @ValueSource(strings = {"인스타 story 보고 생각났어", "카톡 2024년에 보낸 노래", "카톡으로 말 못 해서 여기 남겨",
            "2016 - 2020 - 2024 우리 셋", "디코 서버에서 들은 노래", "a bit. me too", "인스타그램에서 봤어 mv",
            "텔레비전에서 day6 무대 봤어", "텔레파시 2절 v2_final", "디코딩 abc123 해 봤어", "instant1 noodle",
            "online id1234"})
    void 메신저_이름이나_숫자만_있는_평범한_글은_통과한다(String text) {
        assertThat(policy.check(text, null, false).ok()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"운영자", "Music Letter 운영팀", "뮤직 레터", "MusicLetter", "music_letter", "관리자입니다",
            "공식 계정", "admin", "Admin123", "official"})
    void 운영자나_서비스로_보이는_별명은_막는다(String nickname) {
        MessagePolicy.Result r = policy.check("노래 들어 봐", nickname, true);

        assertThat(r.rule()).isEqualTo(MessagePolicy.RULE_NICKNAME_RESERVED);
        assertThat(r.userMessage()).isEqualTo("운영자나 서비스로 보일 수 있는 별명은 쓸 수 없어요.");
    }

    @Test
    void 사칭과_상관없는_별명은_통과한다() {
        assertThat(policy.check("노래", "배드민턴 친구", true).ok()).isTrue();
        assertThat(policy.check("노래", "badminton club", true).ok()).isTrue();
        assertThat(policy.check("노래", "편지 쓰는 사람", true).ok()).isTrue();
        // 메시지에 "운영자"가 들어가는 것은 막지 않는다(별명만 본다).
        assertThat(policy.check("운영자님 고마워요", null, false).ok()).isTrue();
    }

    @Test
    void 공개_글은_메신저_아이디를_막지_않고_노래_칸은_막는다() {
        // 박스 제목·소개는 주인이 자기 계정을 적을 수 있다(핸들과 같은 기준).
        assertThat(policy.checkPublicText("인스타 my_box2 놀러 와", 80, "소개", false).ok()).isTrue();
        assertThat(policy.checkSong("밤편지", "카톡 abc1234").rule()).isEqualTo(MessagePolicy.RULE_CONTACT);
    }

    @Test
    void 별명에_넣은_연락처도_막는다() {
        assertThat(policy.check("노래 들어 봐", "010 1234 5678", true).rule()).isEqualTo(MessagePolicy.RULE_CONTACT);
    }

    @Test
    void 같은_글자_10번_반복은_막는다() {
        assertThat(policy.check("아".repeat(10), null, false).rule()).isEqualTo(MessagePolicy.RULE_REPEAT);
        assertThat(policy.check("아".repeat(9), null, false).ok()).isTrue();
    }

    @Test
    void 웃음_자모는_20번까지_봐준다() {
        assertThat(policy.check("ㅋ".repeat(19), null, false).ok()).isTrue();
        assertThat(policy.check("ㅋ".repeat(20), null, false).rule()).isEqualTo(MessagePolicy.RULE_REPEAT);
        assertThat(policy.check("ㅋㅎ".repeat(8), null, false).ok()).isTrue();
    }

    @Test
    void 두세_글자_묶음을_여섯_번_이상_반복하면_막는다() {
        assertThat(policy.check("사랑해".repeat(6), null, false).rule()).isEqualTo(MessagePolicy.RULE_REPEAT);
        assertThat(policy.check("사랑해".repeat(3), null, false).ok()).isTrue();
    }

    @Test
    void 금칙어는_띄어쓰기_숫자_기호를_섞어도_막는다() {
        assertThat(policy.check("너는 나.쁜1말 이야", null, false).rule()).isEqualTo(MessagePolicy.RULE_BANNED);
        assertThat(policy.check("금지단어", null, false).rule()).isEqualTo(MessagePolicy.RULE_BANNED);
        assertThat(policy.check("좋은 말만 할게", null, false).ok()).isTrue();
    }

    @Test
    void 보이지_않는_문자와_제어_문자는_지운다() {
        MessagePolicy.Result r = policy.check("노\u200B래\u0007 좋아", null, false);

        assertThat(r.ok()).isTrue();
        assertThat(r.message()).isEqualTo("노래 좋아");
    }

    @Test
    void 보이지_않는_문자로_링크를_쪼개도_막는다() {
        assertThat(policy.check("www\u200B.naver.com", null, false).rule()).isEqualTo(MessagePolicy.RULE_URL);
    }

    @Test
    void 줄바꿈은_세_번까지만_남긴다() {
        MessagePolicy.Result r = policy.check("a\nb\nc\nd\ne", null, false);

        assertThat(r.message()).isEqualTo("a\nb\nc\nd e");
    }

    @Test
    void 공개_텍스트_검사() {
        assertThat(policy.checkPublicText("", 40, "제목", true).ok()).isFalse();
        assertThat(policy.checkPublicText("", 80, "소개", false).ok()).isTrue();
        assertThat(policy.checkPublicText("출근길\n노래", 40, "제목", true).message()).isEqualTo("출근길 노래");
        assertThat(policy.checkPublicText("가".repeat(41), 40, "제목", true).rule()).isEqualTo(MessagePolicy.RULE_LENGTH);
        assertThat(policy.checkPublicText("010-1234-5678", 40, "제목", true).rule())
                .isEqualTo(MessagePolicy.RULE_CONTACT);
    }

    @Test
    void 직접_적은_노래는_제목이_필수이고_가수는_선택이다() {
        MessagePolicy.SongResult ok = policy.checkSong("  밤편지\n", " 아이유 ");
        assertThat(ok.ok()).isTrue();
        assertThat(ok.title()).isEqualTo("밤편지");
        assertThat(ok.artist()).isEqualTo("아이유");
        assertThat(policy.checkSong("밤편지", "  ").artist()).isNull();

        MessagePolicy.SongResult empty = policy.checkSong("   ", "아이유");
        assertThat(empty.rule()).isEqualTo(MessagePolicy.RULE_SONG_REQUIRED);
        assertThat(empty.field()).isEqualTo(MessagePolicy.FIELD_SONG_TITLE);
        assertThat(policy.checkSong(null, null).userMessage()).isEqualTo("노래 제목을 적어 주세요.");

        String sixty = "가나다라마바사아자차".repeat(6);
        assertThat(policy.checkSong(sixty, null).ok()).isTrue();
        assertThat(policy.checkSong(sixty + "카", null).userMessage()).isEqualTo("노래 제목은 60자까지 쓸 수 있어요.");
        MessagePolicy.SongResult longArtist = policy.checkSong("밤편지", "가".repeat(41));
        assertThat(longArtist.rule()).isEqualTo(MessagePolicy.RULE_LENGTH);
        assertThat(longArtist.field()).isEqualTo(MessagePolicy.FIELD_SONG_ARTIST);
        assertThat(longArtist.userMessage()).isEqualTo("가수 이름은 40자까지 쓸 수 있어요.");
    }

    @Test
    void 직접_적은_노래에도_링크_연락처_금칙어를_막는다() {
        assertThat(policy.checkSong("https://youtu.be/dQw4w9WgXcQ", null).rule()).isEqualTo(MessagePolicy.RULE_URL);
        assertThat(policy.checkSong("밤편지", "내 번호 010-1234-5678").rule()).isEqualTo(MessagePolicy.RULE_CONTACT);
        assertThat(policy.checkSong("밤편지", "@my_account").field()).isEqualTo(MessagePolicy.FIELD_SONG_ARTIST);
        assertThat(policy.checkSong("나쁜말 노래", null).rule()).isEqualTo(MessagePolicy.RULE_BANNED);
        assertThat(policy.checkSong("Look What You Made Me Do", "Taylor Swift").ok()).isTrue();
        assertThat(policy.checkSong("Scream & Shout", "will.i.am").ok()).isTrue();
    }

    @Test
    void 공개_글_오류는_받침에_맞는_조사로_알린다() {
        assertThat(policy.checkPublicText("", 30, "제목", true).userMessage()).isEqualTo("제목을 써 주세요.");
        assertThat(policy.checkPublicText("가".repeat(31), 30, "제목", true).userMessage())
                .isEqualTo("제목은 30자까지 쓸 수 있어요.");
        assertThat(policy.checkPublicText("가".repeat(81), 80, "소개", false).userMessage())
                .isEqualTo("소개는 80자까지 쓸 수 있어요.");
    }

    @Test
    void compact_는_글자만_소문자로_남긴다() {
        assertThat(MessagePolicy.compact("A b-C 1가!")).isEqualTo("abc가");
    }

    @Test
    void compact_는_전각_반각_원문자를_접고_자모는_호환_자모로_남긴다() {
        assertThat(MessagePolicy.compact("ｆｕｃｋ Ｓｈｉｔ")).isEqualTo("fuckshit");
        // 반각 자모(ﾵﾲ)·원문자(㉠)는 NFKC 가 조합형 자모로 바꾸므로 호환 자모로 되돌린다.
        assertThat(MessagePolicy.compact("ﾵﾲ")).isEqualTo("ㅅㅂ");
        assertThat(MessagePolicy.compact("㉠")).isEqualTo("ㄱ");
        // 글 전체에 NFKC 를 걸면 "ㅅㅂㅠㅠ"가 "ᄉ뷰ᅲ"로 합쳐진다. 한 글자씩 접어 그대로 둔다.
        assertThat(MessagePolicy.compact("ㅅㅂㅠㅠ")).isEqualTo("ㅅㅂㅠㅠ");
        assertThat(MessagePolicy.compact("6시 발매")).isEqualTo("시발매");
    }

    @ParameterizedTest
    @ValueSource(strings = {"오늘 6시 발매된 신곡 들어봐", "6시 발송 예정이래", "내일 3시 발표 잘해", "역시 발라드는 겨울이지",
            "다시 발걸음을 옮길 때 들어", "여기가 우리 시발점이야", "막차 0시 발차라 뛰었어", "민지 씨 발레 공연 멋졌어요",
            "아저씨 빨리 와요", "수진씨 팔로우했어요", "고등학교 동창 녀석들이랑 들었어", "학창 녀석들 보고 싶다",
            "죽어라 연습해서 붙자", "죽어라 노력한 너에게", "중2병 신곡 나왔어", "꽃병 신기해서 찍었어",
            "push it 들으면 신나", "this hit song is my favorite", "Look What You Made Me Do"})
    void 띄어쓰기를_지우면_금칙어가_되는_평범한_편지는_통과한다(String text) {
        assertThat(defaults.check(text, null, false).ok()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"씨 1 발", "시.발", "ㅅ ㅂ", "ㅅㅂㅠㅠ", "ﾵﾲ", "병 신 같 네", "개-새-끼", "ｆｕｃｋ",
            "Ｆ.U.C.K you", "s h i t", "그냥 죽어라", "시발 6시 발매", "6시 발매 시발", "동창 녀석이 창녀래",
            "시발 진짜 좋다"})
    void 기본_금칙어는_띄어쓰기_기호_전각_문자로_바꾸거나_예외_옆에_붙여도_막는다(String text) {
        assertThat(defaults.check(text, null, false).rule()).isEqualTo(MessagePolicy.RULE_BANNED);
    }

    @Test
    void 직접_적은_노래는_영어_금칙어를_보지_않고_한국어_금칙어는_막는다() {
        assertThat(defaults.checkSong("Bitch Better Have My Money", "Rihanna").ok()).isTrue();
        assertThat(defaults.checkSong("Fuck You", "CeeLo Green").ok()).isTrue();
        assertThat(defaults.checkSong("ｓｈｉｔ", null).ok()).isTrue();
        assertThat(defaults.checkSong("6시 발매 신곡", "아저씨 밴드").ok()).isTrue();

        assertThat(defaults.checkSong("시발 노래", null).rule()).isEqualTo(MessagePolicy.RULE_BANNED);
        MessagePolicy.SongResult artist = defaults.checkSong("밤편지", "ㅅ ㅂ");
        assertThat(artist.rule()).isEqualTo(MessagePolicy.RULE_BANNED);
        assertThat(artist.field()).isEqualTo(MessagePolicy.FIELD_SONG_ARTIST);
        // 메시지·별명·공개 글에서는 영어 금칙어도 막는다.
        assertThat(defaults.check("Bitch Better Have My Money", null, false).rule())
                .isEqualTo(MessagePolicy.RULE_BANNED);
        assertThat(defaults.checkPublicText("fuck", 40, "제목", true).rule()).isEqualTo(MessagePolicy.RULE_BANNED);
    }
}
