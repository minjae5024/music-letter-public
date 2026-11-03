package kr.musicletter.web.page;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.function.Supplier;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;

/**
 * 카드 캐시 파일을 응답 본문으로 연다. 응답을 쓰기 전에 열어 두므로, 그 뒤 정리 잡·evict 가 파일을 지워도 연 파일은
 * 끝까지 읽힌다(리눅스). 열기 전에 지워졌으면 card 를 한 번 더 불러 다시 그린 파일을 연다.
 */
final class CardBody {

    private CardBody() {
    }

    static Resource open(Supplier<Path> card) {
        try {
            try {
                return open(card.get());
            } catch (NoSuchFileException e) {
                return open(card.get());
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Resource open(Path file) throws IOException {
        FileChannel channel = FileChannel.open(file, StandardOpenOption.READ);
        long size = channel.size();
        return new InputStreamResource(Channels.newInputStream(channel)) {
            @Override
            public long contentLength() {
                return size;
            }
        };
    }
}
