# Stage 1: Build the application
FROM maven:3.9.5-eclipse-temurin-17-alpine AS builder
WORKDIR /app
ARG MAVEN_MIRROR=https://repo.maven.apache.org/maven2
# 按构建参数把中央仓库换成镜像地址，默认仍是官方中央仓库
RUN mkdir -p /root/.m2 \
    && printf '<settings><mirrors><mirror><id>build-mirror</id><mirrorOf>central</mirrorOf><url>%s</url></mirror></mirrors></settings>\n' "${MAVEN_MIRROR}" \
    > /root/.m2/settings.xml
COPY pom.xml .
RUN mvn dependency:go-offline -B
COPY src src
RUN mvn package -DskipTests -B

# Stage 2: Run the application
FROM eclipse-temurin:17-jre-alpine
WORKDIR /app
RUN addgroup -S omitless && adduser -S omitless -G omitless \
    && mkdir -p /app/data \
    && chown -R omitless:omitless /app
COPY --from=builder --chown=omitless:omitless /app/target/omitless-server-*.jar app.jar
USER omitless
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
