FROM eclipse-temurin:25-jre
WORKDIR /app
RUN install -d -o 10001 -g 10001 /opt/chalkak/logs
COPY --chmod=0444 backend-*.jar application.jar
USER 10001:10001
ENTRYPOINT ["java", "-jar", "/app/application.jar"]
