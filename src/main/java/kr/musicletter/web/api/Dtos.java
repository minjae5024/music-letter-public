package kr.musicletter.web.api;

import java.util.List;

/** JSON API 응답·요청 모양. 프런트엔드의 src/types.ts 와 이름을 맞춘다. */
public final class Dtos {

    private Dtos() {
    }

    public record BoxPublic(String slug, String title, String description, int letterCount, int publishedCount,
                            boolean sealed, String sealUntilText, String remaining, boolean owner, Long ownerBoxId,
                            String shareUrl) {
    }

    /** paused: 주인이 편지 받기를 잠시 멈춘 박스(보내기 화면은 안내를 보이고 보내기를 막는다). */
    /** searchToken: 유튜브 검색·링크 확인에 붙이는 토큰(YoutubeAccess, 6시간, 이 박스와 이 브라우저에 묶임). */
    public record SendPage(BoxPublic box, String submitKey, boolean searchAvailable, String unavailableMessage,
                           boolean showSongs, boolean paused, String pausedMessage, String searchToken) {
    }

    /** 요청 JSON 에 빠진 boolean 은 false 다. 기본형으로 두면 Jackson 3 가 빠진 칸을 400 으로 거부한다. */
    public static boolean flag(Boolean b) {
        return Boolean.TRUE.equals(b);
    }

    /** turnstileToken: 서버가 TURNSTILE_REQUIRED 로 봇 확인을 요구했을 때 화면의 확인 위젯이 준 토큰(평소엔 빈 값). */
    public record SendRequest(String submitKey, String source, String songTitle, String songArtist, String videoId,
                              String videoUrl, String message, Boolean showNickname, String nickname,
                              String turnstileToken) {
    }

    /**
     * 보낸 직후 완료 화면 값. tile 은 받은 사람의 공개 화면에 보일 모습(공개 화면용 타일, 주인 값 없음),
     * showSongs 는 보내기 화면과 같은 기준(봉인 아님·공개 곡 있음)으로 "공개된 노래 보기"를 보일지.
     */
    public record Sent(String slug, String letterPublicId, int seq, boolean sealed, String sealUntilText,
                       String boxTitle, String notifyToken, boolean showSongs, LetterTile tile) {
    }

    public record Reason(String name, String label) {
    }

    /**
     * 편지 타일 한 장. thumb 은 30일 규칙 안의 썸네일(없으면 null, 그때 화면이 제목·가수로 노래 그림을 그린다),
     * play 는 재생할 수 있는 영상 ID(없으면 null),
     * id 는 주인에게만 준다. nicknamed 면 from 은 보낸 사람이 적은 별명이다(화면이 "(별명)"을 붙인다).
     */
    public record LetterTile(Long id, String publicId, String title, String artist, String from, boolean nicknamed,
                             String meta,
                             String thumb, String play, String note, String yt,
                             String ytLabel, String message, String status, boolean unread, boolean canBlock,
                             String pageUrl) {
    }

    public record SongsPage(BoxPublic box, List<LetterTile> tiles, int page, int totalPages, List<Reason> reasons) {
    }

    public record PublicLetter(BoxPublic box, LetterTile tile, String shareUrl, List<Reason> reasons) {
    }

    public record Notice(String notice) {
    }

    public record NotifyRequest(String token, String email) {
    }

    /** 공개 신고(letterRef)와 수신함 신고(alsoBlock)가 함께 쓴다. 연락 이메일은 받지 않는다(신고한 회원으로 남긴다). */
    public record ReportRequest(String letterRef, String reason, String detail, Boolean alsoBlock) {
    }

    public record BlockRequest(Boolean hideOthers) {
    }

    public record PauseRequest(Boolean paused) {
    }

    /** 관리자 직접 조치의 메모(선택). */
    public record AdminNoteRequest(String note) {
    }

    /** utm 칸은 처음 들어온 링크의 유입 경로(화면이 이 탭에 저장해 둔 값). 지표에만 쓰고 박스에 붙이지 않는다. */
    public record CreateBox(String title, String description, String sealMode, String sealUntil, String utmSource,
                            String utmCampaign, String utmContent) {
    }

    public record BoxSettings(String title, String description) {
    }

    public record SealRequest(String sealUntil) {
    }

    public record ChannelRequest(String channel) {
    }

    public record EmailRequest(String email) {
    }

    public record ConfirmRequest(String confirm) {
    }

    /** useLoginEmail: 선택 동의. 로그인 계정의 이메일로 새 편지 알림 받기. */
    public record SignupRequest(Boolean ageOver14, Boolean agreeTerms, Boolean agreePrivacy, Boolean useLoginEmail,
                                String utmSource, String utmCampaign, String utmContent) {
    }

    public record DevLoginRequest(String provider, String userId, String email, Boolean emailVerified) {
    }

    public record Next(String next) {
    }
}
