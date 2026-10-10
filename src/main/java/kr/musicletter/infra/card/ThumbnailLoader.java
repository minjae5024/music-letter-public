package kr.musicletter.infra.card;

import java.awt.image.BufferedImage;

/** 카드에 넣을 유튜브 썸네일. API가 준 주소만 받는다. 실패하면 null(카드는 썸네일 없이 그린다). */
public interface ThumbnailLoader {

    BufferedImage load(String url);
}
