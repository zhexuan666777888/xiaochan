FROM eclipse-temurin:17-jdk-noble

WORKDIR /app

COPY target/xiaocan.jar .

ENTRYPOINT ["java", "-jar", "-Xmx128m", "xiaocan.jar"]

# 应用实际监听 10234（application.yaml server.port），旧的 EXPOSE 8080 是错的
EXPOSE 10234

# 数据卷：H2 库文件在 /app/data，重建容器必须挂载该目录，否则数据全丢
VOLUME ["/app/data"]