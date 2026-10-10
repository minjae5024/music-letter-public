package kr.musicletter.infra.youtube;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 유튜브 링크에서 영상 ID(11자)를 꺼낸다.
 * 허용: youtu.be/{id}, youtube.com/watch?v={id}, music.youtube.com/watch?v={id}, /shorts/{id}, /embed/{id}, /live/{id}.
 */
public final class YoutubeUrlParser {

    private static final Pattern ID = Pattern.compile("^[A-Za-z0-9_-]{11}$");
    private static final Set<String> HOSTS = Set.of(
            "youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com", "www.youtube-nocookie.com",
            "youtube-nocookie.com");

    private YoutubeUrlParser() {
    }

    public static boolean isVideoId(String s) {
        return s != null && ID.matcher(s).matches();
    }

    public static Optional<String> parse(String input) {
        if (input == null) {
            return Optional.empty();
        }
        String s = input.strip();
        if (s.isEmpty() || s.length() > 500) {
            return Optional.empty();
        }
        if (!s.contains("://")) {
            s = "https://" + s;
        }
        URI uri;
        try {
            uri = new URI(s);
        } catch (URISyntaxException e) {
            return Optional.empty();
        }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        String path = uri.getPath() == null ? "" : uri.getPath();
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("https") && !scheme.equals("http")) {
            return Optional.empty();
        }
        if (host.equals("youtu.be")) {
            return firstSegment(path);
        }
        if (!HOSTS.contains(host)) {
            return Optional.empty();
        }
        if (path.equals("/watch")) {
            return queryParam(uri.getRawQuery(), "v").filter(YoutubeUrlParser::isVideoId);
        }
        for (String prefix : new String[] {"/shorts/", "/embed/", "/live/", "/v/"}) {
            if (path.startsWith(prefix)) {
                return firstSegment(path.substring(prefix.length() - 1));
            }
        }
        return Optional.empty();
    }

    private static Optional<String> firstSegment(String path) {
        String p = path.startsWith("/") ? path.substring(1) : path;
        int slash = p.indexOf('/');
        String id = slash >= 0 ? p.substring(0, slash) : p;
        return isVideoId(id) ? Optional.of(id) : Optional.empty();
    }

    private static Optional<String> queryParam(String rawQuery, String name) {
        if (rawQuery == null) {
            return Optional.empty();
        }
        for (String pair : rawQuery.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && pair.substring(0, eq).equals(name)) {
                return Optional.of(pair.substring(eq + 1));
            }
        }
        return Optional.empty();
    }
}
