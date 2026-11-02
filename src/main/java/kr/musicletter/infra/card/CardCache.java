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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * 카드 PNG 디스크 캐시: {dir}/{kind}/{id}-{version}-r{레이아웃 판}.png.
 * 레이아웃 판(CardRenderer.LAYOUT)을 올리면 배포 뒤 첫 요청에서 새로 그린다.
 * 같은 ID의 옛 버전은 새 버전을 쓸 때 지운다. 30일 넘은 파일과 용량 초과분은 정리 잡이 지운다(유튜브 30일 규칙).
 * 편지·박스를 지우면 evict 로 그 ID의 파일을 바로 지운다(메시지·별명이 그려진 이미지를 30일 동안 남기지 않게).
 * <p>
 * 메모리: 카드는 파일 경로로 돌려주고 응답이 디스크에서 흘려 보낸다(스토리 카드 한 장이 수 MB 라 요청마다 힙에 올리면
 * 동시 요청 몇백 개로 힙이 찬다). 썸네일 받기(prepare)는 슬롯 밖에서, 디코딩과 그리기(draw)는 렌더 슬롯(4개) 안에서 한다.
 * 받은 JPEG 바이트는 작고 힙을 키우는 것은 디코딩한 이미지와 그림판이라 슬롯은 그쪽만 묶고, 느린 i.ytimg.com 이 슬롯을
 * 붙잡지 않게 한다. 같은 카드를 동시에 부르면 한 요청만 받고 그리며 나머지는 그 결과를 기다린다.
 * 슬롯이나 결과를 기다리다 시간이 지나면 BusyException(화면에는 503)을 던진다.
 */
public class CardCache {

    static final int RENDER_SLOTS = 4;
    /** 렌더 슬롯을 기다리는 시간. 넘으면 그리지 않고 Busy. */
    private static final Duration SLOT_WAIT = Duration.ofSeconds(10);
    /** 같은 카드를 그리는 요청을 기다리는 시간(썸네일 최대 4장 받기 20초 + 슬롯 대기 + 그리기). */
    private static final Duration FOLLOWER_WAIT = Duration.ofSeconds(35);

    /** 렌더 슬롯이 모자라 지금은 그리지 못한다. */
    public static class BusyException extends RuntimeException {

        BusyException() {
            super("card render busy");
        }
    }

    private final Path dir;
    private final long maxBytes;
    private final Semaphore renderSlots = new Semaphore(RENDER_SLOTS);
    private final ConcurrentHashMap<Path, CompletableFuture<Path>> inFlight = new ConcurrentHashMap<>();
    private final Duration slotWait;
    private final Duration followerWait;

    public CardCache(Path dir, long maxBytes) {
        this(dir, maxBytes, SLOT_WAIT, FOLLOWER_WAIT);
    }

    CardCache(Path dir, long maxBytes, Duration slotWait, Duration followerWait) {
        this.dir = dir;
        this.maxBytes = maxBytes;
        this.slotWait = slotWait;
        this.followerWait = followerWait;
    }

    /** 준비할 것이 없는 카드(사이트 카드 등). renderer 는 렌더 슬롯 안에서 돈다. */
    public Path getOrRender(String kind, String id, String version, Supplier<BufferedImage> renderer) {
        return getOrRender(kind, id, version, () -> null, ignored -> renderer.get());
    }

    /**
     * 그려 둔 카드 파일. 없으면 prepare 로 재료(썸네일 바이트 등)를 슬롯 밖에서 받고, draw 로 렌더 슬롯 안에서 디코딩·그려
     * 저장한다. 캐시에 있으면 prepare 도 부르지 않는다.
     * 돌려준 파일은 그사이 evict·정리로 지워질 수 있다(응답이 파일을 열기 전이면 그 요청만 실패한다).
     */
    public <T> Path getOrRender(String kind, String id, String version, Supplier<T> prepare,
                                Function<T, BufferedImage> draw) {
        Path file = file(kind, id, version);
        if (Files.exists(file)) {
            return file;
        }
        CompletableFuture<Path> mine = new CompletableFuture<>();
        CompletableFuture<Path> running = inFlight.putIfAbsent(file, mine);
        if (running != null) {
            return await(running);
        }
        try {
            // 앞서 그리던 요청이 방금 끝났으면 다시 받지 않는다.
            if (!Files.exists(file)) {
                T input = prepare.get();
                render(kind, id, file, () -> draw.apply(input));
            }
            mine.complete(file);
            return file;
        } catch (RuntimeException e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            inFlight.remove(file, mine);
        }
    }

    private Path render(String kind, String id, Path file, Supplier<BufferedImage> renderer) {
        try {
            if (!renderSlots.tryAcquire(slotWait.toMillis(), TimeUnit.MILLISECONDS)) {
                throw new BusyException();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusyException();
        }
        try {
            if (Files.exists(file)) {
                return file;
            }
            byte[] png = CardRenderer.png(renderer.get());
            Path kindDir = dir.resolve(safe(kind));
            Files.createDirectories(kindDir);
            deleteOtherVersions(kindDir, safe(id) + "-", file);
            Path tmp = Files.createTempFile(kindDir, "render-", ".tmp");
            Files.write(tmp, png);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            return file;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            renderSlots.release();
        }
    }

    private Path await(CompletableFuture<Path> running) {
        try {
            return running.get(followerWait.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusyException();
        } catch (TimeoutException e) {
            throw new BusyException();
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException r) {
                throw r;
            }
            throw new IllegalStateException(e.getCause());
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
