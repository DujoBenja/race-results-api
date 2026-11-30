ThisBuild / scalaVersion := "3.9.0"
ThisBuild / organization := "io.github.dujobenja"
ThisBuild / version      := "0.1.0"

val zioVersion       = "2.1.27"
val zioHttpVersion   = "3.12.0"
val zioSchemaVersion = "1.9.2" // the version zio-http 3.12.0 is built against
val doobieVersion    = "1.0.0-RC12"
val flywayVersion    = "13.13.0"
val embeddedPgBinary = "18.7.0"

lazy val root = (project in file("."))
  .enablePlugins(JavaAppPackaging)
  .settings(
    name := "race-results-api",
    scalacOptions ++= Seq(
      "-deprecation",
      "-feature",
      "-unchecked",
      "-Wunused:all",
      "-Wvalue-discard",
      "-Werror",
    ),
    libraryDependencies ++= Seq(
      "dev.zio"       %% "zio"                        % zioVersion,
      "dev.zio"       %% "zio-http"                   % zioHttpVersion,
      "dev.zio"       %% "zio-schema-derivation"      % zioSchemaVersion,
      "dev.zio"       %% "zio-interop-cats"           % "23.1.0.15",
      "dev.zio"       %% "zio-logging-slf4j2-bridge"  % "2.5.5",
      "org.tpolecat"  %% "doobie-core"                % doobieVersion,
      "org.tpolecat"  %% "doobie-postgres"            % doobieVersion,
      "com.zaxxer"     % "HikariCP"                   % "7.1.0",
      "org.postgresql" % "postgresql"                 % "42.7.15",
      "org.flywaydb"   % "flyway-core"                % flywayVersion,
      "org.flywaydb"   % "flyway-database-postgresql" % flywayVersion,
      "dev.zio"       %% "zio-test"                   % zioVersion % Test,
      "dev.zio"       %% "zio-test-sbt"               % zioVersion % Test,
      // A real PostgreSQL started in-process for tests and for `sbt dev`; no Docker needed.
      "io.zonky.test"          % "embedded-postgres"                         % "2.2.3"          % Test,
      "io.zonky.test.postgres" % "embedded-postgres-binaries-darwin-arm64v8" % embeddedPgBinary % Test,
      "io.zonky.test.postgres" % "embedded-postgres-binaries-darwin-amd64"   % embeddedPgBinary % Test,
      "io.zonky.test.postgres" % "embedded-postgres-binaries-linux-amd64"    % embeddedPgBinary % Test,
      "io.zonky.test.postgres" % "embedded-postgres-binaries-linux-arm64v8"  % embeddedPgBinary % Test,
    ),
    Compile / mainClass := Some("racing.Main"),
    run / fork          := true,
    Test / fork         := true,
    // A forked run would otherwise copy the whole classpath into target/ every time.
    bgCopyClasspath := false,
    Test / javaOptions ++= Seq("-Duser.timezone=UTC"),
    // Universal/Docker packaging: skip API docs and sources.
    Compile / doc / sources                := Seq.empty,
    Compile / packageDoc / publishArtifact := false,
  )

// One-command demo: embedded PostgreSQL + migrations + sample data + the API on port 8080.
addCommandAlias("dev", "Test/runMain racing.dev.DevServer")
addCommandAlias("check", "scalafmtCheckAll; scalafmtSbtCheck; test")
