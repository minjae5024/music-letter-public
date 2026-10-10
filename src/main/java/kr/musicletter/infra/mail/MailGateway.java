package kr.musicletter.infra.mail;

/** 이메일 발송 어댑터. 지금은 Gmail SMTP, 나중에 발송 서비스로 바꿀 수 있게 인터페이스로 둔다. */
public interface MailGateway {

    void send(String to, String subject, String textBody);
}
