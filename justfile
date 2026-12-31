set shell := ["bash", "-uc"]
set dotenv-load
set positional-arguments

# Project layout
project_dir := justfile_directory()
server_dir := project_dir + "/master-server"
foundry_dir := project_dir + "/master-foundry"
compose_file := server_dir + "/docker-compose.yml"

# Toolchain / environment overrides (can also be set in .env)
java_home := env_var_or_default("GM_JAVA_HOME", home_directory() + "/.jdks/corretto-21.0.5")
foundry_app := env_var_or_default("FOUNDRY_DIR", home_directory() + "/app/FoundryVTT-12.343")
foundry_data := env_var_or_default("FOUNDRY_DATA", home_directory() + "/.local/share/FoundryVTT")
node_bin := env_var_or_default("FOUNDRY_NODE", "node")
foundry_module := foundry_data + "/Data/modules/ai-gm"
server_url := env_var_or_default("GM_SERVER_URL", "http://localhost:8080")

# ── Discoverability ────────────────────────────────────────────────────────

# List available recipes.
default:
    @{{ just_executable() }} --list

# Check required tools, Java, Foundry paths and environment variables.
doctor:
    #!/usr/bin/env bash
    set -uo pipefail
    failures=0

    require() {
        if command -v "$1" >/dev/null 2>&1; then
            printf 'ok   %-10s %s\n' "$1" "$(command -v "$1")"
        else
            printf 'MISS %-10s not found\n' "$1"
            failures=$((failures + 1))
        fi
    }

    echo "== Tools =="
    require node
    require npm
    require docker
    require curl
    require jq
    require tmux

    echo
    echo "== Java 21 =="
    if [ -x "{{ java_home }}/bin/java" ]; then
        echo "ok   GM_JAVA_HOME={{ java_home }}"
        "{{ java_home }}/bin/java" -version 2>&1 | head -1
    else
        echo "MISS Java 21 at {{ java_home }} (set GM_JAVA_HOME)"
        failures=$((failures + 1))
    fi

    echo
    echo "== Docker =="
    if docker info >/dev/null 2>&1; then
        echo "ok   docker daemon"
    else
        echo "MISS docker daemon is not running"
        failures=$((failures + 1))
    fi

    echo
    echo "== Foundry =="
    if [ -f "{{ foundry_app }}/resources/app/main.js" ]; then
        echo "ok   Foundry installation: {{ foundry_app }}"
        if [ -f "{{ foundry_app }}/resources/app/package.json" ]; then
            generation=$(jq -r '.release.generation // "?"' "{{ foundry_app }}/resources/app/package.json")
            required_node=$(jq -r '.engines.node // "?"' "{{ foundry_app }}/resources/app/package.json")
            echo "     generation=$generation required-node=$required_node"
        fi
    else
        echo "WARN Foundry installation not found at {{ foundry_app }} (set FOUNDRY_DIR)"
    fi
    if [ -d "{{ foundry_data }}" ]; then
        echo "ok   Foundry data: {{ foundry_data }}"
    else
        echo "WARN Foundry data directory not found at {{ foundry_data }} (set FOUNDRY_DATA)"
    fi
    if command -v "{{ node_bin }}" >/dev/null 2>&1; then
        echo "ok   FOUNDRY_NODE={{ node_bin }} ($("{{ node_bin }}" --version))"
    else
        echo "MISS Node for Foundry at {{ node_bin }} (set FOUNDRY_NODE)"
        failures=$((failures + 1))
    fi
    if [[ "${generation:-}" =~ ^[0-9]+$ ]] && [ "$generation" -ge 14 ]; then
        node_major=$("{{ node_bin }}" --version 2>/dev/null | sed 's/^v//; s/\..*//' || echo 0)
        if [ "${node_major:-0}" -lt 24 ]; then
            echo "MISS Foundry generation $generation requires Node >= 24, but FOUNDRY_NODE is $node_major"
            failures=$((failures + 1))
        fi
    fi

    echo
    echo "== Environment =="
    if [ -f "{{ project_dir }}/.env" ]; then
        echo "ok   .env"
    else
        echo "WARN .env is missing (run: just init)"
    fi
    if [ -n "${OPENAI_API_KEY:-}" ]; then
        echo "ok   OPENAI_API_KEY is set"
    else
        echo "WARN OPENAI_API_KEY is not set (AI endpoints will fail)"
    fi
    if [ -n "${GM_PROJECT:-}" ] || [ -n "${GM_PROJECT_ID:-}" ]; then
        echo "ok   OpenAI project ID is set"
    else
        echo "WARN GM_PROJECT is not set (the server maps it to GM-PROJECT)"
    fi

    exit "$failures"

# Create .env from .env.example and install Foundry dependencies.
init:
    #!/usr/bin/env bash
    set -euo pipefail
    cd "{{ project_dir }}"
    if [ -f .env ]; then
        echo ".env already exists; leaving it untouched."
    else
        cp .env.example .env
        echo "Created .env from .env.example — add your API keys."
    fi
    if [ ! -d "{{ foundry_dir }}/node_modules" ]; then
        (cd "{{ foundry_dir }}" && npm install)
    else
        echo "Foundry dependencies already installed."
    fi

# First-time setup: create .env, install Foundry deps and build the server.
setup: init server-build

# ── Infrastructure (PostgreSQL / OpenSearch) ──────────────────────────────

# Start PostgreSQL, OpenSearch and Dashboards (not Whisper/Piper: only voice needs them).
infra-up:
    #!/usr/bin/env bash
    set -euo pipefail
    docker compose -f "{{ compose_file }}" up -d postgres opensearch opensearch-dashboards

    echo "Waiting for PostgreSQL..."
    pg_ready=0
    for _ in $(seq 1 60); do
        if docker compose -f "{{ compose_file }}" exec -T postgres \
                pg_isready -U gamemaster -d gamemaster >/dev/null 2>&1; then
            echo "PostgreSQL is ready."
            pg_ready=1
            break
        fi
        sleep 1
    done
    if [ "$pg_ready" -ne 1 ]; then
        echo "PostgreSQL did not become ready in 60s." >&2
        docker compose -f "{{ compose_file }}" ps >&2
        exit 1
    fi

    echo "Waiting for OpenSearch..."
    for _ in $(seq 1 120); do
        if curl -fsS http://localhost:9200 >/dev/null 2>&1; then
            echo "OpenSearch is ready."
            exit 0
        fi
        sleep 1
    done

    echo "OpenSearch did not become ready in 120s." >&2
    docker compose -f "{{ compose_file }}" ps >&2
    exit 1

# Stop infrastructure containers, keeping their volumes.
infra-down:
    @docker compose -f "{{ compose_file }}" down

# Stop infrastructure and DELETE PostgreSQL/OpenSearch data volumes.
infra-reset:
    #!/usr/bin/env bash
    set -euo pipefail
    read -r -p "This deletes PostgreSQL/OpenSearch volumes. Continue? [y/N] " answer
    if [[ ! "$answer" =~ ^[Yy]$ ]]; then
        echo "Cancelled."
        exit 1
    fi
    docker compose -f "{{ compose_file }}" down -v

# Show infrastructure container status.
infra-status:
    @docker compose -f "{{ compose_file }}" ps

# Follow infrastructure logs.
infra-logs:
    @docker compose -f "{{ compose_file }}" logs -f --tail=200

# Create the legacy OpenSearch indices used by the server.
opensearch-indices:
    @bash "{{ server_dir }}/setup-opensearch-indices.sh"

# Show OpenSearch cluster health.
os-health:
    @curl -fsS "http://localhost:9200/_cluster/health?pretty"

# List OpenSearch indices.
os-indices:
    @curl -fsS "http://localhost:9200/_cat/indices?v"

# Open a psql shell in the PostgreSQL container.
db-shell:
    @docker compose -f "{{ compose_file }}" exec postgres psql -U gamemaster -d gamemaster

# ── Server ────────────────────────────────────────────────────────────────

# Validate that the configured Java 21 toolchain exists (internal helper).
_check-java:
    #!/usr/bin/env bash
    set -euo pipefail
    if [ ! -x "{{ java_home }}/bin/java" ]; then
        echo "Java 21 not found at {{ java_home }} (set GM_JAVA_HOME)" >&2
        exit 1
    fi

# Run the Spring Boot server in the foreground.
server: _check-java infra-up
    #!/usr/bin/env bash
    set -euo pipefail
    cd "{{ server_dir }}"
    export JAVA_HOME="{{ java_home }}"
    if [ -z "${OPENAI_API_KEY:-}" ]; then
        echo "ERROR: OPENAI_API_KEY is not set. Run 'just init' and fill .env." >&2
        exit 1
    fi
    exec env \
        "GM-PROJECT=${GM_PROJECT:-${GM_PROJECT_ID:-}}" \
        "OPENAI_API_KEY=${OPENAI_API_KEY:-}" \
        "GOOGLE_GENAI_API_KEY=${GOOGLE_GENAI_API_KEY:-}" \
        ./gradlew bootRun

# Build the Spring Boot executable jar.
server-build: _check-java
    #!/usr/bin/env bash
    set -euo pipefail
    cd "{{ server_dir }}"
    export JAVA_HOME="{{ java_home }}"
    exec ./gradlew bootJar

# Run the full server test suite (starts infrastructure first).
server-test: _check-java infra-up
    #!/usr/bin/env bash
    set -euo pipefail
    cd "{{ server_dir }}"
    export JAVA_HOME="{{ java_home }}"
    exec env \
        "GM-PROJECT=${GM_PROJECT:-test-project}" \
        "OPENAI_API_KEY=${OPENAI_API_KEY:-test-key}" \
        "GOOGLE_GENAI_API_KEY=${GOOGLE_GENAI_API_KEY:-test-key}" \
        ./gradlew test

# Run only the Scene Studio tests; no database needed.
server-test-scene: _check-java
    #!/usr/bin/env bash
    set -euo pipefail
    cd "{{ server_dir }}"
    export JAVA_HOME="{{ java_home }}"
    exec ./gradlew test \
        --tests 'dev.agiro.masterserver.scene.*'

# Wait until the server health endpoint responds.
wait-server:
    #!/usr/bin/env bash
    set -euo pipefail
    printf 'Waiting for server at %s' "{{ server_url }}"
    for _ in $(seq 1 120); do
        if curl -fsS "{{ server_url }}/api/scenes/packs" >/dev/null 2>&1; then
            echo
            echo "Server is ready."
            exit 0
        fi
        printf '.'
        sleep 1
    done
    echo
    echo "Server did not become ready in 120s." >&2
    exit 1

# Wait until Foundry responds on port 30000.
wait-foundry:
    #!/usr/bin/env bash
    set -euo pipefail
    printf 'Waiting for Foundry at http://localhost:30000'
    for _ in $(seq 1 120); do
        code=$(curl -s -o /dev/null -w '%{http_code}' http://localhost:30000/ 2>/dev/null || true)
        if [ "$code" = "200" ] || [ "$code" = "302" ]; then
            echo
            echo "Foundry is ready."
            exit 0
        fi
        printf '.'
        sleep 1
    done
    echo
    echo "Foundry did not become ready in 120s." >&2
    exit 1

# ── Foundry module ────────────────────────────────────────────────────────

# Install Foundry module dependencies.
foundry-install:
    @cd "{{ foundry_dir }}" && npm install

# Install exactly what package-lock.json specifies.
foundry-ci:
    @cd "{{ foundry_dir }}" && npm ci

# Compile the TypeScript module.
foundry-build:
    @cd "{{ foundry_dir }}" && npm run build

# Compile and run the Foundry conversion tests.
foundry-test:
    @cd "{{ foundry_dir }}" && npm test

# Recompile TypeScript on every change.
foundry-watch:
    @cd "{{ foundry_dir }}" && npm run watch

# Symlink the module into Foundry's data directory.
foundry-link:
    #!/usr/bin/env bash
    set -euo pipefail
    target="{{ foundry_module }}"
    source="{{ foundry_dir }}"
    mkdir -p "$(dirname "$target")"

    if [ -L "$target" ]; then
        current="$(readlink -f "$target" || true)"
        if [ "$current" = "$(readlink -f "$source")" ]; then
            echo "Already linked: $target"
            exit 0
        fi
        rm "$target"
    elif [ -e "$target" ]; then
        echo "ERROR: $target exists and is not a symlink." >&2
        exit 1
    fi

    ln -s "$source" "$target"
    echo "Linked $target -> $source"

# Launch Foundry VTT in development mode (foreground).
foundry: foundry-link
    #!/usr/bin/env bash
    set -euo pipefail
    app="{{ foundry_app }}/resources/app"
    if [ ! -f "$app/main.js" ]; then
        echo "Foundry not found at {{ foundry_app }} (set FOUNDRY_DIR)" >&2
        exit 1
    fi
    node_bin="{{ node_bin }}"
    if [ ! -x "$node_bin" ]; then
        if command -v "$node_bin" >/dev/null 2>&1; then
            node_bin="$(command -v "$node_bin")"
        else
            echo "Node for Foundry not found: $node_bin (set FOUNDRY_NODE)" >&2
            exit 1
        fi
    fi
    echo "Using Node $("$node_bin" --version) for Foundry."
    cd "$app"
    export FOUNDRY_VTT_DATA_PATH="{{ foundry_data }}"
    export NODE_ENV=development
    exec "$node_bin" main.js

# Launch Foundry VTT without development mode (foreground).
foundry-prod: foundry-link
    #!/usr/bin/env bash
    set -euo pipefail
    app="{{ foundry_app }}/resources/app"
    if [ ! -f "$app/main.js" ]; then
        echo "Foundry not found at {{ foundry_app }} (set FOUNDRY_DIR)" >&2
        exit 1
    fi
    node_bin="{{ node_bin }}"
    if [ ! -x "$node_bin" ]; then
        if command -v "$node_bin" >/dev/null 2>&1; then
            node_bin="$(command -v "$node_bin")"
        else
            echo "Node for Foundry not found: $node_bin (set FOUNDRY_NODE)" >&2
            exit 1
        fi
    fi
    echo "Using Node $("$node_bin" --version) for Foundry."
    cd "$app"
    export FOUNDRY_VTT_DATA_PATH="{{ foundry_data }}"
    exec "$node_bin" main.js

# ── Full development stack ────────────────────────────────────────────────

# Start infrastructure, server and Foundry in tmux.
up: infra-up foundry-install foundry-build foundry-link
    #!/usr/bin/env bash
    set -euo pipefail
    if ! command -v tmux >/dev/null 2>&1; then
        echo "tmux is required for 'just up'. Run 'just server' and 'just foundry' separately instead." >&2
        exit 1
    fi

    "{{ just_executable() }}" stop
    # Anything still answering is not ours, and would pass for the new process.
    for url in "{{ server_url }}" http://localhost:30000; do
        if curl -s -m 5 -o /dev/null "$url"; then
            echo "Another program is already answering at $url. Stop it and run 'just up' again." >&2
            exit 1
        fi
    done

    tmux new-session -d -s gm-server -c "{{ project_dir }}" \
        "'{{ just_executable() }}' server"
    tmux new-session -d -s gm-foundry -c "{{ project_dir }}" \
        "'{{ just_executable() }}' foundry"

    echo "Started tmux sessions: gm-server, gm-foundry"
    "{{ just_executable() }}" wait-server
    "{{ just_executable() }}" wait-foundry
    echo
    echo "Server:  {{ server_url }}"
    echo "Foundry: http://localhost:30000"
    echo "Attach:  just attach-server | just attach-foundry"
    echo "Stop:    just stop"

# Print the process ids of this project's server and Foundry, however they were started.
_app-pids:
    #!/usr/bin/env bash
    set -uo pipefail
    for pid in $(pgrep -u "$(id -u)" -f 'dev\.agiro\.masterserver\.MasterServerApplication'); do
        [ "$(readlink "/proc/$pid/cwd")" = "$(realpath "{{ server_dir }}")" ] && echo "$pid"
    done
    for pid in $(pgrep -u "$(id -u)" -f 'main\.js$'); do
        tr '\0' '\n' 2>/dev/null < "/proc/$pid/environ" | grep -qxF "FOUNDRY_VTT_DATA_PATH={{ foundry_data }}" && echo "$pid"
    done
    exit 0

# Stop the server and Foundry, including the ones left running outside tmux.
stop:
    #!/usr/bin/env bash
    set -uo pipefail
    # The Gradle daemon owns the server's JVM, so closing its tmux session is not enough.
    pids=$("{{ just_executable() }}" _app-pids)
    tmux kill-session -t gm-server 2>/dev/null || true
    tmux kill-session -t gm-foundry 2>/dev/null || true
    [ -n "$pids" ] && kill $pids 2>/dev/null
    for _ in $(seq 1 30); do
        pids=$("{{ just_executable() }}" _app-pids)
        if [ -z "$pids" ]; then
            echo "Stopped the server and Foundry."
            exit 0
        fi
        sleep 1
    done
    echo "Still running after 30s: "$pids". Force them with: kill -9 "$pids >&2
    exit 1

# Stop the server, Foundry and the infrastructure containers.
down:
    #!/usr/bin/env bash
    set -euo pipefail
    "{{ just_executable() }}" stop
    docker compose -f "{{ compose_file }}" down
    echo "Stopped application sessions and infrastructure."

# Attach to the server tmux session.
attach-server:
    @tmux attach -t gm-server

# Attach to the Foundry tmux session.
attach-foundry:
    @tmux attach -t gm-foundry

# Print the last 200 lines of the server session.
logs-server:
    @tmux capture-pane -pt gm-server -S -200

# Print the last 200 lines of the Foundry session.
logs-foundry:
    @tmux capture-pane -pt gm-foundry -S -200

# Show infrastructure, tmux sessions and server health.
status:
    #!/usr/bin/env bash
    set -uo pipefail
    echo "== Infrastructure =="
    docker compose -f "{{ compose_file }}" ps || true
    echo
    echo "== tmux =="
    tmux ls 2>/dev/null || echo "no tmux sessions"
    echo
    echo "== Server health =="
    curl -fsS "{{ server_url }}/api/scenes/packs" || echo "unreachable"

# ── Verification / smoke tests ────────────────────────────────────────────

# Run fast checks: build both modules and run the Foundry + scene tests.
check: foundry-build server-test-scene foundry-test

# Run all tests (starts infrastructure).
test: foundry-test server-test

# Generate a scene through the REST endpoint (uses AI tokens).
smoke-scene prompt="A flooded crypt beneath an abandoned abbey":
    #!/usr/bin/env bash
    set -euo pipefail
    prompt="$1"
    body=$(jq -n --arg prompt "$prompt" '{prompt: $prompt, systemId: "dnd5e", language: "en"}')
    response=$(curl -fsS -X POST "{{ server_url }}/api/scenes/generate" \
        -H 'Content-Type: application/json' \
        -d "$body")
    echo "$response" | jq '{pack: .pack.id, title: .plan.title, rooms: [.plan.rooms[].name]}'
    echo "$response" | jq -e '.plan.rooms | length > 0' >/dev/null
    echo "Scene generation OK."

# Run the character-generation integration script (uses AI tokens).
integration-character:
    #!/usr/bin/env bash
    set -euo pipefail
    if ! curl -fsS "{{ server_url }}/api/scenes/packs" >/dev/null 2>&1; then
        echo "Server is not reachable at {{ server_url }}. Start it with: just server" >&2
        exit 1
    fi
    "{{ project_dir }}/test-character-generation.sh"

# Remove build outputs (keeps node_modules and data volumes).
clean:
    @rm -rf "{{ foundry_dir }}/dist" "{{ server_dir }}/build"
    @echo "Removed master-foundry/dist and master-server/build."
