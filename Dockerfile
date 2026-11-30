# Build stage: compile and stage the application with the sbt and Scala versions the project pins.
FROM sbtscala/scala-sbt:eclipse-temurin-17.0.21_9_1.13.1_3.9.0 AS build
WORKDIR /build

# Resolve dependencies first, so this layer is reused until the build definition changes.
COPY project/build.properties project/plugins.sbt project/
COPY build.sbt ./
RUN sbt -batch update

COPY src/main src/main
RUN sbt -batch stage

# Runtime stage: a JRE and the staged application, run as an unprivileged user.
FROM eclipse-temurin:17-jre
RUN useradd --system --user-group --no-create-home app
COPY --from=build /build/target/universal/stage /opt/race-results-api
USER app
EXPOSE 8080
ENTRYPOINT ["/opt/race-results-api/bin/race-results-api"]
