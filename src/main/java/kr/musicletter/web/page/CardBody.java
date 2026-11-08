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
import org.springframework.http.ResponseEntity;

/**
 * 카드 캐시 파일을 응답 본문으로 연다. 응답을 쓰기 전에 열어 두므로, 그 뒤 정리 잡·evict 가 파일을 지워도 연 파일은
 * 끝까지 읽힌다(리눅스). 열기 전에 지워졌으면 card 를 한 번 더 불러 다시 그린 파일을 연다.
 * <p>
 * 본문은 InputStreamResource 그 클래스 그대로 둔다. Spring 은 이 클래스에만 Range 처리를 하지 않아, 한 번만 읽을 수 있는
 * 스트림을 여러 구간으로 다시 읽다 500 이 나거나 416 으로 본문을 쓰지 않아 연 파일이 닫히지 않는 일이 없다(늘 통째로 보내고
 * 메시지 변환기가 다 읽은 뒤 닫는다). 길이는 응답 헤더에 직접 넣는다.
 */
final class CardBody {

    private CardBody() {
    }

    static ResponseEntity<Resource> respond(ResponseEntity.BodyBuilder response, Supplier<Path> card) {
        try {
            FileChannel channel;
            try {
                channel = FileChannel.open(card.get(), StandardOpenOption.READ);
            } catch (NoSuchFileException e) {
                channel = FileChannel.open(card.get(), StandardOpenOption.READ);
            }
            return response.contentLength(channel.size()).body(new InputStreamResource(Channels.newInputStream(channel)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
