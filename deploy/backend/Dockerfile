# 小蚕惠生活后端镜像：构建时只需要 target/xiaocan.jar，
# 在本机 `mvn package` 后把它复制到 deploy/backend/xiaocan.jar 即可（见 deploy/README.md）
FROM eclipse-temurin:17-jre-noble

ENV TZ=Asia/Shanghai

WORKDIR /app

COPY xiaocan.jar /app/xiaocan.jar

# 数据卷：H2 库文件在 /app/data（重建容器必须挂载，否则数据全丢）
# 日志卷：/app/logs（logback 按天滚动，挂出来便于在宿主机直接查看）
VOLUME ["/app/data", "/app/logs"]

EXPOSE 10234

# 内存上限经 JAVA_OPTS 可调：2核2G 机器建议 -Xmx512m ～ -Xmx768m
ENTRYPOINT ["sh", "-c", "java ${JAVA_OPTS:--Xms128m -Xmx512m} -jar /app/xiaocan.jar"]
