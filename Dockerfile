FROM docker.io/library/maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src src
# tests start an embedded PostgreSQL, which refuses to run as root; run them before building the image
RUN mvn -q -B package -Dmaven.test.skip=true

FROM docker.io/library/eclipse-temurin:21-jre
RUN useradd --system --uid 10001 approval
WORKDIR /app
COPY --from=build /src/target/approval-system.jar .
USER 10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "approval-system.jar"]
