# syntax=docker/dockerfile:1
FROM eclipse-temurin:25-jdk AS deps
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
# Dependencies live in the image layer, so the test and build stages reuse them.
RUN ./mvnw -B -q -Dmaven.repo.local=/m2 dependency:go-offline

# docker compose --profile test run --build --rm test
FROM deps AS test
COPY src src
CMD ["./mvnw", "-B", "-Dmaven.repo.local=/m2", "test"]

FROM deps AS build
COPY src src
RUN ./mvnw -B -q -Dmaven.repo.local=/m2 -DskipTests package && cp target/shelflife-*.jar /app.jar

FROM eclipse-temurin:25-jre AS app
RUN useradd --uid 10001 --no-create-home app
COPY --from=build /app.jar /app/app.jar
USER 10001
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-Djava.io.tmpdir=/tmp", "-jar", "/app/app.jar"]
