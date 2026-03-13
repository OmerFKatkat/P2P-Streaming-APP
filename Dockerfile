# Use Eclipse Temurin OpenJDK 17
FROM eclipse-temurin:17-jdk-alpine

WORKDIR /app

COPY *.java ./

RUN javac P2PPeer.java VideoInfo.java

RUN mkdir -p /videos

EXPOSE 50000/udp
EXPOSE 5001/tcp

CMD ["sh", "-c", "java P2PPeer /videos ${PEER_NAME:-peer-default}"]
