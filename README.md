# ExpenseGuard: Resilient Travel & Expense Compliance Platform

**Team:** ResilientOps (Isha, solo) · BITS Pilani WILP · Scalable Services, Assignment 2
*Inspired by SAP Concur Expense and Concur Audit.*

**Core principle:** fault isolation with graceful degradation. If Policy Audit fails, employees can still submit expenses. The reports are stored as `AUDIT_PENDING` and re-audited automatically once the service recovers.

## Services

| Service | Port | Responsibility | Data store | Key endpoints |
|---|---|---|---|---|
| expense-report-service | 8080 | Submit and track expense reports | PostgreSQL `expensedb` | `POST /expenses`, `GET /expenses[/{id}]`, `/health` |
| policy-audit-service | 8082 | Check expenses against policy (limits, receipts, age, duplicates) | MongoDB `auditdb` | `POST /audits`, `GET /audits[/{expenseId}]`, `GET /policies`, `/health` |
| approval-service | 8083 | Manager/finance approval workflow (auto-approves small, clean claims) | PostgreSQL `approvaldb` | `GET /approvals`, `POST /approvals/{id}/approve\|reject`, `/health` |
| reimbursement-service | 8084 | Pay approved claims exactly once | PostgreSQL `reimbursementdb` + Redis | `POST /reimbursements` (Idempotency-Key), `GET /reimbursements`, `/health` |

**Components:** API Gateway (NGINX), Service Registry (Docker/Kubernetes DNS), Message Queue (RabbitMQ topic exchange `expenseguard.events`), Circuit Breaker (Resilience4j).

## Communication

| From → To | Style | Why | On failure |
|---|---|---|---|
| Expense Report → Policy Audit | REST, sync | The employee needs immediate compliance feedback | The circuit breaker opens. Fallback returns `AUDIT_PENDING` (HTTP 202), and a scheduler re-audits every 15 s |
| Expense Report → Approval | RabbitMQ `expense.audited` | Approval is a human, long-running step, so the services are decoupled | The outbox keeps the event until RabbitMQ is back |
| Approval → Reimbursement | RabbitMQ `approval.decided` | Payout can happen later and must not block the approver | Messages are queued. The consumer is idempotent |
| Approval/Reimbursement → Expense Report | RabbitMQ `approval.decided`, `reimbursement.*` | Status read-model sync (eventual consistency) | Retried 3 times, then sent to a DLQ |
| Reimbursement → Approval | RabbitMQ `reimbursement.failed` | Saga compensation: re-opens the approval task | Queued until the consumer recovers |

**Circuit breaker settings** (`expense-report-service/application.yml`): count-based window of 5 calls, at least 3 calls before evaluating, 50 % failure-rate threshold, 2 s timeout (counted as failure/slow), 30 s reset (OPEN → HALF_OPEN), 2 trial calls.

**Reliability patterns:** transactional outbox (all 3 publishers), idempotent consumers (`processed_events`), Redis SETNX idempotency keys plus a DB unique constraint (exactly-once payout), optimistic locking (`@Version`) on approvals, and dead-letter queues.

## Run locally (Docker Compose)

```bash
cp .env.example .env            # set DOCKERHUB_USER
docker compose up --build -d --wait
curl localhost:8000/health/expense
```

The gateway is at `http://localhost:8000`. RabbitMQ UI: `http://localhost:15672` (credentials from `.env`).

## Happy path

```bash
G=http://localhost:8000; D=$(date +%F)
curl -XPOST $G/api/expenses -H 'Content-Type: application/json' \
 -d "{\"employeeId\":\"E100\",\"title\":\"Client lunch\",\"category\":\"MEALS\",\"amount\":1500,\"currency\":\"INR\",\"receiptId\":\"R-1\",\"expenseDate\":\"$D\"}"
sleep 6; curl $G/api/expenses/1        # -> REIMBURSED (auto-approved <= 2000)
curl $G/api/reimbursements
```

## Push images to Docker Hub

```bash
docker login
docker compose build && docker compose push      # tags: $DOCKERHUB_USER/expenseguard-<svc>:1.0.0
```

For a multi-arch build (Apple Silicon to amd64 clusters):
`docker buildx build --platform linux/amd64,linux/arm64 -t $DOCKERHUB_USER/expenseguard-<svc>:1.0.0 --push ./<svc>`

## Deploy to Kubernetes (Docker Desktop Kubernetes / minikube)

```bash
sed -i '' "s/DOCKERHUB_USER/<your-user>/g" k8s/20-services.yaml
kubectl apply -f k8s/
kubectl -n expenseguard get pods -w
curl localhost:30080/health          # minikube: curl $(minikube ip):30080/health
```

## Failure demo (a): circuit breaker

```bash
G=http://localhost:8000              # K8s: http://localhost:30080
curl $G/cb                                                    # state CLOSED
docker compose stop policy-audit-service                      # K8s: kubectl -n expenseguard scale deploy policy-audit-service --replicas=0
for i in 1 2 3 4 5; do curl -s -o /dev/null -w "%{http_code}\n" -XPOST $G/api/expenses -H 'Content-Type: application/json' \
 -d "{\"employeeId\":\"E200\",\"title\":\"Taxi $i\",\"category\":\"TRANSPORT\",\"amount\":400,\"currency\":\"INR\",\"receiptId\":\"T-$i\",\"expenseDate\":\"$(date +%F)\"}"; done
curl $G/cb                                                    # state OPEN, all responses 202 (AUDIT_PENDING fallback)
docker compose start policy-audit-service                     # K8s: --replicas=1
sleep 45; curl $G/cb; curl "$G/api/expenses?employeeId=E200"  # CLOSED again; reports re-audited automatically
```

Timeout variant: set `CHAOS_DELAY_MS=3000` in `.env` and run `docker compose up -d policy-audit-service`. Calls that exceed 2 s trip the breaker.

## Failure demo (b): Kubernetes self-healing

```bash
kubectl -n expenseguard get pods -l app=expense-report-service -w      # terminal 1
while true; do curl -s -o /dev/null -w "%{http_code} " localhost:30080/api/expenses; sleep 0.5; done   # terminal 2
kubectl -n expenseguard delete pod <expense-report-service-pod>        # terminal 3
```

The Deployment's ReplicaSet sees 1 of 2 desired replicas and creates a replacement pod at once. The other replica keeps serving, so the requests in terminal 2 stay 200. The new pod only receives traffic after its readiness probe passes.

## Extra demos (M.Tech depth)

```bash
# Idempotent payout: same key twice -> one payout (201, then 200 with Idempotent-Replay: true)
for i in 1 2; do curl -si -XPOST $G/api/reimbursements -H 'Idempotency-Key: demo-1' -H 'Content-Type: application/json' \
 -d '{"expenseId":999,"employeeId":"E1","amount":500,"currency":"INR"}' | grep -E "HTTP|Idempotent"; done

# Outbox: stop the broker, submit, restart -> event still delivered
docker compose stop rabbitmq; <submit an expense>; docker compose start rabbitmq
```
