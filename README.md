# UPI Fraud Switch

Cloud-native banking transaction switch with real-time fraud flagging.

## Run locally

### 1. Start PostgreSQL

Copy the example environment file and start the database container:

```powershell
Copy-Item .env.example .env
docker compose up -d
docker compose ps
```

`docker compose ps` should show the `postgres` service as `healthy`.

### 2. Run the tests

```powershell
cd backend
.\mvnw.cmd clean test
```

### 3. Start the API

```powershell
.\mvnw.cmd spring-boot:run
```

Then check the health endpoint:

```powershell
Invoke-WebRequest -Uri http://localhost:8080/actuator/health -UseBasicParsing
```

It should return `{"status":"UP"}`. Stop the app with `Ctrl+C`.
