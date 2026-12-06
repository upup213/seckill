# 多阶段构建：Maven 打包 + JRE 运行
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build

COPY pom.xml .
COPY common/pom.xml common/pom.xml
COPY order-service/pom.xml order-service/pom.xml
COPY seckill-service/pom.xml seckill-service/pom.xml
COPY pay-service/pom.xml pay-service/pom.xml
COPY bootstrap/pom.xml bootstrap/pom.xml

COPY common/src common/src
COPY order-service/src order-service/src
COPY seckill-service/src seckill-service/src
COPY pay-service/src pay-service/src
COPY bootstrap/src bootstrap/src

RUN mvn -q -DskipTests package

FROM eclipse-temurin:21-jre
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app
COPY --from=build /build/bootstrap/target/bootstrap-1.0.0.jar app.jar

ENV TZ=Asia/Shanghai \
    JAVA_OPTS="-Xms512m -Xmx1536m -XX:+UseG1GC -XX:MaxGCPauseMillis=200 -XX:MaxDirectMemorySize=256m"

EXPOSE 8080

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar /app/app.jar"]
