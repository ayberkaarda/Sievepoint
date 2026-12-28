# One file for all programs: docker build --build-arg PROGRAM=engine|generator|server
FROM eclipse-temurin:25-jdk AS build
ARG PROGRAM
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts gradle.properties *.lockfile ./
COPY gradle gradle
COPY domain domain
COPY engine engine
COPY generator generator
COPY schemas schemas
COPY server server
RUN --mount=type=cache,target=/root/.gradle,sharing=locked ./gradlew --no-daemon --console=plain :$PROGRAM:bootJar \
    && java -Djarmode=tools -jar $PROGRAM/build/libs/$PROGRAM-*.jar extract --layers --launcher --destination /layers

# Not Alpine: RocksDB, which holds the state of the engine, is slower and less tested there.
FROM eclipse-temurin:25-jre
RUN useradd --system --uid 10001 sievepoint && install -d -o 10001 /state
WORKDIR /app
COPY --from=build /layers/dependencies/ ./
COPY --from=build /layers/spring-boot-loader/ ./
COPY --from=build /layers/snapshot-dependencies/ ./
COPY --from=build /layers/application/ ./
USER 10001
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=60", "--enable-native-access=ALL-UNNAMED", "--sun-misc-unsafe-memory-access=allow", "org.springframework.boot.loader.launch.JarLauncher"]
