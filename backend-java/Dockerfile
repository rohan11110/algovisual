# Spring Boot HTTP API only. The sandbox runner has its own docker/Dockerfile.
FROM maven:3-eclipse-temurin-25 AS build
WORKDIR /build
COPY pom.xml .
COPY agent/ agent/
COPY api/ api/
COPY runner/ runner/
COPY trace-model/ trace-model/
COPY worker/ worker/
RUN mvn -B -ntp -pl api -am -DskipTests package

FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=build /build/api/target/dsaviz-api.jar /app/api.jar
USER 65534:65534
EXPOSE 10000
ENTRYPOINT ["sh", "-c", "exec java -jar /app/api.jar --server.address=0.0.0.0 --server.port=${PORT:-10000}"]
