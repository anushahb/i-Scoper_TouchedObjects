#!/bin/bash
# ─────────────────────────────────────────────────────────────
#  iScoper Dev Tools — setup.sh
#  Run once on a new machine.
#  Checks every prerequisite and installs anything missing.
#  Supports macOS (Homebrew) and Linux (apt-get).
# ─────────────────────────────────────────────────────────────
set -euo pipefail

RED='\033[0;31m'; GREEN='\033[0;32m'; YELLOW='\033[1;33m'
BLUE='\033[0;34m'; BOLD='\033[1m'; NC='\033[0m'
ok()     { echo -e "${GREEN}  ✓${NC}  $1"; }
warn()   { echo -e "${YELLOW}  !${NC}  $1"; }
info()   { echo -e "${BLUE}  →${NC}  $1"; }
fail()   { echo -e "${RED}  ✗${NC}  $1"; FAILED=1; }
header() { echo -e "\n${BOLD}$1${NC}"; echo "  ──────────────────────────────────────"; }

FAILED=0

# ── Detect OS ────────────────────────────────────────────────
OS="unknown"
if [[ "$OSTYPE" == "darwin"* ]]; then
  OS="mac"
elif [[ -f /etc/debian_version ]]; then
  OS="debian"
elif [[ -f /etc/redhat-release ]]; then
  OS="rhel"
fi

echo ""
echo -e "${BOLD}  iScoper Dev Tools — Setup & Dependency Installer${NC}"
echo "  ──────────────────────────────────────────────────"
echo "  OS: $OS"
echo ""

# ── 1. Homebrew (macOS only) ─────────────────────────────────
if [[ "$OS" == "mac" ]]; then
  header "Homebrew"
  if command -v brew &>/dev/null; then
    ok "Homebrew $(brew --version | head -1 | awk '{print $2}')"
  else
    warn "Homebrew not found — installing..."
    /bin/bash -c "$(curl -fsSL https://raw.githubusercontent.com/Homebrew/install/HEAD/install.sh)"
    # add brew to current shell PATH
    eval "$(/opt/homebrew/bin/brew shellenv 2>/dev/null || /usr/local/bin/brew shellenv 2>/dev/null)"
    ok "Homebrew installed"
  fi
fi

# ── 2. Java 21+ ──────────────────────────────────────────────
header "Java"
NEED_JAVA=0
if command -v java &>/dev/null; then
  JAVA_VER=$(java -version 2>&1 | awk -F '"' '/version/ {print $2}' | cut -d. -f1)
  if [ "$JAVA_VER" -ge 21 ] 2>/dev/null; then
    ok "Java $JAVA_VER"
  else
    warn "Java $JAVA_VER found but Java 21+ is required — upgrading..."
    NEED_JAVA=1
  fi
else
  warn "Java not found — installing..."
  NEED_JAVA=1
fi

if [ "$NEED_JAVA" -eq 1 ]; then
  if [[ "$OS" == "mac" ]]; then
    brew install --cask temurin@21
    ok "Java 21 (Temurin) installed"
  elif [[ "$OS" == "debian" ]]; then
    sudo apt-get update -q
    sudo apt-get install -y temurin-21-jdk 2>/dev/null \
      || sudo apt-get install -y openjdk-21-jdk \
      || { fail "Could not install Java 21. Visit https://adoptium.net"; }
    ok "Java 21 installed"
  else
    fail "Please install Java 21+ manually from https://adoptium.net"
  fi
fi

# ── 3. Maven ─────────────────────────────────────────────────
header "Maven"
if command -v mvn &>/dev/null; then
  ok "Maven $(mvn -version 2>&1 | head -1 | awk '{print $3}')"
else
  warn "Maven not found — installing..."
  if [[ "$OS" == "mac" ]]; then
    brew install maven
  elif [[ "$OS" == "debian" ]]; then
    sudo apt-get install -y maven
  else
    fail "Please install Maven manually: https://maven.apache.org/download.cgi"
  fi
  command -v mvn &>/dev/null && ok "Maven installed" || fail "Maven installation failed"
fi

# ── 4. Python 3 ──────────────────────────────────────────────
header "Python 3"
if command -v python3 &>/dev/null; then
  ok "$(python3 --version)"
else
  warn "Python 3 not found — installing..."
  if [[ "$OS" == "mac" ]]; then
    brew install python3
  elif [[ "$OS" == "debian" ]]; then
    sudo apt-get install -y python3 python3-pip
  else
    fail "Please install Python 3 manually from https://python.org"
  fi
  command -v python3 &>/dev/null && ok "Python 3 installed" || fail "Python 3 installation failed"
fi

# ── 5. Python packages (selenium, pytest, webdriver-manager) ─
header "Python packages"
MISSING_PY=()
python3 -c "import selenium"         2>/dev/null || MISSING_PY+=("selenium")
python3 -c "import pytest"           2>/dev/null || MISSING_PY+=("pytest")
python3 -c "import webdriver_manager" 2>/dev/null || MISSING_PY+=("webdriver-manager")
python3 -c "import requests"         2>/dev/null || MISSING_PY+=("requests")

if [ ${#MISSING_PY[@]} -eq 0 ]; then
  ok "selenium, pytest, webdriver-manager, requests — all present"
else
  warn "Installing: ${MISSING_PY[*]}"
  # try pip3 with break-system-packages flag (PEP 668 distros)
  python3 -m pip install "${MISSING_PY[@]}" --break-system-packages 2>/dev/null \
    || python3 -m pip install "${MISSING_PY[@]}" --user 2>/dev/null \
    || { fail "pip install failed for: ${MISSING_PY[*]}"; }
  ok "Python packages installed: ${MISSING_PY[*]}"
fi

# ── 6. Google Chrome ─────────────────────────────────────────
header "Google Chrome"
if [[ "$OS" == "mac" ]]; then
  if [ -d "/Applications/Google Chrome.app" ]; then
    ok "Google Chrome"
  else
    warn "Google Chrome not found — installing via Homebrew..."
    brew install --cask google-chrome
    ok "Google Chrome installed"
  fi
elif [[ "$OS" == "debian" ]]; then
  if command -v google-chrome-stable &>/dev/null || command -v google-chrome &>/dev/null; then
    ok "Google Chrome"
  else
    warn "Installing Google Chrome..."
    curl -fsSL https://dl.google.com/linux/linux_signing_key.pub \
      | sudo gpg --dearmor -o /usr/share/keyrings/google-chrome-keyring.gpg
    echo "deb [signed-by=/usr/share/keyrings/google-chrome-keyring.gpg] \
      https://dl.google.com/linux/chrome/deb/ stable main" \
      | sudo tee /etc/apt/sources.list.d/google-chrome.list
    sudo apt-get update -q && sudo apt-get install -y google-chrome-stable
    ok "Google Chrome installed"
  fi
else
  warn "Please install Google Chrome manually: https://google.com/chrome"
fi

# ── 7. Container runtime (Podman or Docker) ──────────────────
header "Container runtime"
if command -v podman &>/dev/null; then
  ok "Podman $(podman --version | awk '{print $3}')"
elif command -v docker &>/dev/null; then
  ok "Docker $(docker --version | awk '{print $3}')"
else
  warn "No container runtime found — installing Podman..."
  if [[ "$OS" == "mac" ]]; then
    brew install podman
    podman machine init 2>/dev/null || true
    ok "Podman installed  (run 'podman machine start' before using containers)"
  elif [[ "$OS" == "debian" ]]; then
    sudo apt-get install -y podman
    ok "Podman installed"
  else
    fail "Please install Podman (brew install podman) or Docker Desktop"
  fi
fi

# ── 8. Git ───────────────────────────────────────────────────
header "Git"
if command -v git &>/dev/null; then
  ok "Git $(git --version | awk '{print $3}')"
else
  warn "Git not found — installing..."
  if [[ "$OS" == "mac" ]]; then
    brew install git
  elif [[ "$OS" == "debian" ]]; then
    sudo apt-get install -y git
  else
    fail "Please install Git manually: https://git-scm.com"
  fi
  command -v git &>/dev/null && ok "Git installed" || fail "Git installation failed"
fi

# ── 9. Verify iscoper-runner.jar is present ──────────────────
header "iScoper runner JAR"
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
JAR="$SCRIPT_DIR/iscoper-runner.jar"
if [ -f "$JAR" ]; then
  ok "iscoper-runner.jar found"
else
  fail "iscoper-runner.jar NOT found in $SCRIPT_DIR"
  echo "     Please place iscoper-runner.jar next to this script."
fi

# ── Summary ──────────────────────────────────────────────────
echo ""
echo "  ──────────────────────────────────────────────────"
if [ "$FAILED" -eq 0 ]; then
  echo -e "${GREEN}${BOLD}  All dependencies satisfied.${NC}"
  echo ""
  echo "  Start iScoper:   ./run.sh"
  echo "  Opens browser:   http://localhost:9090"
else
  echo -e "${RED}${BOLD}  Some dependencies could not be installed automatically.${NC}"
  echo "  Fix the items marked ✗ above, then re-run: ./setup.sh"
  exit 1
fi
echo ""
