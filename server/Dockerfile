# Build from the repository root: docker build -f server/Dockerfile .
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY . .
RUN mvn -B -pl server -am package -DskipTests

FROM eclipse-temurin:21-jre
RUN useradd --system --no-create-home guardian
WORKDIR /app
COPY --from=build /app/server/target/*.jar app.jar
USER guardian
EXPOSE 8080
ENTRYPOINT ["java","-jar","app.jar"]
