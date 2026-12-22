# Chronivaro Operations and Production Guide

This guide describes operational requirements, deployment procedures, system health monitoring, logging, performance expectations, data privacy, and disaster recovery for Chronivaro.

---

## 1. Production Architecture

Chronivaro is packaged as an executable standalone application (`chronivaro.jar`) combining the Strolch in-memory transaction runtime and embedded Eclipse Jetty 12 (EE10) HTTP servlet container.

```mermaid
graph LR
    LB[Load Balancer / Ingress] -->|HTTP/HTTPS| Jetty[Embedded Jetty 12 Server]
    Jetty -->|Static Routing| WebUI[Frontend Web App /]
    Jetty -->|JAX-RS Servlet| Jersey[Jersey REST API /rest/*]
    Jersey -->|Privileged Services| StrolchCore[Strolch Runtime / Core]
    StrolchCore -->|Transactions| Storage[(XML / PostgreSQL Storage)]
```

- **Unified Port Architecture**: Both static frontend web assets (`/`, `/index.html`, `/assets/*`, `/js/*`) and JAX-RS REST endpoints (`/rest/chronivaro/v1/*`) are served on a single HTTP connector port.
- **Strict Layering**: `chronivaro-core` and `chronivaro-rest` maintain zero dependencies on Jetty or servlet container internals.

---

## 2. Deployment Procedures

### 2.1 Standalone Systemd Service Unit

Deploy Chronivaro on Linux using a standard systemd service unit (`/etc/systemd/system/chronivaro.service`):

```ini
[Unit]
Description=Chronivaro Time and Absence Tracking Service
After=network.target

[Service]
Type=simple
User=chronivaro
Group=chronivaro
WorkingDirectory=/opt/chronivaro
ExecStart=/usr/bin/java -Xms512m -Xmx2048m -jar /opt/chronivaro/chronivaro.jar --port 8080 --runtime /opt/chronivaro/runtime --env prod
Restart=always
RestartSec=10
SuccessExitStatus=143
TimeoutStopSec=15

[Install]
WantedBy=multi-user.target
```

Commands:
```bash
sudo systemctl daemon-reload
sudo systemctl enable chronivaro
sudo systemctl start chronivaro
sudo systemctl status chronivaro
```

### 2.2 Docker Container Distribution & Deployment

Chronivaro is distributed as a lightweight, non-root Docker container image (`repo.strolch.li/docker/chronivaro:latest`) packaging the standalone application with Eclipse Temurin OpenJDK JRE 25.

#### 2.2.1 Building and Pushing the Docker Image (Maintainers)

To build and tag the Docker image locally:

```bash
# The application is packaged automatically; tests are skipped by default
./build-docker-image.sh

# Run tests during the application build
./build-docker-image.sh -t
```

To build and push the image to the remote registry (`repo.strolch.li`), optionally running tests with `-t`:

```bash
./build-and-push-docker.sh
./build-and-push-docker.sh -t
```

Or manually using custom options:

```bash
./build-docker-image.sh -p -c -r repo.strolch.li
```

- `-p`: Push to Docker image registry
- `-c`: Clean up local tags after successful push
- `-r <registry>`: Target registry host (default: `repo.strolch.li`)
- `-t`: Run tests during the automatic Maven package build (tests are skipped by default)

The Maven project version must be numeric `MAJOR.MINOR.PATCH`, optionally followed by `-SNAPSHOT`. Every push includes
three version tags: major, minor, and full patch version. For example, `1.2.3` is pushed as `1`, `1.2`, and `1.2.3`;
`1.2.3-SNAPSHOT` is pushed as `1-SNAPSHOT`, `1.2-SNAPSHOT`, and `1.2.3-SNAPSHOT`. Builds from the `develop` branch are
also pushed as `develop`. Only release versions are pushed as `latest`.

#### 2.2.2 Pulling the Docker Image

Users and operators can pull the prebuilt image from the registry:

```bash
docker pull repo.strolch.li/docker/chronivaro:latest
```

#### 2.2.3 Strolch Runtime Requirement & Architecture

The Chronivaro Docker image (`repo.strolch.li/docker/chronivaro:latest`) packages only the application binaries and the embedded runtime (`chronivaro.jar`). It does not bundle environment-specific configurations or initial tenant model state.

When Docker launches the container, it mounts `./runtime` from the host to `/chronivaro-runtime` inside the container. If `./runtime` is empty or uninitialized, the Strolch agent cannot locate `StrolchConfiguration.xml` during bootstrapping and the application container will fail immediately on startup.

##### Why Chronivaro Requires an External Runtime:
1. **Separation of Binary and Configuration**: The container image remains generic, immutable, and stateless across all deployments while environment configurations (e.g., logging levels, realm providers, thread pools) are configured per deployment.
2. **Security & Secret Isolation**: Administrative credentials in `PrivilegeUsers.xml` are not baked into public image layers.
3. **Data Persistence Across Container Restarts**: In file-based persistence mode, Strolch loads and commits domain elements into `runtime/data/Model.xml`. Mounting the runtime directory ensures all work entries, employee profiles, vacation accounts, and session tokens (`runtime/temp/sessions.dat`) persist across container updates and restarts.

##### Required Strolch Runtime Directory Layout:

```text
chronivaro/
├── docker-compose.yml (or compose.yaml)
├── logs/                              # Mounted to /chronivaro-logs for log files
└── runtime/
    ├── config/
    │   ├── PrivilegeConfig.xml        # Privilege configuration and hashing parameters
    │   ├── PrivilegeRoles.xml         # Role-to-privilege mappings
    │   ├── PrivilegeUsers.xml         # User accounts and credentials
    │   ├── StrolchConfiguration.xml   # Core agent & realm configuration
    │   ├── StrolchPolicies.xml        # Policy definitions (break & holiday policies)
    │   └── logback.xml                # Custom Logback logging configuration
    ├── data/
    │   ├── templates.xml              # Resource and Order element schema definitions
    │   └── Model.xml                  # Initial tenant master data and domain entities
    └── temp/                          # Runtime temporary cache and session tokens
```

#### 2.2.4 Step-by-Step Runtime Preparation Guide

Before running `docker compose up -d`, prepare the runtime directory on the host:

1. **Option A: Unpack Prebuilt Runtime Archive (`runtime.tar.gz`)**:
   If you have generated or obtained `runtime.tar.gz`, simply extract it:
   ```bash
   mkdir -p chronivaro && cd chronivaro
   tar -xzvf /path/to/runtime.tar.gz
   mkdir -p logs
   ```
   This creates a clean `runtime/` directory containing all configuration and data files with filtered user accounts (`admin` and `SYSTEM` users only).

2. **Option B: Manual Runtime Directory Setup**:
   ```bash
   mkdir -p chronivaro/{logs,runtime/{config,data,temp}}
   cd chronivaro
   ```
   Copy the seed configuration and data files from the Chronivaro repository (`Chronivaro/runtime/`) into `./runtime/`:
   - Copy `runtime/config/*` to `./runtime/config/`
   - Copy `runtime/data/*` to `./runtime/data/`

3. **Configure Authentication & User Challenge Handler**:
   Chronivaro configures `ch.eitchnet.chronivaro.core.ChronivaroUserChallengeHandler` in `./runtime/config/PrivilegeConfig.xml` for registration challenges and password reset codes. It routes the localized challenge message through the notification email channel:
    ```xml
    <UserChallengeHandler class="ch.eitchnet.chronivaro.core.ChronivaroUserChallengeHandler"/>
    ```

4. **Configure Mail Delivery (Strolch MailHandler)**:
   The notification email channel and account challenge handler use the configured `MailHandler` component defined in `runtime/config/StrolchConfiguration.xml`.
   
   - **Development & Testing (`SimulatedMailHandler`)**:
     In the development environment profile (`dev`), Chronivaro uses `SimulatedMailHandler`. Outgoing emails (including workflow notices, registration links, and password reset challenges) are printed directly to the system logs, allowing quick local testing without an external mail server.
   
   - **Production Deployment (`SmtpMailHandler`)**:
     For production environments, configure real SMTP delivery by switching the implementation class to `SmtpMailHandler` and updating the mail server credentials in `runtime/config/StrolchConfiguration.xml`. **No changes are required in `PrivilegeConfig.xml`**.

   ```xml
   <Component>
       <name>MailHandler</name>
       <api>li.strolch.handler.mail.MailHandler</api>
       <!-- For production SMTP: -->
       <!-- <impl>li.strolch.handler.mail.SmtpMailHandler</impl> -->
       <!-- For local development / simulation: -->
       <impl>li.strolch.handler.mail.SimulatedMailHandler</impl>
       <Properties>
           <fromAddr>Chronivaro &lt;sender@example.ch&gt;</fromAddr>
           <username>sender@example.ch</username>
           <password>XXX</password>
           <auth>true</auth>
           <startTls>true</startTls>
           <host>smtp.gmail.com</host>
           <port>587</port>
           <sign>false</sign>
           <!-- Optional PGP signing key (must exist in runtime/config/ if sign=true) -->
           <signingKey>sender@example.ch.key</signingKey>
           <signingKeyPassword>myKeyPassword</signingKeyPassword>
           <encrypt>false</encrypt>
           <!-- Optional comma-separated list of recipient PGP public keys in runtime/config/ if encrypt=true -->
           <recipientPublicKeys>eitch@eitchnet.ch.asc</recipientPublicKeys>
       </Properties>
   </Component>
   ```

   **MailHandler Configuration Parameters**:
   - `fromAddr`: The sender address displayed on outgoing emails (e.g., `Chronivaro <sender@example.ch>`).
   - `username`: The SMTP username / email address used for server authentication.
   - `password`: The SMTP password or application token.
   - `auth`: `true` to authenticate with `username` and `password`; `false` if the SMTP server allows unauthenticated relaying.
   - `startTls`: `true` to enable TLS via STARTTLS (standard on port 587).
   - `host`: The SMTP server hostname or IP (e.g., `smtp.gmail.com`, `mail.company.ch`).
   - `port`: The SMTP server port (typically `587` for STARTTLS or `465` for SMTPS).
   - `sign`: `true` to cryptographically sign outgoing emails using PGP.
   - `signingKey`: The file name of the PGP private key in `runtime/config/` (required if `sign` is `true`).
   - `signingKeyPassword`: The passphrase for the PGP private key.
   - `encrypt`: `true` to encrypt outgoing emails using recipient PGP public keys.
   - `recipientPublicKeys`: Comma-separated list of PGP public key files stored in `runtime/config/`.

5. **Adjust Directory Ownership & Permissions**:
   The Docker container runs as a non-root user (`UID 1000` / `GID 1000` by default). Ensure the runtime and log directories are readable and writable by this user:
   ```bash
   chmod -R 775 runtime/ logs/
   chown -R 1000:1000 runtime/ logs/
   ```

#### 2.2.5 Starting Chronivaro with Docker Compose

Place the `docker-compose.yml` (or `compose.yaml`) file in your `chronivaro` directory:

```yaml
services:
  app:
    image: repo.strolch.li/docker/chronivaro:latest
    container_name: chronivaro
    hostname: app
    ports:
      - 127.0.0.1:8080:8080
    user: "${UID:-1000}:${GID:-1000}"
    environment:
      - TZ=Europe/Zurich
      - STROLCH_ENVIRONMENT=dev
      - PORT=8080
    volumes:
      - ./runtime:/chronivaro-runtime
      - ./logs:/chronivaro-logs
    restart: unless-stopped
```

Start the application daemon:

```bash
docker compose up -d
```

Follow the startup logs:

```bash
docker compose logs -f
```

The application will bootstrap the Strolch agent from `/chronivaro-runtime` and be available at `http://localhost:8080` (or the configured host port).

To stop the container:

```bash
docker compose down
```

To update to a newer image version:

```bash
docker compose pull
docker compose up -d
```

#### 2.2.6 Local Development with Docker Compose

For developers building the image from local source:

```bash
# Build the application JAR
mvn clean package -DskipTests

# Start the local development container
docker compose -f docker-compose-dev.yml up --build
```

---

### 2.3 Release & Publishing Management (GitHub & Mastodon)

Chronivaro provides a centralized release automation script (`release.sh`) in the repository root. It streamlines version tagging, packaging, checksum verification, GitHub Releases publishing, and Mastodon announcements.

#### 2.3.1 Capabilities
- **Automated Version Management**:
  - Automatically updates `pom.xml` across all reactor modules to the release version (e.g. `0.1.0`) and commits prior to packaging.
  - After publishing the release, automatically increments the minor version in `pom.xml` to the next development snapshot (e.g. `0.2.0-SNAPSHOT`), commits, and pushes the new development version to the git branch.
- **Artifact Packaging**: Packages the standalone application distribution archive (`chronivaro-<version>.tar.gz` containing `chronivaro.jar` and `lib/`) and generates a clean, sanitized runtime distribution tarball (`runtime-<version>.tar.gz`).
- **Checksum Generation**: Automatically generates `SHA256SUMS.txt` for all release binaries.
- **GPG Signing**: Signs all release artifacts (`.jar`, `.tar.gz`, and `SHA256SUMS.txt`) with GPG detached ASCII-armored signatures (`.asc`) using the default (or configured) GPG key.
- **Signed Git Tagging**: Creates GPG-signed and annotated Git tags (`git tag -s -m <version>`) representing the exact release version.
- **Changelog / Release Notes Generation**:
  - For version `0.1.0` (initial MVP release), automatically formats a comprehensive feature breakdown.
  - For subsequent releases, automatically extracts Git commit history since the previous release tag.
  - Supports passing a custom changelog markdown file via `-c / --changelog`.
- **GitHub Release Integration**: Publishes the release and uploads binary assets using GitHub CLI (`gh`) or GitHub REST API (`GITHUB_TOKEN`).
- **Mastodon Announcement Hook**: Automatically posts a formatted release announcement to a configured Mastodon instance.
- **Simulation / Dry-Run Mode**: Allows previewing exact release notes, binary assets, checksums, Maven version transitions, GitHub API actions, and Mastodon toots without performing real network operations or modifying Git repository state.

#### 2.3.2 Usage & Commands

```bash
# 1. Preview release in simulation mode (dry-run):
./release.sh --simulate

# 2. Preview simulation with Mastodon announcement hook:
./release.sh --simulate --mastodon --mastodon-instance mastodon.social --mastodon-token $MASTODON_TOKEN

# 3. Perform official release with Maven build:
./release.sh -v 0.1.0 -b

# 4. Perform official release with custom next snapshot version:
./release.sh -v 0.1.0 -n 0.2.0-SNAPSHOT -b

# 5. Perform official release and publish announcement to Mastodon:
./release.sh -v 0.1.0 -b -m
```

#### 2.3.3 Configuration Parameters & Environment Variables

| Variable / Flag | Description | Default |
|---|---|---|
| `-v, --version <version>` | Release version number | Extracted from `pom.xml` |
| `-n, --next-version <ver>` | Next development version | Auto-incremented minor snapshot (`X.Y+1.0-SNAPSHOT`) |
| `-t, --tag <tag>` | Git tag name | `v<version>` |
| `-s, --simulate` | Dry-run simulation mode | `false` |
| `-b, --build` | Trigger `mvn clean package -DskipTests` | `false` |
| `--gpg-key <key-id>` | GPG key ID/email for signing tags and assets | Default GPG key |
| `-m, --mastodon` | Enable Mastodon announcement | Auto if credentials provided |
| `GITHUB_TOKEN` | GitHub Personal Access Token | Required if `gh` CLI not logged in |
| `GPG_KEY` / `GPG_KEY_ID` | GPG key ID/email for signing tags and assets | Default GPG key |
| `MASTODON_INSTANCE` | Mastodon instance host (e.g., `mastodon.social`) | — |
| `MASTODON_ACCESS_TOKEN` | Mastodon API bearer token | — |
| `MASTODON_VISIBILITY` | Toot visibility (`public`, `unlisted`, `private`) | `public` |

##### Environment Configuration File
The release script automatically loads credentials and environment variables from the file `${HOME}/.config/chronivaro/release.env` if present. No other environment files are loaded.

Example `${HOME}/.config/chronivaro/release.env`:
```bash
# GitHub Release Configuration
GITHUB_TOKEN="ghp_xxxxxxxxxxxxxxxxxxxx"

# Mastodon Announcement Hook Configuration
MASTODON_INSTANCE="mastodon.social"
MASTODON_ACCESS_TOKEN="xxxxxxxxxxxxxxxxxxxx"
MASTODON_VISIBILITY="public"
```

---

### 2.4 Upgrading & Runtime Migration

When deploying a newer version of Chronivaro, existing installations often require incremental updates to the `runtime/` configuration and data templates:
- **`runtime/config/PrivilegeRoles.xml`**: Access rights for newly added Strolch services, searches, and operations.
- **`runtime/data/Templates.xml`**: Schema definitions for new resource types, order types, or parameter additions on existing templates.
- **`runtime/data/Model.xml`**: Global configuration parameters or default master data objects.

To simplify migration without overwriting tenant-specific configurations, user accounts (`PrivilegeUsers.xml`), or runtime persistence databases (`runtime/data/dbStore/`), Chronivaro releases include unified diff patch files.

#### 2.4.1 Release Upgrade Artifacts
Each GitHub release provides:
1. `runtime-upgrade-<prev_tag>-to-<new_tag>.patch`: Standard unified diff patch representing changes to `runtime/`.
2. `runtime-upgrade-<prev_tag>-to-<new_tag>.patch.asc`: GPG ASCII-armored detached signature.
3. `RELEASE_NOTES.md`: Human-readable summary of changed runtime files with embedded diff blocks.

#### 2.4.2 Upgrading a Standalone (Systemd) Installation

1. **Create a Backup**:
   ```bash
   sudo systemctl stop chronivaro
   tar -czf /opt/chronivaro-backup-$(date +%Y%m%d%H%M%S).tar.gz -C /opt chronivaro
   ```

2. **Download New Release & Patch**:
   ```bash
   cd /opt/chronivaro
   wget https://github.com/eitch/Chronivaro/releases/download/v0.3.0/chronivaro-0.3.0.tar.gz
   wget https://github.com/eitch/Chronivaro/releases/download/v0.3.0/runtime-upgrade-v0.2.0-to-v0.3.0.patch
   wget https://github.com/eitch/Chronivaro/releases/download/v0.3.0/SHA256SUMS.txt
   sha256sum --check SHA256SUMS.txt
   ```

3. **Dry-Run and Apply the Patch**:
   ```bash
   # Dry-run patch check
   patch --dry-run -p1 < runtime-upgrade-v0.2.0-to-v0.3.0.patch

   # Apply patch to runtime/
   patch -p1 < runtime-upgrade-v0.2.0-to-v0.3.0.patch
   ```

4. **Extract Updated Binaries & Start Service**:
   ```bash
   tar -xzf chronivaro-0.3.0.tar.gz
   sudo systemctl start chronivaro
   sudo systemctl status chronivaro
   ```

#### 2.4.3 Upgrading a Docker Deployment

1. **Stop Container & Backup Runtime Directory**:
   ```bash
   docker compose down
   tar -czf "runtime-backup-$(date +%Y%m%d%H%M%S).tar.gz" runtime/
   ```

2. **Apply Upgrade Patch**:
   ```bash
   # Test and apply the patch to the mounted host runtime directory
   patch --dry-run -p1 < runtime-upgrade-v0.2.0-to-v0.3.0.patch
   patch -p1 < runtime-upgrade-v0.2.0-to-v0.3.0.patch
   ```

3. **Pull New Docker Image & Restart**:
   Update the image tag in `docker-compose.yml` (e.g. `repo.strolch.li/docker/chronivaro:0.3.0`) and launch:
   ```bash
   docker compose pull
   docker compose up -d
   docker compose logs -f
   ```

#### 2.4.4 Generating Upgrade Instructions Manually
Administrators or developers can generate migration notes and diffs between any two arbitrary revisions using `generate-upgrade-instructions.sh`:

```bash
# Display upgrade diff and instructions between v0.2.0 and HEAD
./generate-upgrade-instructions.sh -f v0.2.0 -t HEAD

# Export to a markdown file
./generate-upgrade-instructions.sh -f v0.2.0 -t v0.3.0 -o UPGRADE.md
```

### 2.5 Browser Sessions and Optional OpenID Connect

Browser login now uses HttpOnly cookie sessions and exact-origin CSRF validation. OIDC remains disabled unless explicitly
configured. Before enabling it, configure the public origin and trusted TLS proxy, register both provider callback URLs,
and perform the one-time Strolch privilege XML upgrade only after a verified backup and a single-writer shutdown.

Follow the complete [OpenID Connect and browser-session guide](OPENID_CONNECT.md) for secret injection, exact callbacks,
proxy and log redaction, local-only logout, linking/session revocation, XML rollback, reservation recovery, and the
single-instance limit.

---

## 3. Initial System Access & Tenant Onboarding

After starting Chronivaro for the first time, perform initial administrator setup and prepare the tenant before onboarding employees.

### 3.1 First Administrator Login & Password Security

1. **Access the Web Interface**:
   Open a web browser and navigate to `http://localhost:8080` (or your configured host and port).
2. **Login with Default Administrator Credentials**:
   - **Username**: `admin`
   - **Password**: `admin`
3. **Immediately Change the Administrator Password**:
   - For security, never leave default credentials active in any environment.
   - Click on the user profile dropdown in the header and select **Change Password** (or manage credentials via User Administration).
   - Enter the current password (`admin`) and set a strong, unique administrative password.

### 3.2 Prerequisites Checklist Before First Employee Login

Before a new employee can log in and start tracking time, the administrator or HR manager must ensure foundational master data and the employee profile are configured:

1. **Verify Global Configuration & Absence Types**:
   - Verify global tenant parameters under Administration (e.g., standard weekly target hours, default annual vacation entitlement, and tenant language).
   - Ensure standard absence types (`VACATION`, `ILLNESS`, `ACCIDENT`, `MILITARY_CIVIL_DEFENSE`, etc.) are active.
2. **Configure Locations & Holiday Calendars**:
   - Create or verify company locations (e.g., Zurich HQ).
   - Ensure the associated holiday calendar is configured so public holidays are credited against daily target hours.
3. **Configure Teams**:
   - Create organizational teams (e.g., Engineering, Marketing, Administration).
   - Assign designated supervisors or team leads responsible for approving time entries, period closures, and absence requests.
4. **Define Employment Schedule Templates**:
   - Create or select an employment schedule template (e.g., *Standard Monday–Friday 8h / 40h week*, or part-time models like 80% / 50%).
   - These templates define daily target minutes (Monday through Sunday) and work pensum.
5. **Create the Employee Profile & Link User Account**:
   - Navigate to **Administration -> Employees** and create the employee record.
   - Enter personal details (Firstname, Lastname, Email, Join Date, and desired Username).
   - Assign the employee to their **Primary Team**, **Location**, and **Employment Schedule Template**.
   - Saving the employee automatically creates the linked Strolch user account (with `Employee` and `ModelAccessor` roles, without a pre-set password), initializes their employment schedule version, and calculates their initial pro-rated vacation entitlement for the calendar year.
6. **Initiate Employee Registration**:
   - In **Administration -> Employees**, click on **Actions -> Register** for the newly created employee.
   - This triggers the registration process (`POST /rest/chronivaro/v1/employees/{id}/register`) and issues a registration challenge code for the user account.

### 3.3 Employee Registration Completion & First Login

Once registration is initiated:
1. **Complete Registration**:
   - The employee accesses the registration form (via the registration link or navigation to the complete registration view: `http://localhost:8080/#complete-registration?username=<username>&challenge=<challenge>`).
   - The employee enters their username, challenge code, and sets their personal secure password.
2. **Login & Start Time Tracking**:
   - The employee logs in at `http://localhost:8080` with their username and newly created password.
   - The employee can immediately:
     - Start and stop the real-time timer on the dashboard.
     - Record and edit manual work blocks and break intervals.
     - View live daily and monthly target vs. actual time balances.
     - Submit absence requests (e.g., vacation days) for supervisor approval.

### 3.4 Vacation Entitlements and Cross-Year Requests

- Chronivaro creates any missing entitlement entries for the current and following calendar years when the application starts and daily at 01:00 Europe/Zurich. Existing entitlement entries are left unchanged; the job also fills gaps after a deployment or restart.
- A `VACATION` absence may span 31 December. Vacation minutes are calculated using the employee's schedule and holiday calendar, then charged to the corresponding calendar-year accounts.
- If the request exceeds the balance in an earlier year, the approver can confirm use of the following year's credited entitlement. The approval queue shows the amount and account year before confirmation. Approval is blocked if a required future-year entitlement is missing or the remaining credited balance is insufficient.
- Directly approved absences cannot silently borrow from a future year; submit the request for approval instead. Cancelling an approved cross-year absence refunds each year's account separately.
- The following year's carry-over reflects the preceding year's actual remaining balance, including approved usage booked after an earlier carry-over snapshot.

---

## 4. Health Checks & Monitoring

Chronivaro exposes standard unauthenticated system probes:

### 4.1 Liveness Probe (`GET /rest/chronivaro/v1/system/health`)

Verifies that the HTTP server and Strolch agent are active:

```json
{
  "status": "UP",
  "agentState": "RUNNING",
  "uptimeMs": 3600120,
  "timestamp": "2026-08-19T13:30:00.000+02:00"
}
```

### 4.2 Readiness Probe (`GET /rest/chronivaro/v1/system/readiness`)

Verifies that domain realms are loaded and ready to serve user requests:

```json
{
  "status": "READY",
  "agentState": "RUNNING",
  "activeRealms": ["strolch"],
  "timestamp": "2026-08-19T13:30:00.000+02:00"
}
```
*HTTP Status 200 is returned when ready; 503 SERVICE_UNAVAILABLE is returned when starting up or shutting down.*

### 4.3 System Metrics (`GET /rest/chronivaro/v1/system/metrics`)

Returns runtime memory, thread pool, and CPU telemetry:

```json
{
  "heapUsedBytes": 134217728,
  "heapMaxBytes": 2147483648,
  "heapFreeBytes": 402653184,
  "nonHeapUsedBytes": 67108864,
  "activeThreads": 28,
  "peakThreadCount": 35,
  "totalStartedThreadCount": 94,
  "availableProcessors": 8,
  "systemLoadAverage": 1.25,
  "uptimeMs": 3600120,
  "timestamp": "2026-08-19T13:30:00.000+02:00"
}
```

### 4.4 Personal Access Tokens (PAT) Integration & Verification

Users and external tools can authenticate against Chronivaro using Personal Access Tokens (PAT):

1. **Header Format**:
   ```http
   Authorization: Bearer <tokenId>:<tokenSecret>
   ```
2. **Preset Profiles**:
   - `DESKTOP_TIMER`: Timer control and summary status.
   - `READ_ONLY_TIMES`: Read-only queries for times, summaries, and presence.
   - `FULL_PERSONAL`: Full personal account permissions.
3. **Command-Line Smoke Test with cURL**:
   ```bash
   # Get live timer & balance status
   curl -s -X GET "http://localhost:8080/rest/chronivaro/v1/me/timer/status" \
     -H "Authorization: Bearer ${PAT_TOKEN}" | jq .

   # Start the timer
   curl -s -X POST "http://localhost:8080/rest/chronivaro/v1/me/timer/start" \
     -H "Authorization: Bearer ${PAT_TOKEN}" \
     -H "Content-Type: application/json" \
     -d '{"workingLocation": "OFFICE", "comment": "Started working"}'

   # Stop the timer
   curl -s -X POST "http://localhost:8080/rest/chronivaro/v1/me/timer/stop" \
     -H "Authorization: Bearer ${PAT_TOKEN}" \
     -H "Content-Type: application/json" \
     -d '{"comment": "Break"}'
   ```

---

## 5. Structured Logging & Distributed Tracing

Chronivaro attaches a correlation ID to every request through `CorrelationIdFilter` and Logback MDC:

- **MDC Key**: `correlationId`
- **HTTP Header**: `X-Correlation-Id`
- **Pattern**: `%d{yyyy-MM-dd HH:mm:ss.SSS} [%thread] [corrId=%X{correlationId:-NONE}] %-5level %logger{36} - %msg%n`

### 5.1 Configuring File Logging & Logback Reloading

Strolch provides dynamic log reconfiguration via:
```java
LoggingLoader.reloadLogging(this.configPathF);
```
When bootstrapping the Strolch agent (or reloading configuration), Strolch checks for the presence of `logback.xml` in the runtime configuration directory (`runtime/config/logback.xml`). If present, the Logback `LoggerContext` is dynamically reloaded using this configuration.

### 5.2 Standard Log Directory & Docker Mount Point

By default, Docker containers provide `/chronivaro-logs` as the standard mount point for persistent application logs. 

To configure file logging with daily rotation, include `runtime/config/logback.xml`:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<configuration>
    <appender name="STDOUT" class="ch.qos.logback.core.ConsoleAppender">
        <encoder>
            <pattern>%d{yyyy-MM-dd HH:mm:ss.SSS} [%thread] [corrId=%X{correlationId:-NONE}] %-5level %logger{36} - %msg%n</pattern>
        </encoder>
    </appender>

    <appender name="FILE" class="ch.qos.logback.core.rolling.RollingFileAppender">
        <file>${LOG_DIR:-/chronivaro-logs}/chronivaro.log</file>
        <rollingPolicy class="ch.qos.logback.core.rolling.TimeBasedRollingPolicy">
            <fileNamePattern>${LOG_DIR:-/chronivaro-logs}/chronivaro.%d{yyyy-MM-dd}.log.gz</fileNamePattern>
            <maxHistory>30</maxHistory>
            <totalSizeCap>1GB</totalSizeCap>
        </rollingPolicy>
        <encoder>
            <pattern>%d{yyyy-MM-dd HH:mm:ss.SSS} [%thread] [corrId=%X{correlationId:-NONE}] %-5level %logger{36} - %msg%n</pattern>
        </encoder>
    </appender>

    <root level="INFO">
        <appender-ref ref="STDOUT" />
        <appender-ref ref="FILE" />
    </root>
</configuration>
```

In your `docker-compose.yml`, mount a host directory (e.g. `./logs`) to `/chronivaro-logs`:

```yaml
    volumes:
      - ./runtime:/chronivaro-runtime
      - ./logs:/chronivaro-logs
```

### Error Response Format

All REST error responses return standardized JSON error objects:

```json
{
  "error": "BAD_REQUEST",
  "message": "Start time cannot be after end time",
  "details": [
    {
      "field": "endTime",
      "code": "INVALID_CHRONOLOGY"
    }
  ]
}
```

---

## 6. Performance Benchmarks & SLAs

Chronivaro is engineered for low latency:

| Operation | Target Response Time (SLA) | Tested Performance |
|---|---|---|
| Daily Summary Calculation | `< 500 ms` | `~15 ms` |
| Monthly Employee Summary | `< 2000 ms` | `~45 ms` |
| Team Monthly Report (100 Employees) | `< 5000 ms` | `~120 ms` |
| Presence Status Overview | `< 500 ms` | `~10 ms` |
| RFC 4180 CSV Stream Export | `< 2000 ms` | `~35 ms` |

Server-side pagination (`offset` and `limit`) prevents unbounded memory allocations on large query volumes.

---

## 7. Data Privacy, Retention & Compliance

### 7.1 Role-Based Access Scoping

- **Medical & Sickness Privacy**: Sickness absence reasons and doctor's certificates are masked from team peers and visible exclusively to HR and direct supervisors.
- **Presence Abstract Status**: Unprivileged users querying `/presence` see binary working/absent states rather than sensitive absence categories.

### 7.2 Period Freezing & Tamper Prevention

- Once a monthly period is approved and locked by HR/Administrator (`STATE_LOCKED`), work entries and absences falling into that month cannot be added, edited, or deleted without formal supervisor reopening with mandatory audit justification.

### 7.3 Audit Log Immutability

- Every lifecycle change (timer start/stop, work entry edit, absence approval/rejection, period submission, config update) produces an append-only audit trail accessible under `/rest/chronivaro/v1/admin/audit-logs`.

### 7.4 Workflow Notifications

- Absence and time-period submission notices go only to enabled HR/administrator users and supervisors whose team scope covers the employee. Approval, rejection, and period-reopening notices go to the linked employee account; drafts do not produce notifications, and directly approved absences notify only the employee.
- The email content is intentionally limited to the employee name and relevant dates or period. Absence types, comments, and rejection reasons are never included. Disabled users and the acting user are omitted; the email channel skips invalid or missing addresses and deduplicates shared addresses.
- The bundled `agent` role includes read access to privilege groups so role-based recipients can be resolved. If you replace `PrivilegeRoles.xml` with a custom role set, retain `PrivilegeGetGroup` for the system `agent` user; direct user roles remain usable if group lookup is denied.
- The email channel calls the configured Strolch `MailHandler`, so `SimulatedMailHandler` remains suitable for development and `SmtpMailHandler` configuration applies in production. Additional `NotificationChannel` implementations can be discovered with Java `ServiceLoader`; package the provider class names in `META-INF/services/ch.eitchnet.chronivaro.core.notification.NotificationChannel`. Channels can address users by recipient ID and override `recipientKey` to filter or deduplicate their own destinations. Account challenge notifications contain registration or password-reset tokens, so custom channels must protect them or decline the `account.challenge` type.
- Notifications are dispatched only after the workflow transaction closes successfully. Mail delivery is asynchronous and best-effort: a channel failure does not roll back the committed workflow, and there is no durable queue or automatic retry after process shutdown or mail-server failure.

---

## 8. Backup & Disaster Recovery

1. **Strolch Runtime State**:
   - For file-based persistence: Regularly back up the `runtime/data/` directory.
   - For PostgreSQL persistence: Execute scheduled `pg_dump` of the configured Strolch schema.
2. **Configuration Files**:
   - Maintain version control for `runtime/config/StrolchConfiguration.xml`, `PrivilegeRoles.xml`, `PrivilegeUsers.xml`, and `Templates.xml`.
3. **Session State**:
   - Session tokens are maintained in-memory and persisted across graceful restarts in `runtime/temp/sessions.dat`.
