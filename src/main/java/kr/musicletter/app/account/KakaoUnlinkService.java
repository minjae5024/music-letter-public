package kr.musicletter.app.account;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import kr.musicletter.app.notify.KakaoTokenService;
import kr.musicletter.app.notify.KakaoTokenService.Detached;
import kr.musicletter.app.ops.JobRunner;
import kr.musicletter.domain.KakaoUnlinkRetry;
import kr.musicletter.domain.Member;
import kr.musicletter.domain.Provider;
import kr.musicletter.infra.discord.DiscordNotifier;
import kr.musicletter.infra.kakao.KakaoApi;
import kr.musicletter.infra.persistence.KakaoTokenRepository;
import kr.musicletter.infra.persistence.KakaoUnlinkRetryRepository;
import kr.musicletter.infra.persistence.MemberRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 카카오 연결 끊기(탈퇴)와 동의 철회(알림 해제). 카카오 문서는 서비스 탈퇴 때 연결 끊기를 반드시 부르라고 한다.
 * 탈퇴: 트랜잭션 안에서 끊을 카카오 회원번호를 kakao_unlink_retry 에 넣고(plan), 커밋 뒤 바로 한 번 끊는다(attemptAll).
 * 저장해 둔 알림 토큰이 있으면 그 토큰으로, 없거나 거절되면 어드민 키로 끊는다. 실패해도 탈퇴는 끝나고,
 * 매시 20분 잡(retryDue)이 어드민 키로 다시 끊는다. 성공·8번 실패·7일 경과 중 먼저 오는 때에 행을 지운다.
 * 같은 카카오 계정을 아직 쓰는 회원(다시 가입했거나, 다른 회원이 알림용으로 연결)이 있으면 끊지 않고 행만 지운다.
 */
@Service
public class KakaoUnlinkService {

    private static final Logger log = LoggerFactory.getLogger(KakaoUnlinkService.class);
    static final int BATCH = 50;

    private final KakaoApi api;
    private final KakaoTokenService kakaoTokens;
    private final KakaoTokenRepository tokens;
    private final KakaoUnlinkRetryRepository retries;
    private final MemberRepository members;
    private final DiscordNotifier discord;
    private final TransactionTemplate tx;
    private final Clock clock;

    public KakaoUnlinkService(KakaoApi api, KakaoTokenService kakaoTokens, KakaoTokenRepository tokens,
                              KakaoUnlinkRetryRepository retries, MemberRepository members, DiscordNotifier discord,
                              TransactionTemplate tx, Clock clock) {
        this.api = api;
        this.kakaoTokens = kakaoTokens;
        this.tokens = tokens;
        this.retries = retries;
        this.members = members;
        this.discord = discord;
        // 탈퇴·알림 해제가 커밋된 뒤(afterCommit)에도 부르므로 늘 새 트랜잭션을 쓴다. 기본(REQUIRED)이면 아직 묶여 있는
        // 이미 커밋된 트랜잭션에 참여해, 재시도 행 삭제·실패 기록이 커밋되지 않고 사라진다.
        this.tx = new TransactionTemplate(tx.getTransactionManager());
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = clock;
    }

    /** 탈퇴 뒤 끊을 카카오 계정. token 은 알림용으로 저장해 둔 토큰(없으면 null: 어드민 키로 끊는다). */
    public record Target(String kakaoUserId, Detached token) {

        @Override
        public String toString() {
            return "Target[***]";
        }
    }

    /**
     * 탈퇴 트랜잭션 안에서, 회원 행을 지우기 전(토큰 행이 CASCADE 로 사라지기 전)에 부른다.
     * 카카오 로그인 회원번호와 알림용으로 연결한 카카오 회원번호가 다르면 둘 다 끊는다. 끊을 것이 없으면 빈 목록.
     */
    public List<Target> plan(Member member) {
        Map<String, Target> targets = new LinkedHashMap<>();
        if (member.getProvider() == Provider.KAKAO) {
            targets.put(member.getProviderUserId(), new Target(member.getProviderUserId(), null));
        }
        Optional<Detached> token = kakaoTokens.detach(member.getId());
        token.ifPresent(d -> targets.put(d.kakaoUserId(), new Target(d.kakaoUserId(), d)));
        Instant now = clock.instant();
        for (Target t : targets.values()) {
            retries.upsert(t.kakaoUserId(), now.plus(KakaoUnlinkRetry.FIRST_GRACE), now);
        }
        return List.copyOf(targets.values());
    }

    /** 탈퇴가 커밋된 뒤 바로 한 번 끊어 본다. 실패는 재시도 표에 남기고 던지지 않는다(탈퇴 응답을 막지 않는다). */
    public void attemptAll(List<Target> targets) {
        for (Target t : targets) {
            try {
                attempt(t);
            } catch (RuntimeException e) {
                log.warn("kakao unlink attempt crashed: {}", e.getClass().getSimpleName());
            }
        }
    }

    private void attempt(Target t) {
        if (inUse(t.kakaoUserId())) {
            drop(t.kakaoUserId());
            return;
        }
        try {
            if (t.token() != null) {
                try {
                    api.unlink(kakaoTokens.accessTokenOf(t.token()));
                } catch (KakaoApi.UnauthorizedException e) {
                    // 토큰이 만료·폐기됐으면 어드민 키로 끊는다.
                    api.unlinkByAdmin(t.kakaoUserId());
                }
            } else {
                api.unlinkByAdmin(t.kakaoUserId());
            }
        } catch (RuntimeException e) {
            if (e instanceof KakaoApi.ConfigurationException) {
                discord.alert("kakao-unlink-config", "탈퇴 회원의 카카오 연결 끊기가 설정 문제로 실패했어요(" + e.getMessage()
                        + "). ML_KAKAO_ADMIN_KEY 를 확인해 주세요. 실패한 건은 매시 20분에 다시 끊어요.");
            }
            failed(t.kakaoUserId(), e);
            return;
        }
        drop(t.kakaoUserId());
    }

    /**
     * 재시도 잡(매시 20분): 7일 지난 행을 지우고, 차례가 된 행을 어드민 키로 끊는다.
     * 카카오가 어드민 키를 거절하면(키 없음·틀림) 남은 행은 건드리지 않고 멈춘 뒤 잡 실패로 올린다(경보).
     */
    public Map<String, Integer> retryDue() {
        Instant now = clock.instant();
        Map<String, Integer> r = new LinkedHashMap<>();
        Integer purged = tx.execute(s -> retries.purgeCreatedBefore(now.minus(KakaoUnlinkRetry.KEEP)));
        List<KakaoUnlinkRetry> due = tx.execute(s -> retries.findDue(now, PageRequest.of(0, BATCH)));
        int unlinked = 0;
        int skipped = 0;
        int failed = 0;
        for (KakaoUnlinkRetry row : due) {
            String id = row.getKakaoUserId();
            if (inUse(id)) {
                drop(id);
                skipped++;
                continue;
            }
            try {
                api.unlinkByAdmin(id);
            } catch (KakaoApi.ConfigurationException e) {
                failed(id, e);
                throw new JobRunner.JobFailedException("카카오가 연결 끊기를 거절했어요(" + e.getMessage()
                        + "). ML_KAKAO_ADMIN_KEY 를 확인해 주세요. 이번에 " + unlinked + "건 끊음, 남은 대상 "
                        + (due.size() - unlinked - skipped) + "건", e);
            } catch (RuntimeException e) {
                failed(id, e);
                failed++;
                continue;
            }
            drop(id);
            unlinked++;
        }
        r.put("unlinked", unlinked);
        r.put("skipped", skipped);
        r.put("failed", failed);
        r.put("expired", purged == null ? 0 : purged);
        return r;
    }

    /**
     * 알림 해제가 커밋된 뒤 talk_message 동의를 거둔다. 연결 끊기는 같은 앱의 카카오 로그인까지 끊으므로 쓰지 않는다.
     * 실패해도 해제는 끝난 것으로 둔다(로컬 토큰은 이미 지웠다). 같은 카카오 계정으로 알림을 받는 다른 회원이 있으면 거두지 않는다.
     */
    public void revokeMessageScope(Detached d) {
        try {
            if (Boolean.TRUE.equals(tx.execute(s -> tokens.existsByKakaoUserId(d.kakaoUserId())))) {
                return;
            }
            api.revokeScopes(kakaoTokens.accessTokenOf(d), List.of(NotificationSettingsService.KAKAO_SCOPE));
        } catch (RuntimeException e) {
            log.warn("kakao revoke scopes failed: {}", e.getClass().getSimpleName());
            if (e instanceof KakaoApi.ConfigurationException) {
                discord.alert("kakao-revoke-config", "카카오 알림 동의 철회가 설정 문제로 실패했어요(" + e.getMessage() + ").");
            }
        }
    }

    /** 이 카카오 계정을 지금 쓰는 회원이 있는가(카카오 로그인 또는 알림 연결). */
    private boolean inUse(String kakaoUserId) {
        return Boolean.TRUE.equals(tx.execute(s -> members.existsByProviderAndProviderUserId(Provider.KAKAO, kakaoUserId)
                || tokens.existsByKakaoUserId(kakaoUserId)));
    }

    private void drop(String kakaoUserId) {
        tx.executeWithoutResult(s -> retries.deleteByKakaoUserId(kakaoUserId));
    }

    private void failed(String kakaoUserId, RuntimeException e) {
        Instant now = clock.instant();
        String reason = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
        Boolean gaveUp = tx.execute(s -> retries.findByKakaoUserId(kakaoUserId).map(row -> {
            boolean last = row.markFailure(reason, now);
            if (last) {
                retries.delete(row);
            } else {
                retries.save(row);
            }
            return last;
        }).orElse(false));
        log.warn("kakao unlink failed ({}), gaveUp={}", reason, gaveUp);
        if (Boolean.TRUE.equals(gaveUp)) {
            discord.alert("kakao-unlink-gave-up", "탈퇴 회원의 카카오 연결 끊기가 " + KakaoUnlinkRetry.MAX_ATTEMPTS
                    + "번 모두 실패해 재시도를 멈췄어요(마지막: " + e.getClass().getSimpleName() + "). 회원번호는 남기지 않았어요.");
        }
    }
}
