package kr.musicletter.domain;

import java.text.Normalizer;
import java.util.ArrayList;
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
    /**
     * 띄어쓰기를 지우면 '시발'·'씨발'이 되는 말의 뒷부분. 앞 글자 '시'(6시, 다시, 도시)와 '씨'(민지 씨, 아저씨)에 붙여
     * 예외로 쓴다. "시발 표정"처럼 욕 뒤에 바로 이어질 만한 말(발음·발생·발전 등)은 넣지 않는다.
     */
    private static final List<String> SIBAL_TAILS = List.of("발매", "발표", "발송", "발차", "발라드", "발레", "발렌",
            "발견", "발휘", "발걸음", "발길", "발랄", "발탁", "발끝", "발목", "발바닥", "발자국", "발코니");
    /**
     * 금칙어 오탐 예외. 띄어쓰기·숫자·기호를 지우면 금칙어를 품게 되는 평범한 말이다("6시 발매" → "시발매").
     * 금칙어가 예외 하나 안에 통째로 들어 있을 때만 봐준다. 운영 목록(ML_BANNED_WORDS_FILE) 단어의 예외도 여기 둔다.
     */
    private static final List<String> FALSE_POSITIVES = List.of(
            // 시발·씨빨·씨팔
            "시발점", "시발역", "씨빨리", "씨빨래", "씨빨간", "씨빨강", "씨빨갛", "씨팔로", "씨팔찌", "씨팔짱", "씨팔꿈치",
            "씨팔뚝",
            // 창녀(동창 녀석), 죽어라(죽어라 연습), 병신(중2병 신곡, 꽃병 신기해), 섹스(색소폰 오기)
            "동창녀", "창녀석", "죽어라연습", "죽어라노력", "죽어라공부", "죽어라달려", "죽어라뛰", "죽어라준비", "죽어라외워",
            "죽어라일만", "죽어라일해", "병신곡", "병신청", "병신기해", "병신기하", "섹스폰", "섹스앤더시티",
            // 영어(push it, this hit)
            "pushit", "wishit", "finishit", "hishit",
            // 운영 목록 초안의 단어: 염병(전염병), 메갈(메갈로돈), 맘충(맘 충분히), 짱깨(짱 깨끗), 갈보(갈보리, 갈 보람),
            // 삼일한(삼일 한정), 개독(개 독특), 애널(애널리스트), 쪽바리(오른쪽 바리스타), 급식충(급식 충분)
            "전염병", "메갈로", "맘충분", "맘충전", "맘충만", "맘충격", "짱깨끗", "짱깨어", "짱깨달", "갈보리", "갈보람",
            "삼일한정", "삼일한번", "개독특", "개독하", "개독해", "개독립", "개독서", "애널리", "쪽바리스타", "급식충분");
    private static final String CHOSEONG = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ";
    private static final String JONGSEONG = "ㄱㄲㄳㄴㄵㄶㄷㄹㄺㄻㄼㄽㄾㄿㅀㅁㅂㅄㅅㅆㅇㅈㅊㅋㅌㅍㅎ";
    /** 비교용 예외 목록(compact 한 값). */
    static final List<String> EXCEPTIONS = buildExceptions();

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
     * 다만 영문 금칙어는 보지 않는다("Bitch Better Have My Money"처럼 노래 제목에 정당하게 들어간다).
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

    /**
     * 정리된 한 줄(비어 있지 않음): 길이 → 링크 → 연락처 → 반복 → 금칙어.
     * songField 면 계정 아이디도 막고, 영문 금칙어는 건너뛴다.
     */
    private Result checkLine(String text, int max, String label, boolean songField) {
        if (text.codePointCount(0, text.length()) > max) {
            return Result.blocked(RULE_LENGTH, withJosa(label, "은", "는") + " " + max + "자까지 쓸 수 있어요.");
        }
        if (URL.matcher(text).find()) {
            return Result.blocked(RULE_URL, label + "에는 링크를 넣을 수 없어요.");
        }
        if (PHONE.matcher(text).find() || EMAIL.matcher(text).find()) {
            return Result.blocked(RULE_CONTACT, label + "에는 연락처를 넣을 수 없어요.");
        }
        if (songField && (HANDLE.matcher(text).find() || hasMessengerId(text))) {
            return Result.blocked(RULE_CONTACT, label + "에는 계정 아이디를 넣을 수 없어요.");
        }
        if (hasExcessiveRepeat(text)) {
            return Result.blocked(RULE_REPEAT, "같은 글자를 너무 많이 반복했어요.");
        }
        if (containsBannedWord(text, songField)) {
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
        return containsBannedWord(text, false);
    }

    /**
     * 띄어쓰기 등을 지운 글에서 금칙어를 찾는다. 예외(EXCEPTIONS) 하나 안에 통째로 든 자리는 건너뛴다.
     * 예외는 자기 자리만 가리므로 "시발 6시 발매"의 앞쪽 '시발'은 그대로 걸린다.
     * 금칙어 수만큼 indexOf 를 도는 단순 비교다. 글이 100자 안이라 목록이 수백 개여도 한 번에 수십 마이크로초 수준이다.
     *
     * @param skipLatin 영문으로만 된 금칙어를 건너뛴다(노래 제목·가수에는 영어 욕이 정당하게 들어간다).
     */
    boolean containsBannedWord(String text, boolean skipLatin) {
        Set<String> words = bannedWords.get();
        if (words == null || words.isEmpty()) {
            return false;
        }
        String compact = compact(text);
        List<int[]> masked = exceptionSpans(compact);
        for (String w : words) {
            if (w.isEmpty() || skipLatin && isLatin(w)) {
                continue;
            }
            for (int i = compact.indexOf(w); i >= 0; i = compact.indexOf(w, i + 1)) {
                if (!insideAny(masked, i, i + w.length())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static List<int[]> exceptionSpans(String compact) {
        List<int[]> spans = new ArrayList<>();
        for (String e : EXCEPTIONS) {
            for (int i = compact.indexOf(e); i >= 0; i = compact.indexOf(e, i + 1)) {
                spans.add(new int[] {i, i + e.length()});
            }
        }
        return spans;
    }

    private static boolean insideAny(List<int[]> spans, int start, int end) {
        for (int[] s : spans) {
            if (s[0] <= start && end <= s[1]) {
                return true;
            }
        }
        return false;
    }

    private static boolean isLatin(String word) {
        return word.chars().allMatch(c -> c >= 'a' && c <= 'z');
    }

    private static List<String> buildExceptions() {
        List<String> out = new ArrayList<>();
        for (String head : List.of("시", "씨")) {
            SIBAL_TAILS.forEach(tail -> out.add(head + tail));
        }
        FALSE_POSITIVES.forEach(w -> out.add(compact(w)));
        return List.copyOf(out);
    }

    /**
     * 공백·숫자·기호를 빼고 소문자로 만든다. 금칙어 목록도 같은 함수로 정규화해 둔다.
     * 전각 영문(ｆｕｃｋ)·반각 자모·원문자(㉠)는 NFKC 로 접는다. 글 전체에 NFKC 를 걸면 한글 호환 자모가
     * 조합형 자모로 바뀌고 이어지는 모음과 합쳐져("ㅅㅂㅠㅠ" → "ᄉ뷰ᅲ") 'ㅅㅂ'을 놓치므로, 한 글자씩 접고
     * 자모는 호환 자모로 되돌린다. 완성형 한글과 호환 자모는 그대로 둔다.
     */
    public static String compact(String text) {
        String s = Normalizer.normalize(text, Normalizer.Form.NFC);
        StringBuilder folded = new StringBuilder(s.length());
        s.codePoints().forEach(cp -> {
            boolean keep = cp < 0x80 || cp >= 0xAC00 && cp <= 0xD7A3 || cp >= 0x3131 && cp <= 0x318E;
            if (keep) {
                folded.appendCodePoint(cp);
            } else {
                Normalizer.normalize(Character.toString(cp), Normalizer.Form.NFKC).codePoints()
                        .map(MessagePolicy::toCompatibilityJamo).forEach(folded::appendCodePoint);
            }
        });
        String lower = folded.toString().toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(lower.length());
        lower.codePoints().filter(Character::isLetter).forEach(sb::appendCodePoint);
        return sb.toString();
    }

    /** 조합형 자모(U+1100 블록의 현대 자모)를 호환 자모(ㄱ·ㅏ)로 바꾼다. 나머지는 그대로. */
    private static int toCompatibilityJamo(int cp) {
        if (cp >= 0x1100 && cp <= 0x1112) {
            return CHOSEONG.charAt(cp - 0x1100);
        }
        if (cp >= 0x1161 && cp <= 0x1175) {
            return 0x314F + (cp - 0x1161);
        }
        if (cp >= 0x11A8 && cp <= 0x11C2) {
            return JONGSEONG.charAt(cp - 0x11A8);
        }
        return cp;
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
