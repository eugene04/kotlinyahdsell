# Build from the repository root:  docker build -f server/Dockerfile .
FROM eclipse-temurin:17-jdk AS build
WORKDIR /src
COPY shared shared
COPY server server
WORKDIR /src/server
RUN chmod +x gradlew && ./gradlew --no-daemon installDist -x test

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /src/server/build/install/yahdsell-server /app
# Free hosting gives about 512 MB of memory; keep Java well inside it.
ENV JAVA_OPTS="-XX:MaxRAMPercentage=70 -XX:+UseSerialGC -Xss512k"
ENV PORT=8080
EXPOSE 8080
CMD ["/app/bin/yahdsell-server"]
