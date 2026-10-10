package kr.musicletter.infra.mail;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.mail.internet.MimeMessage;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mail.javamail.JavaMailSenderImpl;

/** 보내는 사람 표시와 Reply-To. 문의 주소가 잘못돼도 알림 메일 자체는 나가야 한다. */
class SmtpMailGatewayTest {

    /** 보내지 않고 만든 메시지만 모은다. */
    static class CapturingSender extends JavaMailSenderImpl {

        final List<MimeMessage> sent = new ArrayList<>();

        @Override
        public void send(MimeMessage mimeMessage) {
            sent.add(mimeMessage);
        }
    }

    @Test
    void 보내는_사람_이름을_붙이고_답장은_문의_메일로_보낸다() throws Exception {
        CapturingSender sender = new CapturingSender();
        new SmtpMailGateway(sender, "Music Letter <ml@example.com>", "report@example.com")
                .send("owner@example.com", "제목", "본문");

        MimeMessage m = sender.sent.getFirst();
        assertThat(m.getFrom()[0].toString()).isEqualTo("Music Letter <ml@example.com>");
        assertThat(m.getHeader("Reply-To")).containsExactly("report@example.com");
    }

    @Test
    void 문의_주소가_잘못됐거나_비었으면_Reply_To_없이_보낸다() throws Exception {
        for (String contact : new String[] {"<신고·문의 전용 이메일>", "not an address", "", null}) {
            CapturingSender sender = new CapturingSender();
            new SmtpMailGateway(sender, "Music Letter <ml@example.com>", contact).send("owner@example.com", "제목", "본문");

            assertThat(sender.sent).as(String.valueOf(contact)).hasSize(1);
            assertThat(sender.sent.getFirst().getHeader("Reply-To")).as(String.valueOf(contact)).isNull();
        }
    }
}
