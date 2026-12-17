# QuinyxFree

Proof-of-concept Spring Boot 4 + Thymeleaf app on Java 25, with MySQL 8.4 in Docker.

## Requirements
- Java 25 (`export JAVA_HOME=$(/usr/libexec/java_home -v 25)`)
- Docker (running)

## Run
```bash
./mvnw spring-boot:run
```
Spring Boot's Docker Compose support starts the MySQL container from `docker-compose.yml` automatically
and leaves it running afterwards. Open http://localhost:8080.

To manage the database yourself: `docker compose up -d` / `docker compose down` (add `-v` to wipe the data).
MySQL is on `localhost:3306`, database `quinyxfree`, user `quinyx` / password `quinyx`.

## How accounts work
- **Sign up** (`/signup`) creates a new organization; the person signing up becomes its **Manager** and is logged in.
- Managers (and Admins) can add **Admin** or **User** accounts to their organization under **Users**, and remove them.
- Each organization only sees its own users. Passwords are stored as BCrypt hashes.
- The schema is created/updated by Hibernate (`ddl-auto: update`). This is a POC, not production-ready.

## Roles
| Role    | Dashboard | Manage users |
|---------|-----------|--------------|
| Manager | ✓         | ✓            |
| Admin   | ✓         | ✓            |
| User    | ✓         |              |
