# syntax=docker/dockerfile:1.6

FROM --platform=$BUILDPLATFORM eclipse-temurin:21-jdk@sha256:928e6025be4491872ec701d072bf7a0699a91555b7a346b02b54f3729d832bea AS builder
WORKDIR /build
COPY gradlew build.gradle settings.gradle /build/
COPY gradle /build/gradle
RUN chmod +x /build/gradlew
COPY src /build/src
RUN --mount=type=cache,target=/root/.gradle /build/gradlew bootJar -x test --no-daemon
RUN mkdir -p /build/extracted && cp build/libs/*.jar application.jar && java -Djarmode=tools -jar application.jar extract --layers --destination /build/extracted

FROM eclipse-temurin:21-jre@sha256:efbdac94c75eb3fb454923e1e312e3b4756a737bc2fc195b5d4d49f288c498b3 AS prod
WORKDIR /application
ENV TZ=Asia/Seoul
COPY --from=builder /build/extracted/dependencies/ ./
COPY --from=builder /build/extracted/spring-boot-loader/ ./
COPY --from=builder /build/extracted/snapshot-dependencies/ ./
COPY --from=builder /build/extracted/application/ ./
USER 10001:10001
ENTRYPOINT ["java", "-jar", "application.jar"]
