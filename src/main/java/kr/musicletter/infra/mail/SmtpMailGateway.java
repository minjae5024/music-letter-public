package kr.musicletter.infra.mail;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.util.StringUtils;

/**
 * JavaMailSender(SMTP) 발송. 운영은 Gmail(587 STARTTLS, 앱 비밀번호), 로컬은 Mailpit, 테스트는 GreenMail.
 * 보내는 사람은 ML_MAIL_FROM("Music Letter <주소>"), 답장은 문의 메일함(ML_CONTACT_EMAIL)으로 가게 한다.
 */
public class SmtpMailGateway implements MailGateway {

    private static final Logger log = LoggerFactory.getLogger(SmtpMailGateway.class);

    private final JavaMailSender sender;
    private final String from;
    private final InternetAddress replyTo;

    public SmtpMailGateway(JavaMailSender sender, String from, String replyTo) {
        this.sender = sender;
        this.from = from;
        this.replyTo = parseReplyTo(replyTo);
    }

    /** 문의 주소가 잘못돼도 알림 메일은 나가야 하므로 Reply-To 만 뺀다. */
    static InternetAddress parseReplyTo(String address) {
        if (!StringUtils.hasText(address)) {
            return null;
        }
        try {
            return new InternetAddress(address.strip(), true);
        } catch (AddressException e) {
            log.warn("ML_CONTACT_EMAIL is not a valid address, mails go out without Reply-To");
            return null;
        }
    }

    @Override
    public void send(String to, String subject, String textBody) {
        try {
            MimeMessage message = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, false, "UTF-8");
            helper.setFrom(from);
            if (replyTo != null) {
                helper.setReplyTo(replyTo);
            }
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(textBody, false);
            sender.send(message);
        } catch (MessagingException e) {
            throw new MailSendException("mail compose failed", e);
        }
    }
}
