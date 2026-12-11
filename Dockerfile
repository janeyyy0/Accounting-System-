FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build
COPY pom.xml ./
COPY *.java ./
COPY src/main/resources ./src/main/resources
RUN mvn -B package

FROM eclipse-temurin:17-jre
WORKDIR /app
RUN useradd --system --uid 10001 appuser
COPY --from=build /build/target/accounting-system-1.0.0.jar ./app.jar
COPY --from=build /build/lib ./lib
USER appuser
ENV PORT=8080
EXPOSE 8080
CMD ["java", "-Djava.awt.headless=true", "-cp", "app.jar:lib/*", "AccountingServer"]
