package kr.musicletter.app.notify;

import java.util.List;
import java.util.Map;
import kr.musicletter.config.MusicLetterProperties;
import kr.musicletter.domain.Member;
import kr.musicletter.domain.NotificationOutbox;
import kr.musicletter.infra.Json;
import org.springframework.stereotype.Component;

/**
 * 알림 문구. 편지 본문 전체는 넣지 않는다(곡 제목·채널까지만). 카카오 텍스트는 200자 안.
 */
@Component
public class MessageComposer {

    /** 카카오 텍스트 템플릿 한도. 넘으면 HttpKakaoApi 가 끝을 잘라 알림 설정 링크가 사라진다. */
    static final int KAKAO_TEXT_MAX = 200;
    /** 박스가 열렸을 때 덧붙이는 권유. 카카오 한도 안에 들어갈 때만 붙인다(긴 제목이면 뺀다). */
    static final String OPENED_CARD_NUDGE = "\n마음에 드는 편지는 카드로 저장해 스토리에 올려 보세요.";

    private final MusicLetterProperties props;

    public MessageComposer(MusicLetterProperties props) {
        this.props = props;
    }

    public record Composed(String subject, String text, String link, String buttonTitle) {
    }

    public Composed compose(NotificationOutbox o, Member member) {
        Map<String, Object> p = Json.map(o.getPayload());
        return switch (o.getType()) {
            case LETTER_RECEIVED -> letterReceived(p);
            case LETTER_BATCH -> letterBatch(p);
            case SEAL_OPENED -> sealOpened(p);
            case DIGEST -> digest(p);
            case EMAIL_VERIFY -> emailVerify(p);
            case SENDER_NOTIFY -> senderNotify(p);
            case REPORT_RESULT -> reportResult(p);
        };
    }

    private Composed letterReceived(Map<String, Object> p) {
        String box = str(p, "boxTitle");
        String link = props.absoluteUrl("/me/boxes/" + p.get("boxId"));
        if (Boolean.TRUE.equals(p.get("sealed"))) {
            String text = "[" + box + "] " + p.get("seq") + "통째 편지가 도착했어요.\n박스는 " + str(p, "sealUntil")
                    + "에 열려요." + capNote(p);
            return new Composed("[" + box + "] " + p.get("seq") + "통째 편지가 도착했어요", withFooter(text, link), link,
                    "뮤직박스 보기");
        }
        // 곡명·채널은 넣지 않는다. YouTube API 데이터를 메일·카카오톡으로 내보내지 않고(YouTube API 정책 III.G),
        // 직접 적은 노래도 같은 모양으로 둔다. 노래는 수신함에서 본다.
        String text = "[" + box + "] 새 노래 편지가 도착했어요.\n수신함에서 노래와 편지를 확인해 보세요." + capNote(p);
        return new Composed("[" + box + "] 새 노래 편지가 도착했어요", withFooter(text, link), link, "편지 보기");
    }

    /** 방금 알린 박스에 이어서 온 편지를 모은 알림. 곡 정보 없이 통 수만 알린다. */
    private Composed letterBatch(Map<String, Object> p) {
        String box = str(p, "boxTitle");
        String link = props.absoluteUrl("/me/boxes/" + p.get("boxId"));
        boolean sealed = Boolean.TRUE.equals(p.get("sealed"));
        String head = "[" + box + "] 편지 " + p.get("count") + "통이 더 도착했어요";
        String text = head + "." + (sealed ? "\n박스는 " + str(p, "sealUntil") + "에 열려요." : "") + capNote(p);
        return new Composed(head, withFooter(text, link), link, sealed ? "뮤직박스 보기" : "편지 보기");
    }

    /** 박스의 하루 알림 상한에 닿은 마지막 알림이면 덧붙인다. */
    private static String capNote(Map<String, Object> p) {
        return Boolean.TRUE.equals(p.get("lastToday")) ? "\n오늘은 이 박스 알림을 더 보내지 않아요. 수신함에서 확인해 주세요." : "";
    }

    private Composed sealOpened(Map<String, Object> p) {
        String box = str(p, "boxTitle");
        String link = props.absoluteUrl("/me/boxes/" + p.get("boxId"));
        String text = "[" + box + "] 박스가 열렸어요. 편지 " + p.get("letterCount") + "통을 확인해 보세요.";
        String body = withFooter(text + OPENED_CARD_NUDGE, link);
        if (body.length() > KAKAO_TEXT_MAX) {
            body = withFooter(text, link);
        }
        return new Composed("[" + box + "] 박스가 열렸어요", body, link, "편지 열기");
    }

    @SuppressWarnings("unchecked")
    private Composed digest(Map<String, Object> p) {
        String link = props.absoluteUrl("/me");
        StringBuilder sb = new StringBuilder("오늘 도착한 편지 " + p.get("total") + "통이에요.\n");
        Object items = p.get("items");
        if (items instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> m) {
                    sb.append("\n- ").append(m.get("boxTitle")).append(": ").append(m.get("count")).append("통");
                }
            }
        }
        sb.append("\n\n오늘은 메일 발송 한도를 넘어서 저녁에 모아 보내요.");
        return new Composed("오늘 도착한 편지 " + p.get("total") + "통", withFooter(sb.toString(), link), link, "열어 보기");
    }

    private Composed emailVerify(Map<String, Object> p) {
        String link = props.absoluteUrl("/me/verify-email?token=" + str(p, "token"));
        String text = "Music Letter 알림 메일 주소를 확인해 주세요.\n\n아래 링크를 24시간 안에 열면 인증이 끝나요.\n" + link
                + "\n\n직접 요청하지 않았다면 이 메일을 무시하세요.";
        return new Composed("Music Letter 이메일 확인", text, link, "이메일 확인");
    }

    private Composed senderNotify(Map<String, Object> p) {
        String link = props.absoluteUrl("/b/" + str(p, "boxSlug"));
        String unsubscribe = props.absoluteUrl("/n/unsubscribe/" + str(p, "unsubscribeToken"));
        String text = "보낸 노래를 [" + str(p, "boxTitle") + "] 주인이 열어 봤어요.\n" + link
                + "\n\n이 알림은 한 번만 보내고, 메일 주소는 보낸 직후 지웠어요."
                + "\n받고 싶지 않았다면: " + unsubscribe;
        return new Composed("보낸 노래를 주인이 열어 봤어요", text, link, "뮤직박스 보기");
    }

    private Composed reportResult(Map<String, Object> p) {
        String text = str(p, "reportedAt") + "에 접수한 신고를 처리했어요.\n처리 결과: " + str(p, "actionLabel")
                + "\n\n문의: " + (props.contactEmail() == null ? "" : props.contactEmail());
        String link = props.absoluteUrl("/p/report");
        return new Composed("Music Letter 신고 처리 결과", text, link, "신고 안내");
    }

    private String withFooter(String text, String link) {
        return text + "\n\n" + link + "\n\n알림 설정(받지 않음으로 끌 수 있어요): " + props.absoluteUrl("/me/settings/notifications");
    }

    private static String str(Map<String, Object> p, String key) {
        Object v = p.get(key);
        return v == null ? "" : String.valueOf(v);
    }
}
