FROM clojure:temurin-21-tools-deps AS build
WORKDIR /build
COPY deps.edn build.clj ./
RUN clojure -P -T:build
COPY src src
COPY resources resources
COPY test test
RUN clojure -M:test && clojure -T:build uber

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /build/target/postvak.jar app.jar
ENTRYPOINT ["java", "-jar", "app.jar"]
