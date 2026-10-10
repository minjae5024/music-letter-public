package kr.musicletter.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import kr.musicletter.infra.discord.HttpDiscordTransport;
import kr.musicletter.infra.kakao.HttpKakaoApi;
import kr.musicletter.infra.kakao.KakaoApi;
import kr.musicletter.infra.youtube.HttpYoutubeApi;
import kr.musicletter.infra.youtube.OembedClient;
import kr.musicletter.infra.youtube.VideoInfo;
import kr.musicletter.infra.youtube.YoutubeApi;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.RequestMatcher;
import org.springframework.web.client.RestClient;

/**
 * 실제 외부 API 어댑터(키를 넣은 뒤에만 쓰이는 코드)를 가짜 HTTP 서버로 확인한다.
 * 응답 모양은 각 API 문서의 예시를 따랐다.
 */
class HttpAdaptersTest {

    private static RequestMatcher decodedQueryContains(String expected) {
        return request -> assertThat(URLDecoder.decode(request.getURI().getRawQuery(), StandardCharsets.UTF_8))
                .contains(expected);
    }

    @Nested
    class YouTube {

        private final RestClient.Builder builder = RestClient.builder().baseUrl("https://www.googleapis.com/youtube/v3");
        private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        private final HttpYoutubeApi api = new HttpYoutubeApi(builder.build(), "test-key");

        @Test
        void 검색은_영상만_골라_제목의_HTML_엔티티를_푼다() {
            server.expect(requestTo(Matchers.startsWith("https://www.googleapis.com/youtube/v3/search?")))
                    .andExpect(method(HttpMethod.GET))
                    .andExpect(decodedQueryContains("q=아이유 밤편지"))
                    .andExpect(decodedQueryContains("type=video"))
                    .andExpect(decodedQueryContains("videoEmbeddable=true"))
                    .andExpect(decodedQueryContains("key=test-key"))
                    .andRespond(withSuccess("""
                            {"items":[
                              {"id":{"kind":"youtube#video","videoId":"abcdefghijk"},
                               "snippet":{"title":"Rock &amp; Roll &#39;Live&#39;","channelTitle":"Band &amp; Co",
                                 "liveBroadcastContent":"none",
                                 "thumbnails":{"default":{"url":"d"},"medium":{"url":"https://i.ytimg.com/vi/abcdefghijk/mqdefault.jpg"}}}},
                              {"id":{"kind":"youtube#video","videoId":"liveliveliv"},
                               "snippet":{"title":"Live now","channelTitle":"C","liveBroadcastContent":"live","thumbnails":{}}},
                              {"id":{"kind":"youtube#channel","channelId":"UC123"},"snippet":{"title":"channel"}}
                            ]}""", MediaType.APPLICATION_JSON));

            List<VideoInfo> result = api.search("아이유 밤편지", 10);

            server.verify();
            assertThat(result).hasSize(2);
            assertThat(result.get(0).title()).isEqualTo("Rock & Roll 'Live'");
            assertThat(result.get(0).channel()).isEqualTo("Band & Co");
            assertThat(result.get(0).thumbnailUrl()).isEqualTo("https://i.ytimg.com/vi/abcdefghijk/mqdefault.jpg");
            assertThat(result.get(0).live()).isFalse();
            assertThat(result.get(1).live()).isTrue();
            assertThat(result.get(1).thumbnailUrl()).isNull();
        }

        @Test
        void 영상_상세에서_길이_임베드_연령_제한을_읽는다() {
            server.expect(requestTo(Matchers.startsWith("https://www.googleapis.com/youtube/v3/videos?")))
                    .andExpect(decodedQueryContains("id=abcdefghijk,agerestrict,notembeddab,privatevide"))
                    .andExpect(decodedQueryContains("part=snippet,contentDetails,status"))
                    .andRespond(withSuccess("""
                            {"items":[
                              {"id":"abcdefghijk","snippet":{"title":"T &amp; T","channelTitle":"C","liveBroadcastContent":"none",
                                "thumbnails":{"high":{"url":"h"},"maxres":{"url":"https://i.ytimg.com/vi/abcdefghijk/maxresdefault.jpg"}}},
                               "contentDetails":{"duration":"PT3M33S"},"status":{"embeddable":true,"privacyStatus":"public"}},
                              {"id":"agerestrict","snippet":{"title":"A","channelTitle":"C","liveBroadcastContent":"none","thumbnails":{}},
                               "contentDetails":{"duration":"PT1H2M3S","contentRating":{"ytRating":"ytAgeRestricted"}},
                               "status":{"embeddable":true,"privacyStatus":"public"}},
                              {"id":"notembeddab","snippet":{"title":"N","channelTitle":"C","liveBroadcastContent":"none","thumbnails":{}},
                               "contentDetails":{"duration":"P0D"},"status":{"embeddable":false,"privacyStatus":"public"}},
                              {"id":"privatevide","snippet":{"title":"P","channelTitle":"C","liveBroadcastContent":"upcoming","thumbnails":{}},
                               "contentDetails":{"duration":"PT0S"},"status":{"embeddable":true,"privacyStatus":"private"}}
                            ]}""", MediaType.APPLICATION_JSON));

            List<VideoInfo> v = api.videos(List.of("abcdefghijk", "agerestrict", "notembeddab", "privatevide"));

            assertThat(v).extracting(VideoInfo::durationSeconds).containsExactly(213, 3723, 0, 0);
            assertThat(v.get(0).title()).isEqualTo("T &amp; T");
            assertThat(v.get(0).rejectionCode()).isNull();
            // 카드용 큰 썸네일은 API가 maxres 를 줄 때만 저장한다(주소를 조립하지 않는다).
            assertThat(v.get(0).thumbnailLargeUrl()).isEqualTo("https://i.ytimg.com/vi/abcdefghijk/maxresdefault.jpg");
            assertThat(v.get(1).thumbnailLargeUrl()).isNull();
            assertThat(v.get(1).rejectionCode()).isEqualTo(VideoInfo.REJECT_AGE_RESTRICTED);
            assertThat(v.get(2).rejectionCode()).isEqualTo(VideoInfo.REJECT_NOT_EMBEDDABLE);
            assertThat(v.get(3).rejectionCode()).isEqualTo(VideoInfo.REJECT_NOT_EMBEDDABLE);
            assertThat(v.get(3).live()).isTrue();
            assertThat(api.videos(List.of())).isEmpty();
        }

        @Test
        void 쿼터_초과와_서버_오류를_구분한다() {
            server.expect(requestTo(Matchers.startsWith("https://www.googleapis.com/youtube/v3/search?")))
                    .andRespond(withStatus(HttpStatus.FORBIDDEN).contentType(MediaType.APPLICATION_JSON)
                            .body("{\"error\":{\"code\":403,\"errors\":[{\"reason\":\"quotaExceeded\"}]}}"));
            server.expect(requestTo(Matchers.startsWith("https://www.googleapis.com/youtube/v3/search?")))
                    .andRespond(withStatus(HttpStatus.FORBIDDEN).body("{\"error\":{\"errors\":[{\"reason\":\"forbidden\"}]}}"));
            server.expect(requestTo(Matchers.startsWith("https://www.googleapis.com/youtube/v3/videos?")))
                    .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

            assertThatThrownBy(() -> api.search("노래", 10)).isInstanceOf(YoutubeApi.QuotaExceededException.class);
            assertThatThrownBy(() -> api.search("노래", 10)).isInstanceOf(YoutubeApi.UpstreamException.class);
            assertThatThrownBy(() -> api.videos(List.of("abcdefghijk")))
                    .isInstanceOf(YoutubeApi.UpstreamException.class)
                    .hasMessageNotContaining("test-key");
        }
    }

    @Nested
    class OEmbed {

        private final RestClient.Builder builder = RestClient.builder().baseUrl("https://www.youtube.com/oembed");
        private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        private final OembedClient client = new OembedClient(builder.build());

        @Test
        void 응답_코드로_임베드_가능_여부와_존재를_판단한다() {
            server.expect(requestTo(Matchers.startsWith("https://www.youtube.com/oembed?")))
                    .andExpect(decodedQueryContains("url=https://www.youtube.com/watch?v=abcdefghijk"))
                    .andRespond(withSuccess("{\"title\":\"제목\",\"author_name\":\"가수\",\"thumbnail_url\":\"https://i.ytimg.com/vi/abcdefghijk/hqdefault.jpg\"}",
                            MediaType.APPLICATION_JSON));
            server.expect(requestTo(Matchers.startsWith("https://www.youtube.com/oembed?")))
                    .andRespond(withStatus(HttpStatus.UNAUTHORIZED));
            server.expect(requestTo(Matchers.startsWith("https://www.youtube.com/oembed?")))
                    .andRespond(withStatus(HttpStatus.NOT_FOUND));
            server.expect(requestTo(Matchers.startsWith("https://www.youtube.com/oembed?")))
                    .andRespond(withStatus(HttpStatus.BAD_GATEWAY));

            VideoInfo ok = client.fetch("abcdefghijk").orElseThrow();
            assertThat(ok.title()).isEqualTo("제목");
            assertThat(ok.channel()).isEqualTo("가수");
            assertThat(ok.embeddable()).isTrue();
            assertThat(client.fetch("blockedvide").orElseThrow().rejectionCode()).isEqualTo(VideoInfo.REJECT_NOT_EMBEDDABLE);
            assertThat(client.fetch("missingvide")).isEmpty();
            assertThatThrownBy(() -> client.fetch("brokenvideo")).isInstanceOf(YoutubeApi.UpstreamException.class);
        }
    }

    @Nested
    class Kakao {

        private final RestClient.Builder authBuilder = RestClient.builder().baseUrl("https://kauth.kakao.com");
        private final RestClient.Builder apiBuilder = RestClient.builder().baseUrl("https://kapi.kakao.com");
        private final MockRestServiceServer auth = MockRestServiceServer.bindTo(authBuilder).build();
        private final MockRestServiceServer kapi = MockRestServiceServer.bindTo(apiBuilder).build();
        private final HttpKakaoApi api = new HttpKakaoApi(authBuilder.build(), apiBuilder.build(),
                "https://kauth.kakao.com", "client-id", "client-secret");

        @Test
        void 인가_주소에_필요한_값을_넣는다() {
            String url = api.authorizeUrl("https://ml.example.com/me/settings/kakao/callback", "state-1", "talk_message");

            assertThat(url).startsWith("https://kauth.kakao.com/oauth/authorize?")
                    .contains("client_id=client-id", "response_type=code", "scope=talk_message", "state=state-1")
                    .contains("redirect_uri=https://ml.example.com/me/settings/kakao/callback");
        }

        @Test
        void 코드를_토큰으로_바꾸고_갱신한다() {
            auth.expect(requestTo("https://kauth.kakao.com/oauth/token"))
                    .andExpect(method(HttpMethod.POST))
                    .andExpect(content().formDataContains(java.util.Map.of("grant_type", "authorization_code",
                            "code", "the-code", "client_id", "client-id", "client_secret", "client-secret")))
                    .andRespond(withSuccess("""
                            {"access_token":"acc","token_type":"bearer","refresh_token":"ref","expires_in":21599,
                             "scope":"talk_message","refresh_token_expires_in":5183999}""", MediaType.APPLICATION_JSON));
            auth.expect(requestTo("https://kauth.kakao.com/oauth/token"))
                    .andExpect(content().formDataContains(java.util.Map.of("grant_type", "refresh_token",
                            "refresh_token", "ref")))
                    .andRespond(withSuccess("{\"access_token\":\"acc2\",\"token_type\":\"bearer\",\"expires_in\":21599}",
                            MediaType.APPLICATION_JSON));
            auth.expect(requestTo("https://kauth.kakao.com/oauth/token"))
                    .andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
                            .body("{\"error\":\"invalid_grant\",\"error_description\":\"expired\"}"));

            KakaoApi.TokenResponse first = api.exchangeCode("the-code", "https://ml.example.com/cb");
            assertThat(first.accessToken()).isEqualTo("acc");
            assertThat(first.refreshToken()).isEqualTo("ref");
            assertThat(first.refreshTokenExpiresInSeconds()).isEqualTo(5183999L);
            assertThat(first.scope()).isEqualTo("talk_message");

            KakaoApi.TokenResponse refreshed = api.refresh("ref");
            assertThat(refreshed.accessToken()).isEqualTo("acc2");
            assertThat(refreshed.refreshToken()).isNull();

            assertThatThrownBy(() -> api.refresh("ref")).isInstanceOf(KakaoApi.UnauthorizedException.class);
            auth.verify();
        }

        @Test
        void 앱_키가_틀리면_회원_토큰_실패가_아니라_설정_문제로_올린다() {
            auth.expect(requestTo("https://kauth.kakao.com/oauth/token"))
                    .andRespond(withStatus(HttpStatus.UNAUTHORIZED).contentType(MediaType.APPLICATION_JSON)
                            .body("{\"error\":\"invalid_client\",\"error_description\":\"Bad client credentials\","
                                    + "\"error_code\":\"KOE010\"}"));

            assertThatThrownBy(() -> api.refresh("ref")).isInstanceOf(KakaoApi.ConfigurationException.class)
                    .hasMessageContaining("KOE010");
            auth.verify();
        }

        @Test
        void 나에게_보내기는_텍스트_템플릿으로_보내고_실패를_구분한다() {
            kapi.expect(requestTo("https://kapi.kakao.com/v2/user/me"))
                    .andExpect(header("Authorization", "Bearer acc"))
                    .andRespond(withSuccess("{\"id\":1234567890,\"connected_at\":\"2026-10-05T00:00:00Z\"}",
                            MediaType.APPLICATION_JSON));
            kapi.expect(requestTo("https://kapi.kakao.com/v2/api/talk/memo/default/send"))
                    .andExpect(method(HttpMethod.POST))
                    .andExpect(header("Authorization", "Bearer acc"))
                    .andExpect(request -> {
                        String form = ((org.springframework.mock.http.client.MockClientHttpRequest) request).getBodyAsString();
                        String decoded = URLDecoder.decode(form, StandardCharsets.UTF_8);
                        assertThat(decoded).startsWith("template_object=")
                                .contains("\"object_type\":\"text\"")
                                .contains("\"web_url\":\"https://ml.example.com/me/boxes/1\"")
                                .contains("\"button_title\":\"편지 보기\"")
                                .contains("…");
                    })
                    .andRespond(withSuccess("{\"result_code\":0}", MediaType.APPLICATION_JSON));
            kapi.expect(requestTo("https://kapi.kakao.com/v2/api/talk/memo/default/send"))
                    .andRespond(withStatus(HttpStatus.UNAUTHORIZED).body("{\"code\":-401}"));
            kapi.expect(requestTo("https://kapi.kakao.com/v2/api/talk/memo/default/send"))
                    .andRespond(withStatus(HttpStatus.FORBIDDEN).body("{\"code\":-402,\"msg\":\"insufficient scopes\"}"));

            assertThat(api.fetchUserId("acc")).isEqualTo("1234567890");
            api.sendToMe("acc", "새 편지가 도착했어요 ".repeat(20), "https://ml.example.com/me/boxes/1", "편지 보기");
            assertThatThrownBy(() -> api.sendToMe("acc", "hi", "https://x", "b"))
                    .isInstanceOf(KakaoApi.UnauthorizedException.class);
            // 403(권한·동의 항목)은 앱 설정 문제로 보고, 앱 거절과 회원 동의 철회(-402)를 가를 수 있게 코드를 싣는다.
            assertThatThrownBy(() -> api.sendToMe("acc", "hi", "https://x", "b"))
                    .isInstanceOf(KakaoApi.ConfigurationException.class).hasMessageContaining("(-402)");
            kapi.verify();
        }
    }

    @Nested
    class Discord {

        @Test
        void 웹훅은_멘션을_막고_긴_글을_자른다() {
            RestClient.Builder builder = RestClient.builder();
            MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
            server.expect(requestTo("https://discord.example/api/webhooks/1/abc"))
                    .andExpect(method(HttpMethod.POST))
                    .andExpect(request -> {
                        String body = ((org.springframework.mock.http.client.MockClientHttpRequest) request).getBodyAsString();
                        assertThat(body).contains("\"allowed_mentions\":{\"parse\":[]}");
                        assertThat(body.length()).isLessThan(2100);
                    })
                    .andRespond(withStatus(HttpStatus.NO_CONTENT));

            new HttpDiscordTransport(builder.build(), "https://discord.example/api/webhooks/1/abc")
                    .post("@everyone " + "가".repeat(3000));

            server.verify();
        }
    }
}
