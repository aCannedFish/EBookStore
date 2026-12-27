# 第一阶段：Maven + JDK 21 编译打包
FROM maven:3.9.9-eclipse-temurin-21-alpine AS builder
WORKDIR /build

COPY pom.xml ./
RUN mvn -B -q dependency:go-offline

COPY src ./src
RUN mvn -B -q -DskipTests package

# 第二阶段：精简 JRE 21 Alpine 运行镜像
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

RUN addgroup -S ebook && adduser -S ebook -G ebook
COPY --from=builder /build/target/ebook-recommend-*.jar /app/app.jar
USER ebook

ENV SERVER_ADDRESS=0.0.0.0
EXPOSE 8083
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
