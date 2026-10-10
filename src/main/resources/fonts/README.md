# 카드 글꼴

서버가 공유 카드(PNG)를 그릴 때만 쓴다. 모두 SIL Open Font License 1.1.

| 파일 | 출처 | 비고 |
|---|---|---|
| Pretendard-{Regular,SemiBold,Bold}.otf | github.com/orioncactus/pretendard v1.3.9 | 기본 글꼴(한글·라틴). 원본 그대로 |
| PretendardJP-{Regular,SemiBold,Bold}.otf | 같은 저장소 `packages/pretendard-jp` v1.3.9 | 일본어(가나·JIS 한자). 원본 그대로(예약 글꼴 이름 Pretendard 가 있어 고치지 않는다) |
| NotoSansSC-{Regular,Bold}.otf | github.com/notofonts/noto-cjk `Sans/SubsetOTF/SC` | 중국어 한자. 크기를 줄이려고 GB2312·Big5 1수준·Pretendard JP 한자(약 1만 자)와 CJK 문장부호·전각 글자만 남겼다(fontTools subset). 예약 글꼴 이름이 없다 |

라이선스 전문: `Pretendard-LICENSE.txt`(Pretendard·Pretendard JP), `NotoSansSC-LICENSE.txt`.
Pretendard 에 없는 글자는 `CardFonts`가 고른다. 가나가 섞인 글이면 Pretendard JP, 아니면 Noto Sans SC 를 먼저 쓴다.
