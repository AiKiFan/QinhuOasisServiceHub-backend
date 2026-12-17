# ================================================================
# 后端镜像：多阶段构建
#   builder 阶段用 Maven 打包，runtime 阶段只带 JRE 与 jar
#
# 构建（由 deploy/docker-compose.yml 调用，也可手动执行）：
#   docker build -f QinhuOasisServiceHub-backend/Dockerfile \
#                -t qinhu-oasis-backend ./QinhuOasisServiceHub-backend
# ================================================================

# ── 构建阶段 ──────────────────────────────────────────────
FROM maven:3.9-eclipse-temurin-17 AS builder
WORKDIR /build

# Maven 仓库地址。国内服务器构建时传阿里云镜像可大幅提速：
#   --build-arg MAVEN_MIRROR=https://maven.aliyun.com/repository/public
# 留空则用 Maven 官方源，本地或海外构建无需改动。
ARG MAVEN_MIRROR
RUN if [ -n "$MAVEN_MIRROR" ]; then \
        mkdir -p /root/.m2 && \
        printf '<settings><mirrors><mirror><id>mirror</id><mirrorOf>*</mirrorOf><url>%s</url></mirror></mirrors></settings>' \
            "$MAVEN_MIRROR" > /root/.m2/settings.xml; \
    fi

# 先只拷 pom.xml 拉依赖，利用层缓存：源码变动时不必重新下载依赖
COPY pom.xml .
RUN mvn -B dependency:go-offline

COPY src ./src
# 跳过测试：测试依赖 MySQL/Redis，应在 CI 中跑，不适合镜像构建阶段
RUN mvn -B clean package -DskipTests

# ── 运行阶段 ──────────────────────────────────────────────
FROM eclipse-temurin:17-jre-alpine
WORKDIR /app

# 时区设为东八区：容器默认 UTC，会让 LocalDateTime.now() 差 8 小时，
# 直接影响停车时长与费用计算
RUN apk add --no-cache tzdata \
    && cp /usr/share/zoneinfo/Asia/Shanghai /etc/localtime \
    && echo "Asia/Shanghai" > /etc/timezone

# 非 root 运行，降低容器被突破后的影响面
RUN addgroup -S appgroup && adduser -S appuser -G appgroup
COPY --from=builder /build/target/*.jar app.jar
RUN chown -R appuser:appgroup /app
USER appuser

EXPOSE 8080

ENTRYPOINT ["java", \
    "-XX:MaxRAMPercentage=75.0", \
    "-Duser.timezone=Asia/Shanghai", \
    "-jar", "app.jar"]
