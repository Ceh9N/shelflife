# ShelfLife

ShelfLife keeps track of stock that expires, such as food or medicine, and
picks it first-expired-first-out (FEFO). Each delivery is a batch with its own
expiry date. A pick takes units from the batch that expires first, never from
one that has expired, and decides "today" by the clock in the warehouse, not
on the server.

> In progress. Phase 3 of 5: picking, blocking, write-offs and their report.
> The screens come next.

## How picking works

1. Only batches with units left and enough days left can be picked. A batch
   expires at midnight in the warehouse's time zone, so at 23:30 UTC on
   31 December a batch dated 31 December has already expired in Amsterdam.
2. Batches are taken in order of expiry date, then receipt time, then id.
3. A pick is made in full or not at all. When there are too few units, nothing
   is taken and the answer says how many could be picked.
4. A pick locks the product's batches in the database in picking order. Two
   picks at once, on the same server or on two, never take the same units and
   never wait on each other in a circle.

## Blocking and writing off

A batch can be **blocked**, for example after damage or a recall. It is then
skipped by picking until someone unblocks it. Expired batches need no block:
they are never picked.

Units that leave stock without a pick are **written off** with a reason:
`expired`, `damaged` or `recall`. `expired` is accepted only for a batch that
has really expired, so the report can be trusted. Part of a batch can be
written off, never more than it has left.

Two reports help clear the shelf:

- **Held stock** lists every batch with units that cannot be picked, because
  it expired or is blocked.
- **Write-offs** sums the units written off between two warehouse days by
  reason and by SKU, and lists each write-off. It counts units, not money:
  ShelfLife has no prices.

Picks, blocks and write-offs are a record of what happened. The database refuses
to change or remove them, and its checks repeat the API's input rules.

Each rule, its source and the open questions for a real warehouse are in
[docs/RULES.md](docs/RULES.md).

| Setting | Default | Meaning |
| --- | --- | --- |
| `SHELFLIFE_ZONE` | `Europe/Amsterdam` | Time zone of the warehouse, which decides when a day ends |
| `SHELFLIFE_MIN_DAYS_LEFT` | `0` | Days a batch must still have to be picked. 0 allows the expiry date itself |

## API

| Method and path | What it does |
| --- | --- |
| `POST /api/batches` | Receives a batch. Body: `{"sku": "YOGURT-500", "lot": "L2412", "expiresOn": "2027-01-03", "units": 6}` |
| `GET /api/batches/{id}` | One batch with its status and days left |
| `GET /api/stock/{sku}` | Units that can be picked, are too short or expired, and the batches in picking order |
| `POST /api/picks` | Picks units. Body: `{"sku": "YOGURT-500", "units": 6}` |
| `GET /api/picks/{id}` | A pick with the batches it took from |
| `POST /api/batches/{id}/block` | Blocks a batch. Body: `{"reason": "recall"}` |
| `POST /api/batches/{id}/unblock` | Unblocks it |
| `POST /api/batches/{id}/write-offs` | Writes units off. Body: `{"units": 4, "reason": "expired"}` |
| `GET /api/reports/held-stock` | Batches with units that are expired or blocked |
| `GET /api/reports/write-offs?from=2027-01-01&to=2027-01-31` | Units written off by reason and SKU, and each write-off |
| `GET /api/settings` | The time zone, minimum days left and today's date in the warehouse |

A pick of 6 units:

```json
{
  "id": 1,
  "sku": "YOGURT-500",
  "units": 6,
  "pickedAt": "2026-12-24T11:38:34.488Z",
  "warehouseDay": "2026-12-24",
  "lines": [
    {"batchId": 2, "lot": "TODAY", "expiresOn": "2026-12-24", "units": 2},
    {"batchId": 4, "lot": "SOON", "expiresOn": "2026-12-27", "units": 3},
    {"batchId": 3, "lot": "LATER", "expiresOn": "2027-01-03", "units": 1}
  ]
}
```

A batch's status is `pickable`, `too_short` (fewer days left than required),
`expired`, `blocked` or `empty`.

The write-off report:

```json
{
  "from": "2026-12-25",
  "to": "2026-12-25",
  "units": 4,
  "byReason": {"expired": 4, "damaged": 0, "recall": 0},
  "bySku": {"BUTTER-250": 4},
  "writeOffs": [
    {"id": 1, "batchId": 4, "sku": "BUTTER-250", "lot": "R0", "expiresOn": "2026-12-23",
     "units": 4, "reason": "expired", "writtenOffAt": "2026-12-25T11:31:02.114Z",
     "warehouseDay": "2026-12-25"}
  ]
}
```

Errors are [problem details](https://www.rfc-editor.org/rfc/rfc9457) with a
stable `code`: `invalid_input` (400), `not_found` (404) or a conflict (409):
`not_enough_stock` and `not_enough_units` with `available`, `already_blocked`,
`not_blocked`, `batch_empty` and `not_expired`. Invalid input names the first `field` and lists every
problem:

```json
{
  "status": 400,
  "code": "invalid_input",
  "detail": "expiresOn: must not be null",
  "field": "expiresOn",
  "errors": [
    {"field": "expiresOn", "detail": "must not be null"},
    {"field": "units", "detail": "must be greater than 0"}
  ]
}
```

## Run with Docker

```bash
docker compose up --build
```

The API is on http://localhost:8084, with PostgreSQL in a second container.
Java is not needed on your computer.

With JDK 25 installed, `./mvnw spring-boot:test-run` starts the app on port
8080 with a throwaway PostgreSQL in Docker. To use your own database, run
`./mvnw spring-boot:run` with `SPRING_DATASOURCE_URL`,
`SPRING_DATASOURCE_USERNAME` and `SPRING_DATASOURCE_PASSWORD` set. Flyway
creates the tables on startup.

## Run on Kubernetes

Requires Docker, kind and kubectl.

```bash
./k8s/local-up.sh
kubectl --context kind-portfolio -n shelflife port-forward service/shelflife 8084:80
```

The script creates a local cluster named `portfolio` if needed, builds the
image, starts PostgreSQL and deploys two replicas of the app. The database
password is generated on first deploy and never stored in the repository. Stop the Docker version first, because both use port
8084. To remove it:

```bash
kubectl --context kind-portfolio delete namespace shelflife
```

## Tests

```bash
docker compose --profile test run --build --rm test
```

Or with JDK 25 installed: `./mvnw test`. Either way the tests need Docker: they
run against PostgreSQL 17 in [Testcontainers](https://testcontainers.com/),
the same version as in Kubernetes.

The tests cover the picking order and its tie-breaks, picks across batches,
refusing a pick that is too large without changing stock, the day boundary in
the warehouse's time zone in winter and summer, the minimum days left, 16
pickers taking the last units at once, blocking and unblocking, write-offs and
their rules, the report's day boundaries in the warehouse's time zone, picking
and writing off the same batch at once, the database checks, records that
cannot be changed, and the API with its errors.

## Project layout

```text
src/main/java/dev/shelflife/stock/Fefo.java          Picking order, plain Java
src/main/java/dev/shelflife/stock/ExpiryRules.java   Today's date in the warehouse, batch status
src/main/java/dev/shelflife/stock/StockService.java  Batches and picks in PostgreSQL
src/main/resources/db/migration/                     Flyway migrations
src/main/java/dev/shelflife/web/                     JSON API and its errors
docs/RULES.md                                        Rules, their source, open questions
k8s/                                                 Kubernetes manifests and local-up.sh
```

## Tech stack

- Java 25, Spring Boot 4.2, Maven
- PostgreSQL 17, Flyway, Spring JDBC
- JUnit 5, AssertJ and Testcontainers
- Docker and Kubernetes (kind)

## Known limits

- **Stock can only go down.** A batch counted too low cannot be corrected
  upwards; receive the difference as a new batch.
- **No sign-in.** Anyone who can reach the API can receive and pick.
