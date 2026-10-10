package kr.musicletter.infra.card;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * 카드 PNG 디스크 캐시: {dir}/{kind}/{id}-{version}-r{레이아웃 판}.png.
 * 레이아웃 판(CardRenderer.LAYOUT)을 올리면 배포 뒤 첫 요청에서 새로 그린다.
 * 같은 ID의 옛 버전은 새 버전을 쓸 때 지운다. 30일 넘은 파일과 용량 초과분은 정리 잡이 지운다(유튜브 30일 규칙).
 * 편지·박스를 지우면 evict 로 그 ID의 파일을 바로 지운다(메시지·별명이 그려진 이미지를 30일 동안 남기지 않게).
 * 썸네일은 렌더 슬롯을 잡기 전에 받도록 find(캐시 확인)와 getOrRender(그리기)를 나눠 쓴다.
 */
public class CardCache {

    private final Path dir;
    private final long maxBytes;
    private final Semaphore renderSlots = new Semaphore(4);

    public CardCache(Path dir, long maxBytes) {
        this.dir = dir;
        this.maxBytes = maxBytes;
    }

    /** 이미 그려 둔 카드가 있으면 그 바이트, 없으면 null. */
    public byte[] find(String kind, String id, String version) {
        Path file = file(kind, id, version);
        try {
            return Files.exists(file) ? Files.readAllBytes(file) : null;
        } catch (IOException e) {
            return null;
        }
    }

    /** 같은 슬롯 안에서 다시 확인하고, 없으면 그린다. renderer 는 받아 둔 썸네일로 그리기만 한다. */
    public byte[] getOrRender(String kind, String id, String version, Supplier<BufferedImage> renderer) {
        Path kindDir = dir.resolve(safe(kind));
        Path file = file(kind, id, version);
        try {
            if (Files.exists(file)) {
                return Files.readAllBytes(file);
            }
            renderSlots.acquireUninterruptibly();
            try {
                if (Files.exists(file)) {
                    return Files.readAllBytes(file);
                }
                byte[] png = CardRenderer.png(renderer.get());
                Files.createDirectories(kindDir);
                deleteOtherVersions(kindDir, safe(id) + "-", file);
                Path tmp = Files.createTempFile(kindDir, "render-", ".tmp");
                Files.write(tmp, png);
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                return png;
            } finally {
                renderSlots.release();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 그 ID의 카드 파일을 모든 버전·레이아웃 판에 걸쳐 지운다. 지운 개수. */
    public int evict(String kind, String id) {
        return evict(kind, List.of(id));
    }

    /**
     * 여러 ID의 카드 파일을 한 번에 지운다. 디렉터리는 한 번만 훑는다(탈퇴·박스 삭제처럼 편지가 많아도
     * 편지 수 × 파일 수만큼 훑지 않게). 파일 이름은 {id}-{version}-r{판}.png 이고 ID 에는 '-' 가 없다.
     */
    public int evict(String kind, Collection<String> ids) {
        Path kindDir = dir.resolve(safe(kind));
        if (ids.isEmpty() || !Files.isDirectory(kindDir)) {
            return 0;
        }
        Set<String> wanted = new HashSet<>();
        for (String id : ids) {
            wanted.add(safe(id));
        }
        int deleted = 0;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(kindDir, "*.png")) {
            for (Path f : files) {
                String name = f.getFileName().toString();
                int dash = name.indexOf('-');
                if (dash > 0 && wanted.contains(name.substring(0, dash)) && Files.deleteIfExists(f)) {
                    deleted++;
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return deleted;
    }

    private Path file(String kind, String id, String version) {
        return dir.resolve(safe(kind)).resolve(safe(id) + "-" + safe(version) + "-r" + CardRenderer.LAYOUT + ".png");
    }

    private static void deleteOtherVersions(Path kindDir, String prefix, Path keep) throws IOException {
        try (DirectoryStream<Path> files = Files.newDirectoryStream(kindDir, prefix + "*.png")) {
            for (Path f : files) {
                if (!f.equals(keep)) {
                    Files.deleteIfExists(f);
                }
            }
        }
    }

    /** 오래된 카드와 용량 초과분을 지우고 지운 개수를 돌려준다. */
    public int cleanup(Instant now, Duration maxAge) {
        if (!Files.isDirectory(dir)) {
            return 0;
        }
        int deleted = 0;
        List<Path> files = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.filter(Files::isRegularFile).forEach(files::add);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Instant cutoff = now.minus(maxAge);
        long total = 0;
        List<Path> alive = new ArrayList<>();
        for (Path f : files) {
            try {
                FileTime mtime = Files.getLastModifiedTime(f);
                if (mtime.toInstant().isBefore(cutoff) || f.toString().endsWith(".tmp")) {
                    Files.deleteIfExists(f);
                    deleted++;
                } else {
                    alive.add(f);
                    total += Files.size(f);
                }
            } catch (IOException ignored) {
                // 다음 정리 때 다시 본다.
            }
        }
        if (total > maxBytes) {
            alive.sort(Comparator.comparing(CardCache::mtime));
            for (Path f : alive) {
                if (total <= maxBytes) {
                    break;
                }
                try {
                    long size = Files.size(f);
                    Files.deleteIfExists(f);
                    total -= size;
                    deleted++;
                } catch (IOException ignored) {
                    // 무시
                }
            }
        }
        return deleted;
    }

    public long totalBytes() {
        if (!Files.isDirectory(dir)) {
            return 0;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            return walk.filter(Files::isRegularFile).mapToLong(f -> {
                try {
                    return Files.size(f);
                } catch (IOException e) {
                    return 0;
                }
            }).sum();
        } catch (IOException e) {
            return 0;
        }
    }

    private static Instant mtime(Path f) {
        try {
            return Files.getLastModifiedTime(f).toInstant();
        } catch (IOException e) {
            return Instant.EPOCH;
        }
    }

    private static String safe(String s) {
        return s.replaceAll("[^A-Za-z0-9_-]", "_");
    }
}
