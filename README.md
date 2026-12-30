# catalog-service

Spring Boot 3.5, Java 21. Owns items, prices and stock. Guests browse it without logging in, and at checkout it
reserves stock through Kafka, so two buyers can't both get the last unit.

## Where it sits in the design

```
App ─▶ CDN + WAF ─▶ API gateway ─▶ catalog-service (3 pods on EKS)
         GET /products, /search, /stock: public, no token │
         admin changes: Keycloak token, role admin        ├─ Catalog DB (Postgres): items, stock, reservations, outbox
                                                          ├─ OpenSearch: product listing and search
                                                          ├─ Redis: product:{id} and stock:{id} caches
                                                          └─ Kafka: order.created ◀ order
                                                                    order.status-changed ◀ order (CANCELLED releases)
                                                                    item.reserved / item.rejected ▶ order
                                                                    item.updated ▶ cart and other local copies
```

- **Public browsing.** `GET /products`, `/products/{id}`, `/search` and `/stock` are `permitAll`. A token on
  these calls is ignored, so a customer whose token just expired can still browse.
- **Guests don't hit the database.** Listings and search come from OpenSearch, product pages from the Redis
  `product:{id}` cache and stock from `stock:{id}`. Each falls back to Catalog DB when its store is off or down.
  Caches and the index are refreshed after every commit that changes an item.
- **Stock shown is a hint.** Pages show IN_STOCK, LOW_STOCK (5 or fewer), OUT_OF_STOCK or UNAVAILABLE.
  The real check is the reservation at order time.
- **Reservation.** `order.created` reserves every line or none, with one conditional `UPDATE` per line, and
  answers `item.reserved` or `item.rejected` through the outbox. `order.status-changed` to CANCELLED gives the
  stock back. Consumers are idempotent (`processed_events`, and one `stock_reservations` row per order), and bad
  events go to `<topic>.DLT`.
- **Admin = Keycloak realm role `admin`.** Creating items and changing prices or stock needs a Keycloak access
  token from realm `shop` whose user has the realm role `admin`, the same rule as the api-gateway. Catalog is an
  OAuth2 resource server for that realm (`KEYCLOAK_ISSUER_URI`, default `http://localhost:8180/realms/shop`): RS256
  signature with the realm's public keys, expiry, and an `iss` equal to that address. `KeycloakRealmRoleConverter`
  turns `realm_access.roles` into `ROLE_<role>` and keeps scopes as `SCOPE_<scope>`, so admin routes use
  `hasRole("admin")` (`ADMIN_ROLE` changes the role name). The old scope `catalog.admin` no longer counts.
- **Outbox relay.** A scheduled poller sends unsent outbox rows to Kafka and marks them sent. `FOR UPDATE` lets
  only one of the 3 pods send at a time, so events for one order or item keep their order.

Event payloads: [docs/event-contracts.md](docs/event-contracts.md). Order service's side:
[beetabaljeet/order-service](https://github.com/beetabaljeet/order-service).

## API

| Method | Path | Who | Result |
|---|---|---|---|
| GET | `/products?category=cereal&page=0&size=20` | anyone | active products by title |
| GET | `/search?q=wheat&category=cereal` | anyone | best match first |
| GET | `/products/{id}` | anyone | product with `stockStatus` and `availableQuantity`, 404 if unknown or inactive |
| GET | `/stock?ids=weetabix,cornflakes` | anyone | stock hint per id, unknown ids left out |
| POST | `/products` | realm role `admin` | 201, new item |
| PUT | `/products/{id}` | realm role `admin` | title, description, category, price, active |
| PATCH | `/products/{id}/stock` `{"adjustBy": 20}` or `{"availableQuantity": 50}` | realm role `admin` | new stock |
| POST | `/admin/search-index/rebuild` | realm role `admin` | fills OpenSearch again from Catalog DB |
| GET | `/actuator/health/liveness`, `/readiness` | anyone | Kubernetes probes |

`adjustBy` adds or removes units in one statement, so it can't overwrite a reservation made at the same moment.
`availableQuantity` sets the count after a stock take; if an order changed the item since it was read, the call
answers 409 and you send it again. Errors are problem details: 400, 401 no token, 403 no admin role, 404, 409.

## Run it locally

```bash
docker compose up -d                                   # Postgres :5433, Redis :6380, OpenSearch :9200, Kafka :9092
mvn spring-boot:run -Dspring-boot.run.profiles=local   # port 8082
```

If order-service's containers are already running, start only `docker compose up -d postgres redis opensearch`
so both services share its Kafka on 9092.

The `local` profile loads five sample cereals (the ids and prices cart service uses, weetabix with only 3 left).
It no longer accepts the old shared HS256 test token. Never use it in EKS.

Admin calls need Keycloak, realm `shop` on http://localhost:8180, the same one the api-gateway uses (start it as
the api-gateway README says; its `keycloak/shop-realm.json` has `admin1` with the realm role `admin`). Browsing
needs no Keycloak at all. The service reads Keycloak's keys on the first request that brings a token, so it starts
even when Keycloak isn't up yet; until it is, admin calls get 401.

`postman/collection-api.json` gets `admin1`'s token from Keycloak itself in a pre-request script (password grant,
local testing only). Set `catalogBaseUrl` to http://localhost:8090 to go through the api-gateway instead.

If this service runs inside Docker or Kubernetes and reaches Keycloak by another name than the one in the tokens'
`iss`, keep `KEYCLOAK_ISSUER_URI` as the public address and also set
`SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_JWKSETURI` to the realm's certs URL by the inside name, for example
`http://keycloak:8080/realms/shop/protocol/openid-connect/certs`.

To try a reservation by hand:

```bash
kafka-console-producer --bootstrap-server localhost:9092 --topic order.created --property parse.key=true --property key.separator='|'
6f1e0000-0000-0000-0000-000000000001|{"eventId":"e-1","orderId":"6f1e0000-0000-0000-0000-000000000001","customerId":"cust-1","items":[{"catalogItemId":"weetabix","quantity":2,"unitPrice":9.98}]}
```

Then `GET /stock?ids=weetabix` shows 1 left, and `item.reserved` has the answer.

## Tests

```bash
mvn test      # unit and web tests, no Docker needed
mvn verify    # also CatalogFlowIT: real Postgres, Kafka and Redis through Testcontainers (needs Docker)
```

CatalogFlowIT covers reserve and release through Kafka, a short order that takes nothing, two buyers racing for
the last unit, a cancel that arrives before the order, and admin stock changes. OpenSearch is turned off there,
so it tests the database fallback; the OpenSearch requests are covered by `ProductSearchIndexTest`.

No test needs Keycloak. `TestTokens` signs RS256 tokens shaped like Keycloak's (`iss`, `sub`, `realm_access.roles`,
`scope`) with a key made for the test run, and `TestJwtDecoderConfig` trusts only that key and the realm's issuer.
`KeycloakTokenTest` sends them through the real security chain: admin role vs customer, the old `catalog.admin`
scope refused, public browsing with or without a token, and 401 for expired, forged, other-realm and old HS256
tokens.

## Kubernetes

`k8s/` has the Deployment (3 replicas spread over zones, startup, liveness and readiness probes on Actuator,
preStop delay and graceful shutdown), ClusterIP Service, HPA (3 to 10 pods for guest traffic), PodDisruptionBudget,
ConfigMap and an example Secret. Catalog DB, Redis and OpenSearch are managed AWS services outside the cluster
(RDS, ElastiCache, OpenSearch Service). Build the image with
`mvn clean package && docker build -t catalog-service:1.0.0 .`.

## Configuration

| Env var | Default |
|---|---|
| `SERVER_PORT` | 8082 |
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | `jdbc:postgresql://localhost:5432/catalogdb`, `catalog_user`, none |
| `REDIS_HOST`, `REDIS_PORT` | localhost, 6379 |
| `OPENSEARCH_URL`, `OPENSEARCH_INDEX`, `SEARCH_ENABLED` | http://localhost:9200, catalog-items, true |
| `KAFKA_BOOTSTRAP_SERVERS` | localhost:9092 |
| `KEYCLOAK_ISSUER_URI` | http://localhost:8180/realms/shop |
| `ADMIN_ROLE` | admin |
| `PRODUCT_CACHE_TTL`, `STOCK_CACHE_TTL`, `LOW_STOCK_THRESHOLD` | 10m, 1h, 5 |
| `OUTBOX_POLL_INTERVAL_MS`, `OUTBOX_BATCH_SIZE` | 500, 100 |
| `CATALOG_TOPIC_PARTITIONS`, `CATALOG_TOPIC_REPLICAS` | 3, 1 |

## Known limits

- Order service keys `order.created` by order id, so orders for one item can land on different catalog pods.
  That is safe, because the conditional update in Postgres decides who gets the last unit, but a very hot item
  during a sale waits on its row lock. A Redis counter with an atomic `DECR` in front of the database is the next
  step for flash sales.
- If OpenSearch misses updates while it is down, `POST /admin/search-index/rebuild` fills it again.
- Prices are in one currency.
- The old `catalogservice` repo used `GET /catalog-items` and `/catalog-items/{id}`. This version uses the paths
  in the new design (`/products`, `/search`, `/stock`).
