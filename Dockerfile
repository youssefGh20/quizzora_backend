FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
COPY src src
RUN --mount=type=cache,target=/root/.m2/repository mvn -B -ntp package -DskipTests
FROM eclipse-temurin:21-jre-jammy
RUN apt-get update && apt-get install -y --no-install-recommends curl && rm -rf /var/lib/apt/lists/* && useradd --system --uid 10001 quizora
USER 10001
COPY --from=build /app/target/backend-*.jar /app/quizora.jar
EXPOSE 8081
ENTRYPOINT ["java", "-jar", "/app/quizora.jar"]
