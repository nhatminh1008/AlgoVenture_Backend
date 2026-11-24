FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
COPY src/main/ src/main/
RUN mvn --batch-mode --no-transfer-progress -DskipTests package

FROM eclipse-temurin:21-jre-jammy
WORKDIR /app
COPY --from=build /build/target/*.jar /app/algoventure.jar
ENV SERVER_ADDRESS=0.0.0.0 \
    PORT=80 \
    SPRING_PROFILES_ACTIVE=vercel \
    COOKIE_SECURE=true
EXPOSE 80
ENTRYPOINT ["java", "-jar", "/app/algoventure.jar"]
