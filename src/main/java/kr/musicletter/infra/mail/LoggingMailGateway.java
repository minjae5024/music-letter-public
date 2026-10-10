package kr.musicletter.infra.mail;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** ML_MAIL_MODE=log 일 때. 실제로 보내지 않고 제목만 로그에 남긴다(받는 주소는 가린다). */
public class LoggingMailGateway implements MailGateway {

    private static final Logger log = LoggerFactory.getLogger(LoggingMailGateway.class);

    @Override
    public void send(String to, String subject, String textBody) {
        log.info("[mail:log] to={} subject={}", mask(to), subject);
    }

    static String mask(String email) {
        if (email == null) {
            return "-";
        }
        int at = email.indexOf('@');
        if (at <= 1) {
            return "***" + (at >= 0 ? email.substring(at) : "");
        }
        return email.charAt(0) + "***" + email.substring(at);
    }
}
