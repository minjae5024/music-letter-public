package kr.musicletter.infra.mail;

/**
 * ML_MAIL_MODE=disabled 일 때. OutboxWorker 가 EMAIL 행을 먼저 취소하므로 불리지 않아야 한다.
 * 불리면 조용히 보낸 것(SENT)이 되는 대신 실패로 드러나게 던진다.
 */
public class DisabledMailGateway implements MailGateway {

    @Override
    public void send(String to, String subject, String textBody) {
        throw new IllegalStateException("mail disabled");
    }
}
