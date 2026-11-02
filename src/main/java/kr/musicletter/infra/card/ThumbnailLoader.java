package kr.musicletter.infra.card;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import javax.imageio.ImageIO;

/**
 * 카드에 넣을 유튜브 썸네일. API가 준 주소만 받는다. 실패하면 null(카드는 썸네일 없이 그린다).
 * 받기(fetch)와 디코딩(decode)을 나눠, 기다림이 긴 받기는 렌더 슬롯 밖에서, 힙을 크게 쓰는 디코딩은 슬롯 안에서 한다(CardCache).
 */
public interface ThumbnailLoader {

    /** 이미지 파일 바이트(JPEG 등). 실패하면 null. */
    byte[] fetch(String url);

    /** 받은 바이트를 그림으로. null 이거나 읽지 못하면 null. */
    default BufferedImage decode(byte[] bytes) {
        if (bytes == null) {
            return null;
        }
        try {
            return ImageIO.read(new ByteArrayInputStream(bytes));
        } catch (IOException e) {
            return null;
        }
    }
}
