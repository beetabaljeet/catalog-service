---
name: kafka-local-install
description: Install and run Apache Kafka 3.8 on a local machine (Docker or plain install, KRaft, localhost:9092) and create the topics the cart, catalog, order and customer services use.
---

# Install Kafka locally for the microservices

All four services (cart 8080, customer 8081, catalog 8082, order 8084) read `KAFKA_BOOTSTRAP_SERVERS`, default `localhost:9092`. Run ONE shared Kafka broker on 9092 so every service sees the same events. Use KRaft mode (no ZooKeeper), Kafka 3.8.1, matching each repo's docker-compose.

## 1. Check what is already there

```bash
docker --version            # Option A needs Docker
java -version               # Option B needs Java 17+ (21 is fine)
# Is something already on 9092?
nc -z localhost 9092 && echo "port 9092 in use"      # Linux/macOS
# Windows PowerShell: Test-NetConnection localhost -Port 9092
```

If a broker already answers on 9092 (for example one service's own docker-compose Kafka), reuse it and skip to step 3. Do not start a second broker on the same port.

## 2a. Option A: Docker (recommended)

```bash
docker run -d --name local-kafka -p 9092:9092 \
  -e KAFKA_NODE_ID=1 \
  -e KAFKA_PROCESS_ROLES=broker,controller \
  -e KAFKA_LISTENERS=PLAINTEXT://:9092,CONTROLLER://:9093 \
  -e KAFKA_ADVERTISED_LISTENERS=PLAINTEXT://localhost:9092 \
  -e KAFKA_CONTROLLER_LISTENER_NAMES=CONTROLLER \
  -e KAFKA_LISTENER_SECURITY_PROTOCOL_MAP=CONTROLLER:PLAINTEXT,PLAINTEXT:PLAINTEXT \
  -e KAFKA_CONTROLLER_QUORUM_VOTERS=1@localhost:9093 \
  -e KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR=1 \
  -e KAFKA_TRANSACTION_STATE_LOG_REPLICATION_FACTOR=1 \
  -e KAFKA_TRANSACTION_STATE_LOG_MIN_ISR=1 \
  -e KAFKA_AUTO_CREATE_TOPICS_ENABLE=false \
  apache/kafka:3.8.1
```

CLI tools are inside the container at `/opt/kafka/bin`, so prefix commands with:
`docker exec -it local-kafka /opt/kafka/bin/`

Stop / start / remove: `docker stop local-kafka`, `docker start local-kafka`, `docker rm -f local-kafka`.

## 2b. Option B: plain install (no Docker)

### Linux / macOS

```bash
curl -fLO https://archive.apache.org/dist/kafka/3.8.1/kafka_2.13-3.8.1.tgz
tar -xzf kafka_2.13-3.8.1.tgz && cd kafka_2.13-3.8.1
KAFKA_CLUSTER_ID=$(bin/kafka-storage.sh random-uuid)
bin/kafka-storage.sh format -t "$KAFKA_CLUSTER_ID" -c config/kraft/server.properties
bin/kafka-server-start.sh config/kraft/server.properties     # foreground; add -daemon to background
```

macOS alternative: `brew install kafka` then `brew services start kafka`.

### Windows

Use WSL2 (Ubuntu) and follow the Linux steps, or use Option A with Docker Desktop. The native `bin\windows\*.bat` scripts work but are fragile with long paths; keep the folder short, such as `C:\kafka`.

In `config/kraft/server.properties` make sure `advertised.listeners=PLAINTEXT://localhost:9092`.

## 3. Create the topics the services use

The services' application.yml set 3 partitions and 1 replica. Create them up front.

```bash
KT="bin/kafka-topics.sh --bootstrap-server localhost:9092"   # Docker: docker exec local-kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092
for t in order.created item.reserved item.rejected order.confirmed order.status-changed item.updated customer.updated; do
  $KT --create --if-not-exists --topic "$t" --partitions 3 --replication-factor 1
done
$KT --list
```

Dead-letter topics: cart uses `<topic>.DLT`; order and catalog use Spring Kafka 3.3's default `<topic>-dlt`. If auto-create is off, add both forms for the topics each service consumes, for example `order.created-dlt`, `item.updated.DLT`, `order.confirmed.DLT`, `item.reserved-dlt`, `item.rejected-dlt`.

## 4. Check it works

```bash
# Terminal 1: watch a topic
bin/kafka-console-consumer.sh --bootstrap-server localhost:9092 --topic item.updated --from-beginning
# Terminal 2: send a test message
echo '{"test":true}' | bin/kafka-console-producer.sh --bootstrap-server localhost:9092 --topic item.updated
```

The message should show in terminal 1. Then start the services with the default `KAFKA_BOOTSTRAP_SERVERS=localhost:9092` (or set it if the broker is elsewhere) and watch the logs for consumer group joins: cart-service, catalog-service, order-service.

## 5. Common problems

- **Services connect, then fail with localhost errors from inside Docker:** a service running in a container must use the broker's container name, not localhost. Either run services on the host, or add a second listener (for example `PLAINTEXT_DOCKER://kafka:29092`) and set `KAFKA_BOOTSTRAP_SERVERS=kafka:29092` for containerised services.
- **Port 9092 already in use:** another service's docker-compose Kafka is running. Reuse it or stop it (`docker ps`, then `docker stop <name>`).
- **`UNKNOWN_TOPIC_OR_PARTITION`:** auto-create is off and the topic is missing; run step 3.
- **Broker won't start after a crash (plain install):** the KRaft log dir (default `/tmp/kraft-combined-logs`) is stale; stop Kafka, delete that folder, and run the format command again. This deletes all local messages.
- **Producer times out after 3 seconds:** services set `max.block.ms=3000`; it means the broker is not reachable on the bootstrap address.
