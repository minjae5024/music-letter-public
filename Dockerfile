# Music Letter 운영 이미지. jar 는 CI(./gradlew build)가 만든 build/libs/musicletter.jar 를 그대로 넣는다(이미지 안에서 다시 빌드하지 않는다).
#   ./gradlew build && docker build -t music-letter:local .
# 실행 구성(네트워크·마운트·env·슬롯 포트)은 deploy/docker/compose.yml 에 있다.
FROM eclipse-temurin:21-jre-noble

# 카드 렌더러가 논리 글꼴(SANS_SERIF)을 쓰므로 fontconfig 와 기본 글꼴이 있어야 한다(헤드리스 Java). 한글·일본어·중국어 글꼴은 jar 안에 있다.
RUN apt-get update \
    && apt-get install -y --no-install-recommends fontconfig fonts-dejavu-core \
    && rm -rf /var/lib/apt/lists/*

# 기본 실행 사용자. 운영에서는 compose 가 호스트 musicletter 의 uid:gid 로 바꿔(로그·자료 디렉터리 권한) 돌린다.
RUN groupadd --system --gid 10001 musicletter \
    && useradd --system --uid 10001 --gid musicletter --no-create-home --shell /usr/sbin/nologin musicletter
USER 10001:10001

WORKDIR /app
COPY build/libs/musicletter.jar /app/musicletter.jar

# 힙·메타스페이스·다이렉트 버퍼 상한은 여기서, 컨테이너 전체 상한은 compose 의 mem_limit 이 정한다(README "JVM 메모리 확인").
ENTRYPOINT ["java", "-Xmx512m", "-XX:MaxMetaspaceSize=256m", "-XX:MaxDirectMemorySize=64m", "-XX:+ExitOnOutOfMemoryError", \
    "-XX:+UseG1GC", "-Duser.timezone=UTC", "-Dfile.encoding=UTF-8", "-jar", "/app/musicletter.jar"]
CMD ["--spring.profiles.active=prod,docker"]
