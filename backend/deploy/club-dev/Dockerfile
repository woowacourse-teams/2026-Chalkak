FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --chmod=0444 backend-*.jar application.jar
USER 10001:10001
ENTRYPOINT ["java", "-jar", "/app/application.jar"]
