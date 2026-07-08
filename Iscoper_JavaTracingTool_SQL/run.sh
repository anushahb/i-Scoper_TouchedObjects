#!/bin/sh
# iScoper Tracer -- run.sh

ACTION="${1:-trace}"
APP_JAR="${2:-}"

# ── Fixed paths — no need to pass these as arguments ──────────────────────
OTEL_AGENT_PATH="/Users/I763190/Downloads/iScoper/Research_Topic/Handover_Anusha/Iscoper_JavaTracingTool/opentelemetry-javaagent.jar"
CUSTOM_AGENT_PATH="/Users/I763190/Downloads/iScoper/Research_Topic/Iscoper_JavaTracingTool_SQL/customOpenTelCode/target/method-tracer-plugin-1.0.jar"
APP_PORT="8080"
TARGET_PACKAGES="com.sap.iscoper.i_scoper3_schedulling_solutions.controller,com.sap.iscoper.i_scoper3_schedulling_solutions.service,com.sap.iscoper.i_scoper3_schedulling_solutions.repository,org.springframework.data.jpa.repository.support.SimpleJpaRepository"
SOURCE_ROOT="/Users/I763190/Desktop/i-ScOper3.0_SchedullingSolutions"
TRACE_UI_PORT="7070"

NETWORK_NAME="otel-tracing-net"
TEMPO_CONTAINER="tempo"
GRAFANA_CONTAINER="grafana"
COLLECTOR_CONTAINER="otel-collector"

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
TEMPO_DATA_PATH="$SCRIPT_DIR/tempo-data"
TEMPO_CONFIG_PATH="$SCRIPT_DIR/tempo-config.yaml"
OTEL_CONFIG_PATH="$SCRIPT_DIR/otel-collector-config.yaml"

log_info()    { echo "\033[0;34m[INFO]  $1\033[0m"; }
log_success() { echo "\033[0;32m[OK]    $1\033[0m"; }
log_warn()    { echo "\033[0;33m[WARN]  $1\033[0m"; }
log_error()   { echo "\033[0;31m[ERROR] $1\033[0m"; }

stop_port_8080() {
    log_info "Checking if port $APP_PORT is in use..."
    PID=$(lsof -ti tcp:"$APP_PORT")
    if [ -n "$PID" ]; then
        log_warn "Port $APP_PORT occupied by PID $PID. Killing..."
        kill -9 "$PID" && log_success "Killed $PID." || log_error "Failed to kill $PID."
    else
        log_info "Port $APP_PORT is free."
    fi
}

prepare_network() {
    log_info "Checking Podman network '$NETWORK_NAME'..."
    if podman network exists "$NETWORK_NAME" 2>/dev/null; then
        log_info "Network already exists."
    else
        podman network create "$NETWORK_NAME" > /dev/null
        log_success "Network '$NETWORK_NAME' created."
    fi
}

start_tracing_stack() {
    prepare_network
    mkdir -p "$TEMPO_DATA_PATH"

    log_info "Starting Tempo..."
    podman run -d --name "$TEMPO_CONTAINER" --network "$NETWORK_NAME" \
        -p 3200:3200 -p 9095:9095 \
        -v "${TEMPO_CONFIG_PATH}:/etc/tempo.yaml:ro" \
        -v "${TEMPO_DATA_PATH}:/var/lib/tempo" \
        grafana/tempo:latest --config.file=/etc/tempo.yaml > /dev/null
    log_success "Tempo started on http://localhost:3200"

    log_info "Starting Grafana..."
    podman run -d --name "$GRAFANA_CONTAINER" --network "$NETWORK_NAME" \
        -p 3000:3000 grafana/grafana:latest > /dev/null
    log_success "Grafana started on http://localhost:3000"

    log_info "Starting OTel Collector..."
    podman run -d --name "$COLLECTOR_CONTAINER" --network "$NETWORK_NAME" \
        -p 4317:4317 -p 4318:4318 \
        -v "${OTEL_CONFIG_PATH}:/etc/otelcol/config.yaml:ro" \
        otel/opentelemetry-collector-contrib:latest --config /etc/otelcol/config.yaml > /dev/null
    log_success "Collector running on 4317 and 4318"
}

stop_containers() {
    for CONTAINER in "$GRAFANA_CONTAINER" "$COLLECTOR_CONTAINER" "$TEMPO_CONTAINER"; do
        if podman ps -a --format "{{.Names}}" | grep -q "^${CONTAINER}$"; then
            log_info "Removing container: $CONTAINER"
            podman stop "$CONTAINER" > /dev/null
            podman rm "$CONTAINER" > /dev/null
            log_success "$CONTAINER removed."
        fi
    done
    if podman network exists "$NETWORK_NAME" 2>/dev/null; then
        podman network rm "$NETWORK_NAME" > /dev/null
        log_success "Network removed."
    fi
}

start_app_with_tracing() {
    if [ -z "$APP_JAR" ]; then
        log_error "APP_JAR not specified."
        log_info  "Usage: ./run.sh trace <path-to-app.jar>"
        log_info  "Example: ./run.sh trace /path/to/myapp.jar"
        exit 1
    fi
    [ ! -f "$APP_JAR" ]           && log_error "Missing App JAR: $APP_JAR" && exit 1
    [ ! -f "$OTEL_AGENT_PATH" ]   && log_error "Missing OTel Agent: $OTEL_AGENT_PATH" && exit 1
    [ ! -f "$CUSTOM_AGENT_PATH" ] && log_error "Missing Custom Agent: $CUSTOM_AGENT_PATH" && exit 1

    log_success "Target app      : $APP_JAR"
    log_success "Target packages : $TARGET_PACKAGES"
    log_success "Spoon source root: $SOURCE_ROOT"
    log_info    "API port        : http://localhost:$APP_PORT  (hit your API endpoints here)"
    log_info    "Trace UI port   : http://localhost:$TRACE_UI_PORT  (view traces here)"
    log_info    "Launching Java app with OTel agents..."

    java \
        -javaagent:"$OTEL_AGENT_PATH" \
        -javaagent:"$CUSTOM_AGENT_PATH" \
        \
        -Dspring.profiles.active=local \
        -Dserver.port="$APP_PORT" \
        -Dotel.service.name=iScoper-Tracer \
        -Dotel.exporter.otlp.endpoint=http://localhost:4318 \
        -Dotel.exporter.otlp.protocol=http/protobuf \
        -Dotel.traces.exporter=otlp,logging \
        -Dotel.instrumentation.java-http-server.enabled=false \
        -Dotel.metrics.exporter=none \
        -Dotel.traces.sampler=always_on \
        \
        -Dagent.target.packages="$TARGET_PACKAGES" \
        -Dagent.web.port="$TRACE_UI_PORT" \
        -Dagent.source.root="$SOURCE_ROOT" \
        \
        -jar "$APP_JAR"
}

case "$ACTION" in
    start)
        start_tracing_stack
        ;;
    stop)
        stop_containers
        ;;
    trace)
        stop_containers
        stop_port_8080
        start_tracing_stack
        log_info "Waiting 15s for containers to be ready..."
        sleep 15
        start_app_with_tracing
        ;;
    # Spoon standalone -- works with ANY class and method, no app needed.
    # Usage:
    #   ./run.sh spoon <fully-qualified-class> <method>
    #
    # Examples:
    #   ./run.sh spoon com.sap.iscoper.copy_coverage.controller.CoverageQueryController getAllCopyLinks
    #   ./run.sh spoon com.sap.iscoper.copy_coverage.service.implementation.CopyLinkManagementServiceImplementation createCopyLink
    spoon)
        CLASS="${2:-}"
        METHOD="${3:-}"
        if [ -z "$CLASS" ] || [ -z "$METHOD" ]; then
            log_error "Usage: ./run.sh spoon <fully-qualified-class> <method>"
            log_info  "Example: ./run.sh spoon com.sap.iscoper.copy_coverage.controller.CoverageQueryController getAllCopyLinks"
            exit 1
        fi
        log_info "Spoon source root : $SOURCE_ROOT"
        log_info "Analysing         : $CLASS#$METHOD"
        java -cp "$CUSTOM_AGENT_PATH" \
             -Dagent.source.root="$SOURCE_ROOT" \
             -Dagent.target.packages="$TARGET_PACKAGES" \
             com.example.method_tracer_plugin.tools.SpoonCallGraphAnalyzer \
             "$SOURCE_ROOT" "$CLASS" "$METHOD"
        ;;
    *)
        log_error "Invalid action: $ACTION"
        log_info  "Usage: ./run.sh <action> [APP_JAR]"
        log_info  ""
        log_info  "  start  -- start Tempo/Grafana/Collector containers only"
        log_info  "  stop   -- stop all containers"
        log_info  "  trace  -- start containers + launch APP_JAR with tracing agents"
        log_info  "  spoon  -- analyse a class/method statically (no app launch needed)"
        log_info  ""
        log_info  "Example: ./run.sh trace /path/to/myapp.jar"
        exit 1
        ;;
esac