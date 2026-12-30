# Order and payment platform

A portfolio project using synthetic data and test-mode payments only. See [DESIGN.md](DESIGN.md).

## Requirements

Docker with Compose, and JDK 25. Maven comes from the wrapper.

## Run

```powershell
powershell -ExecutionPolicy Bypass -File scripts/new-env.ps1
sh scripts/new-cert.sh   # needs Git Bash
docker compose up --build --wait
```

| Address | What |
|---|---|
| https://localhost:8443 | The shop. The browser warns about the self-signed certificate |
| http://localhost:8025 | Captured emails, such as the sign-up confirmation |
| http://localhost:8180/auth/admin | Keycloak console. User `keycloak-admin`, password in `.env` |

To make an administrator, sign up in the shop, then give that user the `admin` role in the Keycloak console. Open
"All orders" and choose "Verify it's you" to set up the one-time code. Do this at once: until a code is set up, anyone
with the password could register their own.

## Test

Run these from `services/`:

```powershell
.\mvnw.cmd test      # no Docker needed
.\mvnw.cmd verify    # adds the Testcontainers tests
```

## Status

| Phase | State |
|---|---|
| 0: skeleton | Tests pass on JDK 21 with a local PostgreSQL 18.7. Docker stack, JDK 25 build and CI have **not run yet** |
| 1: orders | Tests pass on JDK 21 with a local PostgreSQL 18.7. JDK 25 build and CI have **not run yet** |
| 2: inventory and Kafka | Tests pass on JDK 21 with a local PostgreSQL 18.7 and an in-process Kafka 4.4 broker. Docker stack, JDK 25 build and CI have **not run yet** |
| 3: login, gateway and UI shell | 97 Java and 5 UI tests pass, with a stand-in login server and in-memory sessions. Keycloak, Nginx, HTTPS and Redis have **not run yet**, nor have the Docker stack, JDK 25 build and CI |

## Smoke test

`sh scripts/smoke.sh` checks a running stack from the outside.
