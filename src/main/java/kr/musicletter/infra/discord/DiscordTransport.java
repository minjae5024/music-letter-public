package kr.musicletter.infra.discord;

/** 디스코드 웹훅 전송. 웹훅이 없으면 로그로만 남긴다. */
public interface DiscordTransport {

    void post(String content);
}
