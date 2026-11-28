FROM eclipse-temurin:25-jdk AS build
WORKDIR /workspace
COPY . .
RUN chmod +x mvnw && ./mvnw -q -Dflatten.skip=true -DskipTests -pl rain-uidgenerator-server -am package

FROM eclipse-temurin:25-jre
WORKDIR /app
RUN groupadd --system --gid 10001 rain && \
    useradd --system --uid 10001 --gid rain --home-dir /app --shell /usr/sbin/nologin rain
COPY --from=build /workspace/rain-uidgenerator-server/target/rain-uidgenerator-server-*.jar /app/rain-server.jar
ENV SPRING_PROFILES_ACTIVE=prod
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java","-XX:MaxRAMPercentage=75","-XX:+ExitOnOutOfMemoryError","-jar","/app/rain-server.jar"]
