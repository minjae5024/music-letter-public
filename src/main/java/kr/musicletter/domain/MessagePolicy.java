package kr.musicletter.domain;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 메시지·별명 정규화와 필터.
 * 순서: 정규화 → 길이 → (별명) 사칭 → URL → 연락처(전화·이메일·SNS 핸들·메신저 아이디) → 반복 → 금칙어.
 */
public final class MessagePolicy {

    public static final String RULE_LENGTH = "length";
    public static final String RULE_URL = "url";
    public static final String RULE_CONTACT = "contact";
    public static final String RULE_REPEAT = "repeat";
    public static final String RULE_BANNED = "banned";
    public static final String RULE_NICKNAME_REQUIRED = "nickname_required";
    public static final String RULE_NICKNAME_RESERVED = "nickname_reserved";
    public static final String RULE_SONG_REQUIRED = "song_required";
    /** 직접 적은 노래에서 걸린 칸(필터 이벤트의 field). */
    public static final String FIELD_SONG_TITLE = "song";
    public static final String FIELD_SONG_ARTIST = "artist";

    private static final Pattern INVISIBLE = Pattern.compile("[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2064\\uFEFF]");
    private static final Pattern CONTROL_EXCEPT_NEWLINE = Pattern.compile("[\\p{Cc}&&[^\\n]]");
    private static final Pattern MANY_NEWLINES = Pattern.compile("\\n{3,}");
    private static final Pattern URL = Pattern.compile(
            "(?i)(https?://|www\\.|\\b[a-z0-9-]+\\.(com|kr|net|io|me|ly|gg|co|org|xyz|app|link|site|shop|to|tv|be"
                    + "|ee|gl|gd|cc|ai|im|bio|page|info|biz|jp|click|store|online|top)\\b"
                    // 점 앞뒤를 띄워 쓴 잘 알려진 주소("open . kakao . com", "linktr . ee")
                    + "|\\b(kakao|naver|instagram|linktr|youtube|youtu|discord|telegram|twitter|tiktok)"
                    + "\\s*\\.\\s*(com|me|ly|ee|be|kr|gg|gl|gd|net)\\b)");
    /** 번호 사이 구분: 붙임표·점(앞뒤 띄어쓰기 허용) 또는 띄어쓰기. */
    private static final String SEP = "(?:\\s*[-.]\\s*|\\s+)";
    private static final Pattern PHONE = Pattern.compile(
            "(?<!\\d)(01[016789]" + SEP + "?\\d{3,4}" + SEP + "?\\d{4})(?!\\d)"
                    + "|(?<!\\d)(0\\d{1,2}" + SEP + "\\d{3,4}" + SEP + "\\d{4})(?!\\d)"
                    // 국가 번호(+82 10 1234 5678, +82 (0)10-1234-5678)
                    + "|(\\+\\s*82" + SEP + "?(?:\\(0\\)\\s*|0)?1[016789]" + SEP + "?\\d{3,4}" + SEP + "?\\d{4})(?!\\d)");
    private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[\\w-]+\\.[\\w.]+");
    private static final Pattern HANDLE = Pattern.compile("@[A-Za-z0-9._]{3,}");
    /**
     * 메신저·SNS 이름. 뒤에 영문·숫자 아이디가 오면 연락처로 본다("카톡 abc1234 연락줘").
     * "텔레비전·텔레파시", "디코딩"처럼 줄임말로 시작하는 낱말과 영문 낱말 속("instant", "online id")은 뺀다.
     */
    private static final Pattern MESSENGER = Pattern.compile(
            "(?i)(카카오톡|카카오|카톡|ㅋㅌ|오픈채팅|오픈톡|인스타그램|인스타|ㅇㅅㅌ|텔레그램|텔레(?![비파토마포])"
                    + "|디스코드|디코(?![딩더드이])|라인\\s*아이디"
                    + "|(?<![a-z])(?:instagram|insta|telegram|discord|kakaotalk|kakao|line\\s*id)(?![a-z]))");
    /** 메신저 이름 바로 뒤: 조사·"아이디"·기호(6자까지) → (id) → 아이디 후보. */
    private static final Pattern MESSENGER_ID = Pattern.compile(
            "(?i)([^a-z0-9\\n]{0,6}?)(?:(id)[^a-z0-9\\n]{1,4})?([a-z0-9][a-z0-9._-]{3,29})");
    /** 운영자·서비스를 사칭하는 별명. 한글은 띄어쓰기·기호를 뺀 글자로, 영문은 낱말 단위로 본다. */
    private static final List<String> RESERVED_NICKNAMES_KO = List.of("운영자", "운영팀", "운영진", "관리자", "공식",
            "고객센터", "뮤직레터");
    private static final Pattern RESERVED_NICKNAME_EN = Pattern.compile(
            "(?i)(?<![a-z])(admin|official|music[\\s._-]*letter)(?![a-z])");
    private static final Pattern GROUP_REPEAT = Pattern.compile("(.{2,3})\\1{5,}", Pattern.DOTALL);
    private static final String LENIENT_JAMO = "ㅋㅎㅠㅜㅡㅇ";
    private static final int REPEAT_LIMIT = 10;
    private static final int LENIENT_REPEAT_LIMIT = 20;
    private static final int MAX_NEWLINES = 3;

    private final Supplier<Set<String>> bannedWords;

    public MessagePolicy(Supplier<Set<String>> bannedWords) {
        this.bannedWords = bannedWords;
    }

    public Result check(String rawMessage, String rawNickname, boolean showNickname) {
        String message = normalizeMessage(rawMessage);
        if (message.codePointCount(0, message.length()) > Letter.MESSAGE_MAX) {
            return Result.blocked(RULE_LENGTH, "메시지는 " + Letter.MESSAGE_MAX + "자까지 쓸 수 있어요.");
        }
        String nickname = null;
        if (showNickname) {
            nickname = normalizeSingleLine(rawNickname);
            if (nickname.isEmpty()) {
                return Result.blocked(RULE_NICKNAME_REQUIRED, "별명을 쓰거나 익명으로 보내 주세요.");
            }
            if (nickname.codePointCount(0, nickname.length()) > Letter.NICKNAME_MAX) {
                return Result.blocked(RULE_LENGTH, "별명은 " + Letter.NICKNAME_MAX + "자까지 쓸 수 있어요.");
            }
            if (isReservedNickname(nickname)) {
                return Result.blocked(RULE_NICKNAME_RESERVED, "운영자나 서비스로 보일 수 있는 별명은 쓸 수 없어요.");
            }
        }
        for (String text : new String[] {message, nickname}) {
            if (text == null || text.isEmpty()) {
                continue;
            }
            if (URL.matcher(text).find()) {
                return Result.blocked(RULE_URL, "링크는 넣을 수 없어요.");
            }
            if (PHONE.matcher(text).find() || EMAIL.matcher(text).find() || HANDLE.matcher(text).find()
                    || hasMessengerId(text)) {
                return Result.blocked(RULE_CONTACT, "연락처나 계정 아이디는 넣을 수 없어요.");
            }
            if (hasExcessiveRepeat(text)) {
                return Result.blocked(RULE_REPEAT, "같은 글자를 너무 많이 반복했어요.");
            }
            if (containsBannedWord(text)) {
                return Result.blocked(RULE_BANNED, "쓸 수 없는 표현이 있어요.");
            }
        }
        return Result.ok(message.isEmpty() ? null : message, nickname);
    }

    /**
     * 직접 적은 노래: 제목(필수)과 가수(선택). 메시지와 같은 기준으로 링크·연락처·반복·금칙어를 막는다.
     */
    public SongResult checkSong(String rawTitle, String rawArtist) {
        String title = normalizeSingleLine(rawTitle);
        if (title.isEmpty()) {
            return SongResult.blocked(RULE_SONG_REQUIRED, FIELD_SONG_TITLE, "노래 제목을 적어 주세요.");
        }
        Result t = checkLine(title, Letter.SONG_TITLE_MAX, "노래 제목", true);
        if (!t.ok()) {
            return SongResult.blocked(t.rule(), FIELD_SONG_TITLE, t.userMessage());
        }
        String artist = normalizeSingleLine(rawArtist);
        if (artist.isEmpty()) {
            return new SongResult(true, null, null, null, title, null);
        }
        Result a = checkLine(artist, Letter.SONG_ARTIST_MAX, "가수 이름", true);
        if (!a.ok()) {
            return SongResult.blocked(a.rule(), FIELD_SONG_ARTIST, a.userMessage());
        }
        return new SongResult(true, null, null, null, title, artist);
    }

    /** 박스 제목·소개처럼 공개되는 한 줄 텍스트. 빈 값이면 message=null. */
    public Result checkPublicText(String raw, int max, String fieldLabel, boolean required) {
        String text = normalizeSingleLine(raw);
        if (text.isEmpty()) {
            return required ? Result.blocked(RULE_LENGTH, withJosa(fieldLabel, "을", "를") + " 써 주세요.")
                    : Result.ok(null, null);
        }
        return checkLine(text, max, fieldLabel, false);
    }

    /** 정리된 한 줄(비어 있지 않음): 길이 → 링크 → 연락처 → 반복 → 금칙어. */
    private Result checkLine(String text, int max, String label, boolean blockHandles) {
        if (text.codePointCount(0, text.length()) > max) {
            return Result.blocked(RULE_LENGTH, withJosa(label, "은", "는") + " " + max + "자까지 쓸 수 있어요.");
        }
        if (URL.matcher(text).find()) {
            return Result.blocked(RULE_URL, label + "에는 링크를 넣을 수 없어요.");
        }
        if (PHONE.matcher(text).find() || EMAIL.matcher(text).find()) {
            return Result.blocked(RULE_CONTACT, label + "에는 연락처를 넣을 수 없어요.");
        }
        if (blockHandles && (HANDLE.matcher(text).find() || hasMessengerId(text))) {
            return Result.blocked(RULE_CONTACT, label + "에는 계정 아이디를 넣을 수 없어요.");
        }
        if (hasExcessiveRepeat(text)) {
            return Result.blocked(RULE_REPEAT, "같은 글자를 너무 많이 반복했어요.");
        }
        if (containsBannedWord(text)) {
            return Result.blocked(RULE_BANNED, label + "에 쓸 수 없는 표현이 있어요.");
        }
        return Result.ok(text, null);
    }

    /** 마지막 글자의 받침에 맞춰 조사를 붙인다("제목을", "소개를"). 한글이 아니면 받침 있는 쪽. */
    static String withJosa(String word, String afterConsonant, String afterVowel) {
        char last = word.charAt(word.length() - 1);
        boolean vowelEnd = last >= 0xAC00 && last <= 0xD7A3 && (last - 0xAC00) % 28 == 0;
        return word + (vowelEnd ? afterVowel : afterConsonant);
    }

    /**
     * 메신저 이름 뒤의 아이디. "아이디"·"id"라고 적었으면 그대로, 아니면 영문과 숫자·밑줄·점이 섞인 값만 아이디로 본다
     * ("인스타 story 봤어", "카톡 2024년"은 통과).
     */
    static boolean hasMessengerId(String text) {
        Matcher m = MESSENGER.matcher(text);
        while (m.find()) {
            Matcher id = MESSENGER_ID.matcher(text).region(m.end(), text.length());
            if (!id.lookingAt()) {
                continue;
            }
            String between = id.group(1);
            String value = id.group(3);
            boolean named = id.group(2) != null || between.contains("아이디") || between.contains("아뒤");
            boolean letters = value.chars().anyMatch(c -> c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z');
            boolean idLike = value.chars().anyMatch(c -> c >= '0' && c <= '9' || c == '_' || c == '.');
            if (named || letters && idLike) {
                return true;
            }
        }
        return false;
    }

    static boolean isReservedNickname(String nickname) {
        String compact = compact(nickname);
        for (String w : RESERVED_NICKNAMES_KO) {
            if (compact.contains(w)) {
                return true;
            }
        }
        return RESERVED_NICKNAME_EN.matcher(nickname).find();
    }

    static String normalizeMessage(String raw) {
        if (raw == null) {
            return "";
        }
        String s = Normalizer.normalize(raw, Normalizer.Form.NFC);
        s = INVISIBLE.matcher(s).replaceAll("");
        s = s.replace("\r\n", "\n").replace('\r', '\n');
        s = CONTROL_EXCEPT_NEWLINE.matcher(s).replaceAll("");
        s = MANY_NEWLINES.matcher(s).replaceAll("\n\n");
        s = s.strip();
        int newlines = 0;
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\n') {
                newlines++;
                sb.append(newlines > MAX_NEWLINES ? ' ' : '\n');
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    static String normalizeSingleLine(String raw) {
        return normalizeMessage(raw).replace('\n', ' ').strip();
    }

    static boolean hasExcessiveRepeat(String text) {
        int prev = -1;
        int run = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isWhitespace(cp)) {
                prev = -1;
                run = 0;
                continue;
            }
            run = (cp == prev) ? run + 1 : 1;
            prev = cp;
            int limit = LENIENT_JAMO.indexOf(cp) >= 0 ? LENIENT_REPEAT_LIMIT : REPEAT_LIMIT;
            if (run >= limit) {
                return true;
            }
        }
        Matcher m = GROUP_REPEAT.matcher(text.replace(" ", ""));
        while (m.find()) {
            String group = m.group(1);
            boolean singleChar = group.codePoints().distinct().count() < 2;
            boolean lenientOnly = group.chars().allMatch(c -> LENIENT_JAMO.indexOf(c) >= 0);
            if (!singleChar && !lenientOnly) {
                return true;
            }
        }
        return false;
    }

    boolean containsBannedWord(String text) {
        Set<String> words = bannedWords.get();
        if (words == null || words.isEmpty()) {
            return false;
        }
        String compact = compact(text);
        for (String w : words) {
            if (!w.isEmpty() && compact.contains(w)) {
                return true;
            }
        }
        return false;
    }

    /** 공백·숫자·기호를 빼고 소문자로 만든다. 금칙어 목록도 같은 함수로 정규화해 둔다. */
    public static String compact(String text) {
        String s = Normalizer.normalize(text, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(s.length());
        s.codePoints().filter(Character::isLetter).forEach(sb::appendCodePoint);
        return sb.toString();
    }

    public record Result(boolean ok, String rule, String userMessage, String message, String nickname) {

        static Result ok(String message, String nickname) {
            return new Result(true, null, null, message, nickname);
        }

        static Result blocked(String rule, String userMessage) {
            return new Result(false, rule, userMessage, null, null);
        }
    }

    /** 직접 적은 노래 검사 결과. 막혔으면 field 가 걸린 칸(song·artist)이다. */
    public record SongResult(boolean ok, String rule, String field, String userMessage, String title, String artist) {

        static SongResult blocked(String rule, String field, String userMessage) {
            return new SongResult(false, rule, field, userMessage, null, null);
        }
    }
}
